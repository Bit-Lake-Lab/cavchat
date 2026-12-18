"""Our side of the IA Gallery comparison: Gemma 4 E4B and E2B from CAVS DB (the
repository `models/serve.sh` serves), run by CAVS Mesh's native engine through its C ABI,
on the Android emulator, the iOS simulator and macOS. Writes one JSON file per platform
run to benchmarks/results/ours/<platform>/, in the layout of Google's side.

    python3 benchmarks/ours/bench_ours.py --platform android   # emulator-5554
    python3 benchmarks/ours/bench_ours.py --platform macos
    python3 benchmarks/ours/bench_ours.py --platform iossim    # iag-iPhone

Per model:
  1. pull: an empty data directory, the model made ready (resolve, fetch, verify,
     materialize, load): bytes fetched, time per phase, size on disk;
then per model and device (cpu, gpu), from that data directory:
  2. cold load: the OS page cache dropped where allowed, one run of the 128-token prompt;
  3. for each prompt (128, 512, 1024 tokens): a new process (warm load), 1 warm-up run,
     then --runs measured runs (greedy, 128 generated tokens), median reported;
  4. the quality questions and the Gemma 4 tool-calling cases;
and FunctionGemma Mobile Actions on the Mobile Actions cases (pull, then each device).
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import shutil
import signal
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
BENCH = os.path.dirname(HERE)
sys.path.insert(0, os.path.join(BENCH, "google"))
import bench_google as g  # noqa: E402  (host and device facts, adb helpers, sanitizing)

IAG_DATA = g.IAG_DATA
BIN = os.environ.get("IAG_BIN_OURS", os.path.join(IAG_DATA, "ours", "bin"))
SDK = os.environ.get("MESH_SDK", os.path.join(IAG_DATA, "ours", "mesh-sdk"))
PORT = int(os.environ.get("IAG_PORT", "8787"))
SOURCE = os.environ.get("IAG_SOURCE", f"http://127.0.0.1:{PORT}")
PUBKEY = os.environ.get("IAG_PUBKEY", os.path.join(IAG_DATA, "keys", "iagallery.key.pub"))
DEV_DIR = "/data/local/tmp/iag-ours"
MODELS = {"E4B": "gemma-4-e4b-it", "E2B": "gemma-4-e2b-it"}
TOOLS_MODEL = "functiongemma-270m-mobile-actions"
LENGTHS = g.LENGTHS
GOOGLE_SHIM = os.path.join(g.BIN, "android", "libhwcap_mask.so")


def log(msg: str) -> None:
    print(f"[ours] {msg}", file=sys.stderr, flush=True)


class Target:
    """Where mesh_bench runs: android (adb), macos (host), iossim (simctl spawn)."""

    def __init__(self, name: str, workdir: str):
        self.name = name
        self.workdir = workdir
        self.preload = ""  # android: LD_PRELOAD, only if the engine needs the SVE workaround
        self.reverse_added = False

    def data_dir(self, tag: str) -> str:
        if self.name == "android":
            return f"{DEV_DIR}/data/{tag}"
        return os.path.join(self.workdir, "data", tag)

    def prepare(self, files: list[str]) -> None:
        if self.name != "android":
            return
        g.adb_sh(f"mkdir -p {DEV_DIR}/prompts {DEV_DIR}/data")
        for f in ("mesh_bench", "libmesh_ffi.so"):
            g.adb("push", os.path.join(BIN, "android", f), f"{DEV_DIR}/")
        if os.path.exists(GOOGLE_SHIM):
            g.adb("push", GOOGLE_SHIM, f"{DEV_DIR}/")
        for p in files:
            g.adb("push", p, f"{DEV_DIR}/prompts/")
        # The emulator reaches the host's server through adb reverse (the app would use
        # 10.0.2.2; the bytes are the same). Left alone if someone else set it up.
        if f"tcp:{PORT}" not in g.adb("reverse", "--list", check=False):
            g.adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
            self.reverse_added = True

    def cleanup(self, keep: bool) -> None:
        if self.name == "android":
            g.adb_sh(f"rm -f {DEV_DIR}/out-*.json", check=False)
            if not keep:
                g.adb_sh(f"rm -rf {DEV_DIR}", check=False)
            if self.reverse_added:
                g.adb("reverse", "--remove", f"tcp:{PORT}", check=False)
        elif not keep:
            shutil.rmtree(os.path.join(self.workdir, "data"), ignore_errors=True)

    def fresh_dir(self, path: str) -> None:
        if self.name == "android":
            g.adb_sh(f"rm -rf {path} && mkdir -p {path}")
        else:
            shutil.rmtree(path, ignore_errors=True)
            os.makedirs(path)

    def remove_dir(self, path: str) -> None:
        if self.name == "android":
            g.adb_sh(f"rm -rf {path}", check=False)
        else:
            shutil.rmtree(path, ignore_errors=True)

    def dir_bytes(self, path: str) -> int:
        if self.name == "android":
            out = g.adb_sh(f"du -sk {path} | cut -f1", check=False).strip()
        else:
            out = g.run(["du", "-sk", path], check=False).stdout.split("\t")[0].strip()
        return int(out) * 1024 if out.isdigit() else -1

    def drop_page_cache(self) -> str:
        if self.name == "android":
            r = g.adb_sh("su 0 sh -c 'sync; echo 3 > /proc/sys/vm/drop_caches' && echo ok", check=False).strip()
            return "dropped (echo 3 > drop_caches)" if r.endswith("ok") else "not dropped"
        r = g.run(["sudo", "-n", "/usr/sbin/purge"], check=False)
        return "purged (sudo purge)" if r.returncode == 0 else "not dropped (purge needs sudo)"

    def prompt_path(self, host_path: str) -> str:
        return f"{DEV_DIR}/prompts/{os.path.basename(host_path)}" if self.name == "android" else host_path

    def bench(self, model: str, device: str, data: str, args: list[str], label: str, timeout: float) -> dict:
        common = ["--source", SOURCE, "--data-dir", data, "--model", model, "--device", device, "--label", label]
        key = open(PUBKEY).read().strip()
        before = g.load_probe()
        t0 = time.time()
        if self.name == "android":
            out = f"{DEV_DIR}/out-{label}.json"
            pre = f"LD_PRELOAD={DEV_DIR}/libhwcap_mask.so " if self.preload else ""
            cmd = (f"cd {DEV_DIR} && LD_LIBRARY_PATH={DEV_DIR} {pre}./mesh_bench "
                   + " ".join(common + args) + f" --requires 'signed-by {key}' --out {out}")
            p = g.run([g.ADB, "-s", g.SERIAL, "shell", cmd], timeout=timeout, check=False)
            text = g.adb_sh(f"cat {out} 2>/dev/null", check=False)
            g.adb_sh(f"rm -f {out}", check=False)
            extra = {}
        else:
            out = os.path.join(self.workdir, f"out-{label}.json")
            exe = os.path.join(BIN, "macos" if self.name == "macos" else "iossim", "mesh_bench")
            harness = [exe, *common, *args, "--requires", f"signed-by {key}", "--out", out]
            cmd = ["/usr/bin/time", "-l", *harness] if self.name == "macos" else ["xcrun", "simctl", "spawn", g.SIM, *harness]
            p = g.run(cmd, timeout=timeout, check=False)
            text = open(out).read() if os.path.exists(out) else ""
            extra = g.parse_time_l(p.stderr) if self.name == "macos" else {}
        try:
            res = json.loads(text)
        except json.JSONDecodeError:
            res = {"status": "error", "error": f"no JSON (exit {p.returncode})"}
        if p.returncode != 0:
            res.setdefault("process", {})["exit_code"] = p.returncode
            tail = [l for l in (p.stderr + p.stdout).splitlines() if l.strip()]
            res["process"]["stderr_tail"] = tail[-15:]
            # 132 = 128 + SIGILL (the shell's code for a process killed by the signal).
            if p.returncode in (132, -4) or "Illegal instruction" in p.stderr + p.stdout:
                res["process"]["signal"] = "SIGILL"
        if extra:
            res["time_l"] = extra
        res["wall_s"] = round(time.time() - t0, 3)
        res["host_load"] = {"before": before, "after": g.load_probe()}
        return res


def summarize(e: dict) -> dict:
    m = e.get("median") or {}
    mem = e.get("memory") or {}
    load = e.get("load") or {}
    runs = [r for r in e.get("runs", []) if r.get("ok")]
    return {
        "status": e.get("status"),
        "load_s": load.get("total_s"),
        "ttft_s": m.get("ttft_s") if m.get("ttft_s") is not None else m.get("engine_ttft_s"),
        "prefill_tps": m.get("engine_prefill_tps"),
        "decode_tps": m.get("decode_tps_wall") if m.get("decode_tps_wall") is not None else m.get("engine_decode_tps"),
        "decode_tps_engine": m.get("engine_decode_tps"),
        "prefill_tokens": int(runs[0]["engine"]["prefill_tokens"]) if runs and runs[0]["engine"].get("prefill_tokens") else None,
        "decode_tokens": [int(r["engine"]["decode_tokens"] or 0) for r in runs],
        "peak_rss_bytes": (e.get("time_l") or {}).get("max_rss_bytes") or mem.get("peak_rss_bytes"),
        "peak_footprint_bytes": (e.get("time_l") or {}).get("peak_footprint_bytes") or g.split_peak(e, "footprint"),
        "peak_anon_bytes": g.split_peak(e, "anon"),
        "peak_file_bytes": g.split_peak(e, "file"),
        "device_used": ((runs[0].get("mesh") or {}).get("device") if runs else None) or (e.get("ensure") or {}).get("device"),
        "error": ((e.get("error") or "") + (" [SIGILL]" if (e.get("process") or {}).get("signal") else ""))[:300] or None,
    }


REPO = os.path.dirname(BENCH)
APP_PKG = "com.bitlakelab.iagallery"
APP_BUILDS = {
    "apk_debug": os.path.join(REPO, "composeApp", "build", "outputs", "apk", "debug", "composeApp-debug.apk"),
    "apk_release_unsigned": os.path.join(REPO, "composeApp", "build", "outputs", "apk", "release", "composeApp-release-unsigned.apk"),
    "ios_simulator_app_debug": os.path.join(REPO, "build", "ios", "Build", "Products", "Debug-iphonesimulator", "IAGallery.app"),
}


def du_bytes(path: str) -> int | None:
    if not os.path.exists(path):
        return None
    out = g.run(["du", "-sk", path], check=False).stdout.split("\t")[0].strip()
    return int(out) * 1024 if out.isdigit() else None


def app_size(platform: str) -> dict:
    if platform == "android":
        sizes = g.android_app_size(APP_PKG, APP_BUILDS["apk_debug"])
        rel = APP_BUILDS["apk_release_unsigned"]
        sizes["apk_release_unsigned_bytes"] = os.path.getsize(rel) if os.path.exists(rel) else None
        sizes["note"] = "debug APK installed; the release APK (unsigned, not minified) only measured"
        return sizes
    if platform == "iossim":
        installed = g.run(["xcrun", "simctl", "get_app_container", g.SIM, APP_PKG, "app"], check=False).stdout.strip()
        return {"package": APP_PKG, "app_bundle_bytes": du_bytes(APP_BUILDS["ios_simulator_app_debug"]),
                "installed_bytes": du_bytes(installed) if installed else None,
                "note": "Debug build for the simulator (arm64 simulator slice); a device Release build was not made"}
    return {"package": APP_PKG, "app_bundle_bytes": None,
            "note": "not measured: createDistributable does not package on macOS (jpackage refuses app-version 0.1.0)"}


def app_block(args, doc: dict, workdir: str) -> None:
    """IA Gallery's Benchmark screen for every model and device, Gallery's way by default
    (a load before every run, no warm-up), plus the app's size."""
    sys.path.insert(0, os.path.join(HERE, "app"))
    import iag_bench  # noqa: E402

    doc["entries"].append({"model": "-", "backend": "-", "kind": "app_size", "app": "IA Gallery", "sizes": app_size(args.platform)})
    for short in args.models:
        had = iag_bench.app_has_model(args.platform, short) if args.platform != "macos" else False
        log(f"IA Gallery app {short}: model already in the app: {had}")
        for backend in args.backends:
            out = os.path.join(workdir, f"app-{short}-{backend}.json")
            cmd = [sys.executable, os.path.join(HERE, "app", "iag_bench.py"), "--platform", args.platform,
                   "--model", short, "--backend", backend, "--prefill", *map(str, args.lengths),
                   "--decode", str(args.max_tokens), "--runs", str(args.runs), "--warmup", "0", "--reload", "1",
                   "--download", "--workdir", workdir, "--timeout", str(args.timeout), "--out", out]
            if args.threads > 0:
                cmd += ["--threads", str(args.threads)]
            log(f"IA Gallery app {short} {backend}")
            before = g.load_probe()
            p = g.run(cmd, timeout=args.timeout * 2, check=False)
            res = json.load(open(out)) if os.path.exists(out) else {"error": p.stderr[-2000:]}
            res["host_load"] = {"before": before, "after": g.load_probe()}
            doc["entries"].append({"model": short, "backend": backend, "kind": "iag_app", "raw": res})
            r = res.get("result") or {}
            log(f"  -> {r.get('status')} {res.get('error') or ''}")
        if args.platform != "macos" and had is False:
            rm = iag_bench.app_remove_model(args.platform, short)
            log(f"IA Gallery app {short}: downloaded for the benchmark, removed again: {rm}")
            doc.setdefault("app_cleanup", []).append({"model": short, "result": rm})
    if args.platform == "macos":
        shutil.rmtree(os.path.join(workdir, "app-data"), ignore_errors=True)


def summarize_pull(e: dict, data_bytes: int) -> dict:
    phases = {p["phase"]: p for p in e.get("phases") or []}
    load = phases.get("load")
    pull_s = (load["start_s"] if load else (e.get("load") or {}).get("ensure_s"))
    return {
        "status": e.get("status"),
        "bytes_fetched": (e.get("ensure") or {}).get("bytes_fetched"),
        "pull_s": pull_s,
        "phase_s": {k: round(p["end_s"] - p["start_s"], 3) for k, p in phases.items()},
        "load_s": (e.get("load") or {}).get("engine_load_ms", 0) / 1000 if (e.get("load") or {}).get("engine_load_ms") else None,
        "data_dir_bytes": data_bytes,
        "bytes_on_disk": (e.get("installed") or {}).get("bytes_on_disk"),
        "peak_rss_bytes": (e.get("time_l") or {}).get("max_rss_bytes") or (e.get("memory") or {}).get("peak_rss_bytes"),
        "error": (e.get("error") or "")[:300] or None,
    }


def catalog_bytes() -> dict:
    try:
        out = g.run(["curl", "-sf", f"{SOURCE}/v1/objects/data?ns=files&key=catalog.json"], check=True).stdout
        return {m["model"]: m.get("bytes") for m in json.loads(out).get("models", []) if m.get("model")}
    except Exception as ex:  # noqa: BLE001
        return {"error": str(ex)}


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--platform", choices=["android", "macos", "iossim"], required=True)
    ap.add_argument("--models", nargs="+", default=["E4B", "E2B"], choices=sorted(MODELS))
    ap.add_argument("--backends", nargs="+", default=["cpu", "gpu"])
    ap.add_argument("--lengths", nargs="+", type=int, default=list(LENGTHS))
    ap.add_argument("--runs", type=int, default=3)
    ap.add_argument("--warmup", type=int, default=1)
    ap.add_argument("--max-tokens", type=int, default=128)
    ap.add_argument("--only-pull", action="store_true",
                    help="only the pull of each model (download and storage), nothing timed after it")
    ap.add_argument("--no-prompts", action="store_true",
                    help="skip the timed prompt runs (the cold load still runs, as the gate)")
    ap.add_argument("--no-quality", action="store_true", help="skip the quality questions")
    ap.add_argument("--no-tools", action="store_true", help="skip the tool-calling cases")
    ap.add_argument("--no-media", action="store_true", help="skip the image and audio questions")
    ap.add_argument("--quality-max-tokens", type=int, default=256)
    ap.add_argument("--threads", type=int, default=0, help="CPU threads; 0 leaves the engine's default")
    ap.add_argument("--hwcap-mask", choices=["auto", "on", "off"], default="auto",
                    help="android: the SVE hwcap shim; auto uses it only after a SIGILL without it")
    ap.add_argument("--quiet-machine", action="store_true", help="declare that no other jobs are running")
    ap.add_argument("--keep-device-files", action="store_true")
    ap.add_argument("--app", action="store_true",
                    help="also drive IA Gallery's own Benchmark screen (ours/app/iag_bench.py), as Gallery's")
    ap.add_argument("--app-only", action="store_true", help="only the app's Benchmark screen (and the app's size)")
    ap.add_argument("--timeout", type=float, default=3600)
    ap.add_argument("--out-dir", default=os.path.join(BENCH, "results", "ours"))
    args = ap.parse_args()
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(143))

    stamp = dt.datetime.now().strftime("%Y%m%dT%H%M%S")
    plat_dir = {"android": "android-emulator", "macos": "macos", "iossim": "ios-simulator"}[args.platform]
    out_dir = os.path.join(args.out_dir, plat_dir)
    os.makedirs(out_dir, exist_ok=True)
    out_path = os.path.join(out_dir, f"{stamp}.json")
    os.makedirs(os.path.join(IAG_DATA, "ours", "work"), exist_ok=True)
    workdir = tempfile.mkdtemp(prefix=f"{args.platform}-", dir=os.path.join(IAG_DATA, "ours", "work"))
    manifest = json.load(open(os.path.join(BENCH, "prompts", "manifest.json")))
    prompts = [os.path.join(BENCH, "prompts", "perf", f"p{n}.txt") for n in args.lengths]
    questions = os.path.join(BENCH, "prompts", "quality", "questions.jsonl")
    tools_g4 = os.path.join(BENCH, "prompts", "tools", "gemma4.jsonl")
    tools_ma = os.path.join(BENCH, "prompts", "tools", "mobile_actions.jsonl")
    media = os.path.join(BENCH, "prompts", "media", "cases.jsonl")
    media_files = [os.path.join(BENCH, "prompts", "media", json.loads(l).get("image") or json.loads(l).get("audio"))
                   for l in open(media) if l.strip()]
    target = Target(args.platform, workdir)
    if args.platform == "android" and args.hwcap_mask == "on":
        target.preload = "on"
    extra = ["--threads", str(args.threads)] if args.threads > 0 else []
    sdk_commit = open(os.path.join(SDK, "COMMIT")).read().split() if os.path.exists(os.path.join(SDK, "COMMIT")) else []
    started = g.host_info()
    doc: dict = {
        "side": "ours",
        "platform": plat_dir,
        "started_at": dt.datetime.now().astimezone().isoformat(timespec="seconds"),
        "runtime": {
            "cavs_mesh": {"commit": sdk_commit[0] if sdk_commit else None, "tree": sdk_commit[1] if len(sdk_commit) > 1 else None,
                          "library": {"android": "libmesh_ffi.so aarch64-linux-android", "macos": "libmesh_ffi.dylib aarch64-apple-darwin",
                                      "iossim": "libmesh_ffi.a aarch64-apple-ios-sim (static)"}[args.platform],
                          "engine": "native", "features": "jni,native-gpu (as scripts/build-sdk.sh)"},
            "source": SOURCE if args.platform != "android" else f"{SOURCE} (adb reverse to the host's server)",
            "requires": "signed-by <keys/iagallery.key.pub>",
            "harness": "benchmarks/ours/harness/mesh_bench.c",
        },
        "models": {m: {"model": MODELS[m], "catalog_bytes": None} for m in args.models},
        "method": {
            "sampler": "greedy (temperature 0)", "max_tokens": args.max_tokens, "runs": args.runs, "warmup_runs": args.warmup,
            "aggregate": "median", "prompts": manifest["prompts"], "threads": args.threads or "engine default",
            "chat_template": "model's own (cavs_mesh_chat_stream), thinking off",
            "prompt_reuse": "off: no session, engine_args.sessions 0 (the engine keeps 4 conversations by default "
                            "and reuses a shared prefix; off here so every run reads its whole prompt)",
            "context": 4096,
        },
        "host": started,
        "entries": [],
    }
    cat = catalog_bytes()
    for m in args.models:
        doc["models"][m]["catalog_bytes"] = cat.get(MODELS[m]) if isinstance(cat, dict) else None
    if args.platform == "android":
        doc["device"] = g.android_info()
    elif args.platform == "iossim":
        doc["device"] = g.ios_info()
        doc["device"]["note"] = "mesh_bench runs as an iOS-simulator process via `xcrun simctl spawn` (no app bundle)"

    def run(model: str, device: str, data: str, a: list[str], label: str) -> dict:
        e = target.bench(model, device, data, a + extra, label, args.timeout)
        if (args.platform == "android" and args.hwcap_mask == "auto" and not target.preload
                and (e.get("process") or {}).get("signal") == "SIGILL" and os.path.exists(GOOGLE_SHIM)):
            log(f"{label}: SIGILL; again with the SVE hwcap shim")
            doc["entries"].append({"model": model, "backend": device, "kind": "sigill", "label": label, "raw": e})
            target.preload = "on"
            e = target.bench(model, device, data, a + extra, label, args.timeout)
        return e

    try:
        target.prepare(prompts + [questions, tools_g4, tools_ma, media] + media_files)
        pulls = [(m, MODELS[m]) for m in args.models]
        if not args.no_tools:
            pulls.append(("MA", TOOLS_MODEL))
        for short, model in pulls if not args.app_only else []:
            data = target.data_dir(short)
            target.fresh_dir(data)
            page = target.drop_page_cache()
            log(f"{short}: pull into an empty data directory")
            e = run(model, "cpu", data, ["--pull-only"], f"{short}-pull")
            s = summarize_pull(e, target.dir_bytes(data))
            doc["entries"].append({"model": short, "backend": "cpu", "kind": "pull", "page_cache": page,
                                   "catalog_bytes": cat.get(model) if isinstance(cat, dict) else None, "summary": s, "raw": e})
            log(f"  -> {s}")
            if e.get("status") != "ok" or args.only_pull:
                if not args.keep_device_files:
                    target.remove_dir(data)
                continue
            for backend in args.backends:
                tag = f"{short}-{backend}"
                if short == "MA":
                    e = run(model, backend, data, ["--tools-jsonl", target.prompt_path(tools_ma), "--max-tokens",
                                                   str(args.quality_max_tokens)], f"{tag}-tools")
                    doc["entries"].append({"model": short, "backend": backend, "kind": "tools", "cases": "mobile_actions",
                                           "answers": e.get("answers"), "raw": {k: v for k, v in e.items() if k != "answers"}})
                    log(f"{tag} tools: {e.get('status')} {len(e.get('answers') or [])} answers {e.get('error') or ''}")
                    continue
                page = target.drop_page_cache()
                log(f"{tag}: cold load ({page})")
                e = run(model, backend, data, ["--prompt", target.prompt_path(prompts[0]), "--runs", "1",
                                               "--max-tokens", str(args.max_tokens)], f"{tag}-cold")
                doc["entries"].append({"model": short, "backend": backend, "kind": "cold_load", "page_cache": page,
                                       "prompt_tokens": args.lengths[0], "summary": summarize(e), "raw": e})
                log(f"  -> {summarize(e)}")
                if e.get("status") != "ok":
                    continue
                for n, p in zip(args.lengths, prompts) if not args.no_prompts else []:
                    e = run(model, backend, data, ["--prompt", target.prompt_path(p), "--runs", str(args.runs),
                                                   "--warmup", str(args.warmup), "--max-tokens", str(args.max_tokens)], f"{tag}-p{n}")
                    doc["entries"].append({"model": short, "backend": backend, "kind": "prompt", "prompt_tokens": n,
                                           "summary": summarize(e), "raw": e})
                    log(f"{tag} p{n}: {summarize(e)}")
                if not args.no_quality:
                    e = run(model, backend, data, ["--prompts-jsonl", target.prompt_path(questions), "--max-tokens",
                                                   str(args.quality_max_tokens)], f"{tag}-quality")
                    doc["entries"].append({"model": short, "backend": backend, "kind": "quality",
                                           "answers": e.get("answers"), "raw": {k: v for k, v in e.items() if k != "answers"}})
                    log(f"{tag} quality: {e.get('status')} {len(e.get('answers') or [])} answers")
                if not args.no_tools:
                    e = run(model, backend, data, ["--tools-jsonl", target.prompt_path(tools_g4), "--max-tokens",
                                                   str(args.quality_max_tokens)], f"{tag}-tools")
                    doc["entries"].append({"model": short, "backend": backend, "kind": "tools", "cases": "gemma4",
                                           "answers": e.get("answers"), "raw": {k: v for k, v in e.items() if k != "answers"}})
                    log(f"{tag} tools: {e.get('status')} {len(e.get('answers') or [])} answers")
                if not args.no_media:
                    e = run(model, backend, data, ["--media-jsonl", target.prompt_path(media), "--max-tokens",
                                                   str(args.quality_max_tokens)], f"{tag}-media")
                    doc["entries"].append({"model": short, "backend": backend, "kind": "media",
                                           "answers": e.get("answers"), "raw": {k: v for k, v in e.items() if k != "answers"}})
                    ok = sum(1 for a in e.get("answers") or [] if a.get("ok"))
                    log(f"{tag} media: {e.get('status')} {ok}/{len(e.get('answers') or [])} answered")
            doc["entries"].append({"model": short, "backend": "-", "kind": "data_dir", "bytes": target.dir_bytes(data),
                                   "note": "the model's data directory (CAVS DB objects and the engine's view) after the runs"})
            if not args.keep_device_files:
                target.remove_dir(data)
        if args.app or args.app_only:
            app_block(args, doc, workdir)
        doc["hwcap_shim"] = bool(target.preload)
    finally:
        target.cleanup(keep=args.keep_device_files)
        ended = g.host_info()
        doc["host_at_end"] = ended
        doc["ended_at"] = dt.datetime.now().astimezone().isoformat(timespec="seconds")
        doc["load_note"] = g.load_note(started, ended, args.quiet_machine)
        with open(out_path, "w") as f:
            json.dump(g.sanitize(doc), f, indent=2)
            f.write("\n")
        shutil.rmtree(workdir, ignore_errors=True)
        log(f"wrote {out_path}")


if __name__ == "__main__":
    main()
