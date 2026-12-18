"""Drive CavChat's own Benchmark screen (docs/BENCHMARK.md) and collect its result.

This is the app-level counterpart of google/android/gallery_bench.py. The app has launch
keys for its benchmark, so no UI automation is needed: one launch starts the run, the app
writes `cavchat-benchmark/1` JSON and exits, and this script waits for the file.

    python3 iag_bench.py --platform android --model E4B --backend gpu \
        --prefill 128 512 1024 --decode 128 --runs 3 --out result.json

Platforms:
  android  emulator-5554, `am start -S` with intent extras; the result is read from the
           app's external files. The app's peak RSS is the app's own VmHWM; the anonymous
           and file-backed split is sampled from /proc/<pid>/status every second.
  iossim   iag-iPhone, `simctl launch --terminate-running-process`; the result is written
           to a host path (`bench-out`). RSS (`ps`) and footprint (`footprint`) every second.
  macos    the desktop app through Gradle (`:composeApp:run`), with its own data folder
           (CAVCHAT_DATA_DIR) under --workdir; ps rss and `footprint` every second.

Settings default to Gallery's way, so the two apps' screens compare: the model loaded again
before every run (`reload`), no warm-up, 3 runs. `--download` lets the app pull a missing
model from the CAVS DB server first (the pull is in the result's `prepare`, not in the
runs).
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shlex
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
BENCH = os.path.dirname(os.path.dirname(HERE))
REPO = os.path.dirname(BENCH)
sys.path.insert(0, os.path.join(BENCH, "common"))
import procmem  # noqa: E402
PKG = "com.bitlakelab.cavchat"
ADB = os.environ.get("ADB", os.path.expanduser("~/Library/Android/sdk/platform-tools/adb"))
SERIAL = os.environ.get("ANDROID_SERIAL", "emulator-5554")
SIM = os.environ.get("IAG_SIM_UDID", "A72E8643-60BE-4FA1-B9F0-C88C9B6551A5")
MODELS = {"E4B": "gemma-4-e4b-it", "E2B": "gemma-4-e2b-it"}
EXT = f"/sdcard/Android/data/{PKG}/files/benchmarks"
OURS_BIN = os.environ.get("IAG_BIN_OURS", "/Volumes/Data/iagallery/ours/bin")
APP_MESH_ANDROID = f"/data/data/{PKG}/files/mesh"


def log(msg: str) -> None:
    print(f"[iag-app] {msg}", file=sys.stderr, flush=True)


def run(cmd, timeout=None, check=True, env=None) -> subprocess.CompletedProcess:
    p = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, env=env)
    if check and p.returncode != 0:
        raise RuntimeError(f"{cmd[0]} failed ({p.returncode}): {p.stderr.strip()[-500:]}")
    return p


def adb(*args, check=True, timeout=120) -> str:
    return run([ADB, "-s", SERIAL, *args], timeout=timeout, check=check).stdout


def adb_sh(cmd: str, check=True, timeout=120) -> str:
    return adb("shell", cmd, check=check, timeout=timeout)


def keys(a, bench_id: str) -> list[tuple[str, str]]:
    k = [
        ("route", f"benchmark:{MODELS[a.model]}"),
        ("bench-run", "1"),
        ("bench-exit", "1"),
        ("bench-id", bench_id),
        ("bench-backend", a.backend),
        ("bench-prefill", ",".join(map(str, a.prefill))),
        ("bench-decode", str(a.decode)),
        ("bench-runs", str(a.runs)),
        ("bench-warmup", str(a.warmup)),
        ("bench-reload", "1" if a.reload else "0"),
        ("bench-context", "4096"),
        ("bench-sessions", "0"),
    ]
    if a.threads:
        k.append(("bench-threads", str(a.threads)))
    if a.download:
        k += [("download", "1"), ("accept-license", "1")]
    if a.source:
        k.append(("source", a.source))
    return k


def run_android(a, bench_id: str, out: dict) -> dict | None:
    if PKG not in adb_sh(f"pm path {PKG}", check=False):
        raise RuntimeError(f"{PKG} is not installed on {SERIAL}")
    adb_sh("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard", check=False)
    device_t0 = adb_sh("date '+%Y-%m-%d %H:%M:%S.000'", check=False).strip()
    extras = " ".join(f"--es cavchat-{k} {shlex.quote(v)}" for k, v in keys(a, bench_id))
    cmd = f"am start -S -W -n {PKG}/.MainActivity {extras}"
    out["launch"] = cmd
    adb_sh(cmd)
    path = f"{EXT}/{bench_id}.json"
    t0 = time.time()
    first_pid = adb_sh(f"pidof {PKG}", check=False).strip().split()
    sampler = procmem.start([ADB, "-s", SERIAL], first_pid[0]) if first_pid else None
    result = None
    gone_since = None
    while time.time() - t0 < a.timeout:
        pid = adb_sh(f"pidof {PKG}", check=False).strip()
        if pid:
            gone_since = None
        text = adb("exec-out", f"cat {path} 2>/dev/null", check=False)
        if text.strip():
            try:
                result = json.loads(text)
            except json.JSONDecodeError:
                result = None
            if result and result.get("status") != "running":
                break
        if not pid:
            gone_since = gone_since or time.time()
            if time.time() - gone_since > 15:
                break
        time.sleep(1)
    out["sampled_peak"] = procmem.peaks(sampler) if sampler else {}
    crash = adb("logcat", "-b", "crash", "-d", "-T", device_t0, check=False)
    lines = [l for l in crash.splitlines() if PKG in l or "FATAL" in l or "Fatal signal" in l]
    if lines:
        out["crash_log"] = lines[-20:]
    adb_sh(f"rm -f {path}", check=False)
    adb_sh(f"am force-stop {PKG}", check=False)
    return result


def run_iossim(a, bench_id: str, workdir: str, out: dict) -> dict | None:
    dest = os.path.join(workdir, f"{bench_id}.json")
    args = [f"--cavchat-{k}={v}" for k, v in keys(a, bench_id)] + [f"--cavchat-bench-out={dest}"]
    cmd = ["xcrun", "simctl", "launch", "--terminate-running-process", SIM, PKG, *args]
    out["launch"] = " ".join(cmd[:6]) + " " + " ".join(args[:-1]) + " --cavchat-bench-out=<host path>"
    p = run(cmd)
    pid = p.stdout.strip().rpartition(":")[2].strip()
    t0 = time.time()
    peak_rss = peak_fp = 0
    result = None
    while time.time() - t0 < a.timeout:
        alive = run(["ps", "-o", "rss=", "-p", pid], check=False).stdout.strip() if pid else ""
        if alive.isdigit():
            peak_rss = max(peak_rss, int(alive) * 1024)
            peak_fp = max(peak_fp, footprint(pid) or 0)
        if os.path.exists(dest):
            try:
                result = json.load(open(dest))
            except json.JSONDecodeError:
                result = None
            if result and result.get("status") != "running":
                break
        if not alive:
            if not os.path.exists(dest):
                time.sleep(2)
                if not os.path.exists(dest):
                    break
        time.sleep(1)
    out["sampled_peak"] = {"resident": peak_rss or None, "footprint": peak_fp or None,
                           "note": "the app process: ps rss and footprint every ~1 s"}
    run(["xcrun", "simctl", "terminate", SIM, PKG], check=False)
    return result


def footprint(pid: str) -> int | None:
    """phys_footprint of a process of this user (macOS `footprint`), bytes."""
    out = run(["footprint", "-p", pid], check=False).stdout
    m = re.search(r"Footprint:\s+([\d.]+)\s+(KB|MB|GB)", out)
    return int(float(m.group(1)) * {"KB": 1 << 10, "MB": 1 << 20, "GB": 1 << 30}[m.group(2)]) if m else None


def rss(pid: str) -> int | None:
    v = run(["ps", "-o", "rss=", "-p", pid], check=False).stdout.strip()
    return int(v) * 1024 if v.isdigit() else None


def run_macos(a, bench_id: str, workdir: str, out: dict) -> dict | None:
    """The desktop app through Gradle (`:composeApp:run`, as docs/BENCHMARK.md says:
    `createDistributable` does not package on macOS while the app's version starts at 0)."""
    dest = os.path.join(workdir, f"{bench_id}.json")
    args = [f"--cavchat-{k}={v}" for k, v in keys(a, bench_id)] + [f"--cavchat-bench-out={dest}"]
    env = dict(os.environ, CAVCHAT_DATA_DIR=os.path.join(workdir, "app-data"))
    env.setdefault("ANDROID_HOME", os.path.expanduser("~/Library/Android/sdk"))
    out["launch"] = "CAVCHAT_DATA_DIR=<scratch> ./gradlew :composeApp:run --args=\"" + " ".join(args[:-1]) + " --cavchat-bench-out=<host path>\""
    p = subprocess.Popen([os.path.join(REPO, "gradlew"), "-q", ":composeApp:run", "--args=" + " ".join(args)], cwd=REPO,
                         env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    t0 = time.time()
    peak_rss = peak_fp = 0
    pid = ""
    while p.poll() is None and time.time() - t0 < a.timeout:
        if not pid:
            pid = run(["pgrep", "-f", f"cavchat.MainKt.*{bench_id}"], check=False).stdout.strip().split("\n")[0]
        if pid:
            peak_rss = max(peak_rss, rss(pid) or 0)
            peak_fp = max(peak_fp, footprint(pid) or 0)
        time.sleep(1)
    if p.poll() is None:
        p.terminate()
    _, err = p.communicate(timeout=60)
    out["exit_code"] = p.returncode
    out["sampled_peak"] = {"resident": peak_rss or None, "footprint": peak_fp or None,
                           "note": "the app's JVM: ps rss and footprint every ~1 s"}
    if p.returncode != 0:
        out["stderr_tail"] = [l for l in err.splitlines() if l.strip()][-15:]
    return json.load(open(dest)) if os.path.exists(dest) else None


# ------------------------------------------------------------------ the app's models
#
# A model the benchmark had the app download is taken out again afterwards, with the app
# stopped, through the runtime's own remove (mesh_bench --remove on the app's data
# directory): on Android as the app (`run-as`, debug build), on the simulator with
# `simctl spawn`. A model the app already had is left alone.


def _mesh_tool(platform: str, args: list[str]) -> str:
    if platform == "android":
        tmp, local = "/data/local/tmp/iag-app-tool", "code_cache/iag-app-tool"
        adb_sh(f"mkdir -p {tmp}")
        adb("push", f"{OURS_BIN}/android/mesh_bench", f"{OURS_BIN}/android/libmesh_ffi.so", tmp, timeout=300)
        inner = (f"mkdir -p {local} && cp {tmp}/* {local}/ && chmod 700 {local}/mesh_bench && cd {local} && "
                 f"LD_LIBRARY_PATH=. ./mesh_bench {' '.join(args)} --data-dir {APP_MESH_ANDROID}; "
                 f"cd /data/data/{PKG} && rm -rf {local}")
        try:
            return adb_sh(f"run-as {PKG} sh -c {shlex.quote(inner)}", check=False, timeout=600)
        finally:
            adb_sh(f"rm -rf {tmp}", check=False)
    data = run(["xcrun", "simctl", "get_app_container", SIM, PKG, "data"]).stdout.strip()
    return run(["xcrun", "simctl", "spawn", SIM, f"{OURS_BIN}/iossim/mesh_bench", *args, "--data-dir",
                os.path.join(data, "Documents", "mesh")], check=False, timeout=600).stdout


def app_has_model(platform: str, short: str) -> bool | None:
    """Whether the app's data holds the model (None: could not tell)."""
    stop_app(platform)
    try:
        d = json.loads(_mesh_tool(platform, ["--installed"]))
    except (json.JSONDecodeError, RuntimeError):
        return None
    return any(m.get("name") == MODELS[short] for m in d.get("models", []))


def app_remove_model(platform: str, short: str) -> dict:
    stop_app(platform)
    try:
        return json.loads(_mesh_tool(platform, ["--remove", "--model", MODELS[short]]))
    except (json.JSONDecodeError, RuntimeError) as ex:
        return {"removed": False, "error": str(ex)}


def stop_app(platform: str) -> None:
    if platform == "android":
        adb_sh(f"am force-stop {PKG}", check=False)
    elif platform == "iossim":
        run(["xcrun", "simctl", "terminate", SIM, PKG], check=False)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--platform", choices=["android", "iossim", "macos"], required=True)
    ap.add_argument("--model", choices=sorted(MODELS), required=True)
    ap.add_argument("--backend", choices=["cpu", "gpu", "auto"], default="gpu")
    ap.add_argument("--prefill", nargs="+", type=int, default=[128, 512, 1024])
    ap.add_argument("--decode", type=int, default=128)
    ap.add_argument("--runs", type=int, default=3)
    ap.add_argument("--warmup", type=int, default=0)
    ap.add_argument("--reload", type=int, default=1, help="1 (Gallery's way): load again before every run")
    ap.add_argument("--threads", type=int, default=0)
    ap.add_argument("--download", action="store_true", help="let the app pull a missing model first")
    ap.add_argument("--source", default="", help="CAVS DB server (default: the app's own setting)")
    ap.add_argument("--workdir", default="", help="iossim/macos: where results (and the desktop data) go")
    ap.add_argument("--timeout", type=float, default=3600)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()

    bench_id = f"bench-{a.model}-{a.backend}-{int(time.time())}".lower()
    workdir = a.workdir or os.path.dirname(os.path.abspath(a.out))
    out: dict = {"app": "CavChat", "package": PKG, "platform": a.platform, "model": a.model,
                 "settings": {k: getattr(a, k) for k in ("backend", "prefill", "decode", "runs", "warmup", "reload", "threads")},
                 "bench_id": bench_id}
    t0 = time.time()
    try:
        if a.platform == "android":
            res = run_android(a, bench_id, out)
        elif a.platform == "iossim":
            res = run_iossim(a, bench_id, workdir, out)
        else:
            res = run_macos(a, bench_id, workdir, out)
        out["result"] = res
        if res is None:
            out["error"] = "no result file (the app did not write one; see crash_log / stderr_tail)"
        elif res.get("status") != "done":
            out["error"] = f"status {res.get('status')}: {res.get('error')}"
    except Exception as ex:  # noqa: BLE001
        out["error"] = str(ex)
    out["wall_s"] = round(time.time() - t0, 1)
    with open(a.out, "w") as f:
        json.dump(out, f, indent=2)
    log(f"{a.platform} {a.model} {a.backend}: {(out.get('result') or {}).get('status')} {out.get('error') or ''}")


if __name__ == "__main__":
    main()
