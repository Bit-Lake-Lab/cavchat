"""Drive Google AI Edge Gallery 1.0.25's Benchmark screen on an Android device and
collect its results.

The app has no intent for its benchmark, so this script uses adb input and uiautomator:
Menu -> Models -> "Benchmark" under the model -> accelerator, prefill tokens, decode
tokens, runs -> Benchmark -> Continue. Results are read from the app's own DataStore
(files/datastore/benchmark_results.pb, needs root: the emulator is userdebug), so no
number is scraped from the screen.

Gallery's benchmark is LiteRT-LM's benchmark mode: it feeds N synthetic prefill tokens
and decodes M tokens, and reports prefill and decode speed, time to first token, and
engine init time (first and following runs).

Usage (one model, one accelerator, several prefill lengths):
    python3 gallery_bench.py --model E4B --accelerator cpu --prefill 128 512 1024 \
        --decode 128 --runs 3 --out results.json [--emulator-workaround]

--emulator-workaround preloads benchmarks/google/harness/hwcap_mask.c into the app
(setprop wrap.<pkg>, root only) to hide the SVE hwcaps that the Apple Silicon emulator
advertises but cannot execute; without it the app dies with SIGILL in XNNPACK's SVE2
kernels on that emulator. It is removed again at the end.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import adbui  # noqa: E402
sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))), "common"))
import procmem  # noqa: E402
import gallery_results  # noqa: E402

PKG = "com.google.ai.edge.gallery"
APP_VERSION = "1.0.25"
IAG_DATA = os.environ.get("IAG_DATA", "/Volumes/Data/iagallery")
MODELS = {
    "E2B": ("Gemma-4-E2B-it", "6e5c4f1e395deb959c494953478fa5cec4b8008f", "gemma-4-E2B-it.litertlm"),
    "E4B": ("Gemma-4-E4B-it", "28299f30ee4d43294517a4ac93abd6163412f07f", "gemma-4-E4B-it.litertlm"),
}
FILES = f"/sdcard/Android/data/{PKG}/files"
DATASTORE = f"/data/data/{PKG}/files/datastore/benchmark_results.pb"
SHIM_DIR = "/data/app/iagf"


def log(msg: str) -> None:
    print(f"[gallery] {msg}", file=sys.stderr, flush=True)


def su(cmd: str, check: bool = True) -> str:
    return adbui.sh("su 0 sh -c " + json.dumps(cmd), check=check)


def ensure_app() -> None:
    out = adbui.sh(f"dumpsys package {PKG} | grep versionName", check=False)
    if APP_VERSION in out:
        return
    apk = os.path.join(IAG_DATA, "google", "ai_edge_gallery_app.apk")
    log(f"installing {apk}")
    adbui.adb("install", "-r", apk, timeout=900)


def ensure_model(tag: str) -> None:
    name, commit, file = MODELS[tag]
    norm = re.sub(r"[^a-zA-Z0-9]", "_", name)
    dst_dir = f"{FILES}/{norm}/{commit}"
    size = os.path.getsize(os.path.join(IAG_DATA, "litertlm", file))
    have = adbui.sh(f"stat -c %s {dst_dir}/{file} 2>/dev/null", check=False).strip()
    if have == str(size):
        return
    log(f"pushing {file} into the app's model folder")
    # The app treats an existing file as downloaded: push to a staging dir, then move.
    adbui.sh(f"mkdir -p {FILES}/iagf-staging {dst_dir}")
    adbui.adb("push", os.path.join(IAG_DATA, "litertlm", file), f"{FILES}/iagf-staging/", timeout=1800)
    adbui.sh(f"mv {FILES}/iagf-staging/{file} {dst_dir}/ && rmdir {FILES}/iagf-staging")
    owner = adbui.sh(f"stat -c %U {FILES}").strip()
    su(f"chown -R {owner}:ext_data_rw {FILES}/{norm}")


def install_shim() -> None:
    shim = os.path.join(os.environ.get("IAG_BIN", os.path.join(IAG_DATA, "google", "bin")), "android", "libhwcap_mask.so")
    adbui.adb("push", shim, "/data/local/tmp/iagf-h.so")
    su(
        f"mkdir -p {SHIM_DIR} && cp /data/local/tmp/iagf-h.so {SHIM_DIR}/h.so && "
        f"chmod 755 {SHIM_DIR} && chmod 644 {SHIM_DIR}/h.so && "
        f"chcon u:object_r:apk_data_file:s0 {SHIM_DIR} {SHIM_DIR}/h.so && "
        f"setprop wrap.{PKG} LD_PRELOAD={SHIM_DIR}/h.so && rm /data/local/tmp/iagf-h.so"
    )


def remove_shim() -> None:
    su(f"setprop wrap.{PKG} '' ; rm -rf {SHIM_DIR}", check=False)


def read_results() -> list[dict]:
    out = subprocess.run(
        [adbui.ADB, "-s", adbui.SERIAL, "exec-out", "su", "0", "cat", DATASTORE],
        capture_output=True,
    ).stdout
    if not out or b"No such file" in out:
        return []
    return gallery_results.decode(out)


def app_pid() -> str:
    return adbui.sh(f"pidof {PKG}", check=False).strip()


def ensure_front() -> None:
    """Bring Gallery back if another app took the screen (the emulator is shared)."""
    focus = adbui.sh("dumpsys window | grep mCurrentFocus", check=False).strip()
    if not focus or PKG in focus or "null" in focus:
        return
    if any(k in focus for k in ("systemui", "permissioncontroller", "Not Responding")):
        return
    log(f"another window is in front ({focus[:90]}); bringing Gallery back")
    # The launcher intent brings the existing task to the front without recreating it.
    adbui.sh(f"am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {PKG}/.MainActivity",
             check=False)
    time.sleep(2)


def launch() -> None:
    adbui.sh(f"am force-stop {PKG}")
    adbui.sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS", check=False)
    adbui.sh(f"am start -W -n {PKG}/.MainActivity")
    deadline = time.time() + 60
    while time.time() < deadline:
        nodes = adbui.dump()
        if adbui.find("Accept & continue", nodes):
            adbui.tap("Accept & continue")
            continue
        if adbui.find("Don’t allow", nodes):
            adbui.tap("Don’t allow")
            continue
        if adbui.find("Menu", nodes):
            return
        time.sleep(1)
    raise TimeoutError("Gallery home screen did not appear")


def open_benchmark(model_name: str) -> None:
    adbui.tap("Menu")
    adbui.tap("Browse, try, and benchmark models")
    for _ in range(6):
        nodes = adbui.dump()
        title = adbui.find(model_name, nodes, exact=True)
        if title:
            below = [n for n in nodes if n.text == "Benchmark" and n.bounds[1] > title.bounds[1]]
            if below:
                btn = min(below, key=lambda n: n.bounds[1])
                adbui.tap_xy(*btn.center)
                adbui.wait_for("Benchmark model")
                return
        adbui.swipe_up(0.3)
    raise RuntimeError(f"no Benchmark button for {model_name}")


def keyboard_shown() -> bool:
    out = adbui.sh("dumpsys input_method | grep mInputShown=", check=False)
    return "=true" in out


def set_number_fields(values: list[int]) -> None:
    """Fields, top to bottom: prefill tokens, decode tokens, number of runs."""
    nodes = adbui.dump()
    fields = sorted(
        (n for n in nodes if n.clickable and re.fullmatch(r"\d+", n.text or "")),
        key=lambda n: n.bounds[1],
    )
    if len(fields) < 3:
        raise RuntimeError("benchmark config fields not found")
    for node, value in zip(fields[:3], values):
        adbui.tap_xy(*node.center)
        time.sleep(0.4)
        adbui.sh("input keyevent KEYCODE_MOVE_END")
        adbui.sh("input keyevent " + " ".join(["KEYCODE_DEL"] * 6))
        adbui.sh(f"input text {value}")
        time.sleep(0.3)
    # Hide the keyboard only if it hides the Benchmark button. BACK without a visible
    # keyboard leaves the Benchmark screen, and the IME can report itself shown while it
    # draws nothing (seen on the emulator with a hardware keyboard attached).
    def read() -> tuple[list[str], bool]:
        nodes = adbui.dump()
        nums = [n.text for n in sorted(
            (n for n in nodes if n.clickable and re.fullmatch(r"\d+", n.text or "")),
            key=lambda n: n.bounds[1],
        )[:3]]
        return nums, adbui.find("Benchmark", nodes, exact=True) is not None

    got, button = read()
    if keyboard_shown() and not button:
        adbui.sh("input keyevent KEYCODE_BACK")
        time.sleep(0.5)
        got, button = read()
    if got != [str(v) for v in values]:
        raise RuntimeError(f"fields are {got}, wanted {values}")


def run_one(accelerator: str, prefill: int, decode: int, runs: int, timeout: float) -> dict:
    adbui.tap(accelerator.upper(), exact=True)
    set_number_fields([prefill, decode, runs])
    before = {r.get("basic_info", {}).get("start_ms") for r in read_results()}
    pid = app_pid()
    since = adbui.sh("date +'%m-%d %H:%M:%S.000'", check=False).strip()  # device clock, for logcat -T
    t0 = time.time()
    sampler = procmem.start([adbui.ADB, "-s", adbui.SERIAL], pid) if pid else None
    res = run_wait(pid, since, before, t0, timeout)
    res["memory_peak"] = procmem.peaks(sampler) if sampler else None
    return res


def run_wait(pid: str, since: str, before: set, t0: float, timeout: float) -> dict:
    adbui.tap("Benchmark", exact=True)
    adbui.tap("Continue")
    while time.time() - t0 < timeout:
        time.sleep(5)
        ensure_front()
        if app_pid() != pid:
            time.sleep(4)  # let the tombstone reach the crash buffer
            crash = adbui.adb("logcat", "-d", "-b", "crash", "-T", since, check=False)
            lines = [l for l in crash.splitlines() if PKG in l or "Fatal" in l or "#0" in l or "Exception" in l]
            return {"status": "crashed", "elapsed_s": time.time() - t0, "crash_log": lines[:30]}
        new = [r for r in read_results() if r.get("basic_info", {}).get("start_ms") not in before]
        if new:
            res = max(new, key=lambda r: r["basic_info"]["start_ms"])
            res["status"] = "ok"
            res["elapsed_s"] = time.time() - t0
            return res
    return {"status": "timeout", "elapsed_s": time.time() - t0}


def close_results_viewer() -> None:
    adbui.tap_if_present("Close", exact=True)
    time.sleep(1)


def clear_benchmark_caches() -> None:
    su(f"rm -rf /data/data/{PKG}/cache/benchmark_*", check=False)


def storage_info(tag: str) -> dict:
    name, commit, file = MODELS[tag]
    norm = re.sub(r"[^a-zA-Z0-9]", "_", name)
    code = adbui.sh(f"pm path {PKG}").strip().splitlines()[0].replace("package:", "")
    code_dir = os.path.dirname(code)
    du = lambda p: su(f"du -sk {p} 2>/dev/null | cut -f1", check=False).strip()  # noqa: E731
    return {
        "apk_bytes": int(adbui.sh(f"stat -c %s {code}").strip()),
        "installed_code_dir_kib": du(code_dir),
        "app_data_dir_kib": du(f"/data/data/{PKG}"),
        # Gallery gives every benchmark session its own LiteRT-LM cache directory
        # (cache/benchmark_<ms>) and deletes it when the session ends; a session that
        # crashed leaves it behind. This run started with none.
        "benchmark_cache_dirs": su(f"cd /data/data/{PKG}/cache && du -sk benchmark_* 2>/dev/null", check=False).split(),
        "external_files_dir_kib": du(FILES),
        "model_file_bytes": int(adbui.sh(f"stat -c %s {FILES}/{norm}/{commit}/{file}").strip()),
    }


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", choices=sorted(MODELS), required=True)
    ap.add_argument("--accelerator", choices=["cpu", "gpu"], required=True)
    ap.add_argument("--prefill", type=int, nargs="+", default=[128, 512, 1024])
    ap.add_argument("--decode", type=int, default=128)
    ap.add_argument("--runs", type=int, default=3)
    ap.add_argument("--timeout", type=float, default=1800)
    ap.add_argument("--emulator-workaround", action="store_true")
    ap.add_argument("--out", required=True)
    args = ap.parse_args()

    name = MODELS[args.model][0]
    ensure_app()
    ensure_model(args.model)
    if args.emulator_workaround:
        install_shim()
    else:
        remove_shim()
    out: dict = {
        "harness": "gallery_bench",
        "app": f"{PKG} {APP_VERSION}",
        "model": name,
        "accelerator": args.accelerator,
        "decode_tokens": args.decode,
        "runs": args.runs,
        "emulator_workaround": args.emulator_workaround,
        "results": [],
    }
    clear_benchmark_caches()
    adbui.BEFORE_DUMP = ensure_front
    try:
        launch()
        open_benchmark(name)
        for n in args.prefill:
            log(f"{name} {args.accelerator} prefill {n} decode {args.decode} x{args.runs}")
            r = run_one(args.accelerator, n, args.decode, args.runs, args.timeout)
            r["requested_prefill_tokens"] = n
            out["results"].append(r)
            log(f"  -> {r['status']} in {r['elapsed_s']:.0f}s")
            if r["status"] != "ok":
                break
            close_results_viewer()
        out["storage"] = storage_info(args.model)
    except Exception as e:  # keep what was measured, and what the screen showed
        out["error"] = f"{type(e).__name__}: {e}"
        try:
            adbui.BEFORE_DUMP = None
            out["screen"] = [n.label for n in adbui.dump() if n.label][:60]
            out["focus"] = adbui.sh("dumpsys window | grep mCurrentFocus", check=False).strip()
        except Exception:
            pass
        log(f"failed: {out['error']}")
    finally:
        if args.emulator_workaround:
            remove_shim()
        adbui.sh(f"am force-stop {PKG}", check=False)
    with open(args.out, "w") as f:
        json.dump(out, f, indent=2)
    log(f"wrote {args.out}")
    if out.get("error"):
        sys.exit(1)


if __name__ == "__main__":
    main()
