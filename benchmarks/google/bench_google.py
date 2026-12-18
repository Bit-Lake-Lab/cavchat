"""Google side of the IA Gallery comparison: LiteRT-LM v0.21.0 (and the Gallery 1.0.25
app on Android) with Gemma 4 E4B and E2B, on the Android emulator, the iOS simulator and
macOS. Writes one JSON file per platform run to benchmarks/results/google/<platform>/.

    python3 benchmarks/google/bench_google.py --platform android   # emulator-5554
    python3 benchmarks/google/bench_google.py --platform macos
    python3 benchmarks/google/bench_google.py --platform iossim    # iag-iPhone

Per model and backend:
  1. cold load: a fresh LiteRT-LM cache directory (and, where allowed, the OS page cache
     dropped), one run of the 128-token prompt, no warm-up;
  2. for each prompt (128, 512, 1024 tokens): a new process (warm load), 1 warm-up run,
     then --runs measured runs (greedy, 128 generated tokens), median reported;
  3. LiteRT-LM's own benchmark mode with the same lengths (synthetic tokens), the
     numbers Gallery's Benchmark screen shows;
  4. on Android with --gallery-app, Gallery 1.0.25's Benchmark screen itself.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import platform as pyplatform
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
BENCH = os.path.dirname(HERE)
IAG_DATA = os.environ.get("IAG_DATA", "/Volumes/Data/iagallery")
BIN = os.environ.get("IAG_BIN", os.path.join(IAG_DATA, "google", "bin"))
ADB = os.environ.get("ADB", os.path.expanduser("~/Library/Android/sdk/platform-tools/adb"))
SERIAL = os.environ.get("ANDROID_SERIAL", "emulator-5554")
SIM = os.environ.get("IAG_SIM_UDID", "A72E8643-60BE-4FA1-B9F0-C88C9B6551A5")  # iag-iPhone
DEV_DIR = "/data/local/tmp/iag-google"
MODELS = {"E4B": "gemma-4-E4B-it.litertlm", "E2B": "gemma-4-E2B-it.litertlm"}
LENGTHS = (128, 512, 1024)


def log(msg: str) -> None:
    print(f"[google] {msg}", file=sys.stderr, flush=True)


def run(cmd: list[str], timeout: float | None = None, check: bool = True, **kw) -> subprocess.CompletedProcess:
    p = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, **kw)
    if check and p.returncode != 0:
        raise RuntimeError(f"{' '.join(cmd)} failed ({p.returncode}): {p.stderr[-2000:]}")
    return p


def adb(*args: str, timeout: float | None = 600, check: bool = True) -> str:
    return run([ADB, "-s", SERIAL, *args], timeout=timeout, check=check).stdout


def adb_sh(cmd: str, timeout: float | None = 3600, check: bool = True) -> str:
    return adb("shell", cmd, timeout=timeout, check=check)


def sha256(path: str) -> str:
    return run(["shasum", "-a", "256", path]).stdout.split()[0]


# ------------------------------------------------------------------ machine and load


def host_info() -> dict:
    def sysctl(k: str) -> str:
        return run(["sysctl", "-n", k], check=False).stdout.strip()

    load = os.getloadavg()
    top = run(["ps", "-Ao", "pcpu,comm", "-r"], check=False).stdout.splitlines()[1:9]
    return {
        "model": sysctl("hw.model"),
        "cpu": sysctl("machdep.cpu.brand_string"),
        "cores": int(sysctl("hw.ncpu") or 0),
        "memory_bytes": int(sysctl("hw.memsize") or 0),
        "macos": run(["sw_vers", "-productVersion"], check=False).stdout.strip(),
        "loadavg_1_5_15": [round(x, 2) for x in load],
        # %CPU and program name only: full command lines carry local paths.
        "top_processes_pcpu": [short_proc(t) for t in top],
    }


# Programs that are the benchmark's own: this runner's descendants (harnesses, adb, xcrun,
# time), the benchmark's emulator (AVD iag_api35, emulator-5554; any other emulator counts
# as other load), the simulator's processes and the apps under test (a desktop IA Gallery
# without benchmark launch keys counts as other load). Their CPU is not "other load".
BENCH_AVD = os.environ.get("IAG_AVD", "iag_api35")
# The harnesses by name too: on the simulator `simctl spawn` makes them children of
# launchd_sim, not of this runner.
BENCH_NAMES = ("mesh_bench", "litert_bench", "IAGallery", "IA Gallery", "SimRenderServer", "launchd_sim",
               "simdiskimaged")


def load_probe() -> dict:
    """The 1/5/15-minute load average, and the CPU (%, summed) of programs that are not
    the benchmark: what decides whether a block ran on a quiet machine."""
    rows = run(["ps", "-Ao", "pid=,ppid=,pcpu=,command="], check=False).stdout.splitlines()
    procs = {}
    for r in rows:
        parts = r.split(None, 3)
        if len(parts) == 4:
            try:
                procs[int(parts[0])] = (int(parts[1]), float(parts[2]), parts[3])
            except ValueError:
                continue
    mine = {os.getpid()}
    for _ in range(8):
        mine |= {pid for pid, (ppid, _, _) in procs.items() if ppid in mine}
    others = []
    for pid, (ppid, v, cmd) in procs.items():
        exe = cmd.split(" -")[0]
        name = os.path.basename(exe)
        bench = (pid in mine or "CoreSimulator" in exe or any(b in name for b in BENCH_NAMES)
                 or (name.startswith("qemu-system") and f"-avd {BENCH_AVD}" in cmd)
                 or (name == "java" and "--iag-bench-run" in cmd))
        if v > 0 and not bench:
            others.append((v, name))
    others.sort(reverse=True)
    return {"loadavg": [round(x, 2) for x in os.getloadavg()],
            "others_pcpu": round(sum(v for v, _ in others), 1),
            "top_others": [f"{v} {n}" for v, n in others[:4]]}


def short_proc(line: str) -> str:
    pcpu, _, cmd = line.strip().partition(" ")
    return f"{pcpu} {os.path.basename(cmd.strip())}"


# Process names in the load probes that would only name the operator's own tools.
PRIVATE_PROCS = {"claude": "agent-cli"}


def sanitize(o):
    """Paths inside the repository become repository-relative, and the operator's own tools
    in process lists ("<cpu> <name>") get a generic name; the rest is unchanged."""
    root = os.path.dirname(BENCH) + os.sep
    if isinstance(o, dict):
        return {k: sanitize(v) for k, v in o.items()}
    if isinstance(o, list):
        return [sanitize(v) for v in o]
    if isinstance(o, str):
        m = re.fullmatch(r"(\d+(?:\.\d+)?) (\S+)", o)
        if m and m.group(2) in PRIVATE_PROCS:
            return f"{m.group(1)} {PRIVATE_PROCS[m.group(2)]}"
        if root in o:
            return o.replace(root, "")
    return o


def load_note(start: dict, end: dict, quiet: bool) -> str:
    if quiet:
        return "final run: declared quiet machine (no builds running)"
    return (
        "PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on "
        f"the host; load average {start['loadavg_1_5_15'][0]} at start, {end['loadavg_1_5_15'][0]} at end. "
        "Do not compare these numbers with a quiet-machine run."
    )


def android_info() -> dict:
    g = lambda k: adb_sh(f"getprop {k}", check=False).strip()  # noqa: E731
    mem = adb_sh("head -1 /proc/meminfo", check=False).split()
    return {
        "serial": SERIAL,
        "avd": adb("emu", "avd", "name", check=False).splitlines()[0].strip() if SERIAL.startswith("emulator") else "",
        "fingerprint": g("ro.build.fingerprint"),
        "abi": g("ro.product.cpu.abi"),
        "cpus": int(adb_sh("nproc", check=False).strip() or 0),
        "mem_total_kib": int(mem[1]) if len(mem) > 1 else 0,
        "cpu_features": adb_sh("grep -m1 Features /proc/cpuinfo", check=False).strip(),
        "gpu": {"egl": g("ro.hardware.egl"), "vulkan": g("ro.hardware.vulkan"), "opencl": "none (emulator)"},
    }


def ios_info() -> dict:
    out = run(["xcrun", "simctl", "list", "devices", "-j"]).stdout
    for runtime, devs in json.loads(out)["devices"].items():
        for d in devs:
            if d["udid"] == SIM:
                return {"udid": SIM, "name": d["name"], "runtime": runtime, "state": d["state"]}
    return {"udid": SIM}


# ------------------------------------------------------------------ one harness process


class Target:
    """Where litert_bench runs: android (adb), macos (host), iossim (simctl spawn)."""

    def __init__(self, name: str, workdir: str):
        self.name = name
        self.workdir = workdir  # host dir for macos/iossim outputs and caches

    def prepare(self, models: list[str], prompts: list[str]) -> None:
        if self.name == "android":
            adb_sh(f"mkdir -p {DEV_DIR}/prompts {DEV_DIR}/cache")
            for f in ("litert_bench", "liblitert-lm.so", "libhwcap_mask.so"):
                adb("push", os.path.join(BIN, "android", f), f"{DEV_DIR}/")
            for p in prompts:
                adb("push", p, f"{DEV_DIR}/prompts/")
            for m in models:
                local = os.path.join(IAG_DATA, "litertlm", MODELS[m])
                size = os.path.getsize(local)
                have = adb_sh(f"stat -c %s {DEV_DIR}/{MODELS[m]} 2>/dev/null", check=False).strip()
                if have != str(size):
                    log(f"pushing {MODELS[m]} to {DEV_DIR}")
                    adb("push", local, f"{DEV_DIR}/", timeout=1800)

    def cleanup(self, remove_models: bool) -> None:
        if self.name == "android":
            adb_sh(f"rm -rf {DEV_DIR}/cache {DEV_DIR}/out-*.json", check=False)
            if remove_models:
                adb_sh(f"rm -rf {DEV_DIR}", check=False)
                # Model files pushed into Gallery's storage by gallery_bench.py.
                adb_sh("rm -rf /sdcard/Android/data/com.google.ai.edge.gallery/files/Gemma_4_E*_it", check=False)
                # LiteRT-LM caches left by crashed Gallery sessions (cache/benchmark_<ms>, up to 2 GB each).
                adb_sh("su 0 sh -c 'rm -rf /data/data/com.google.ai.edge.gallery/cache/benchmark_*'", check=False)

    def fresh_cache(self, tag: str) -> str:
        if self.name == "android":
            path = f"{DEV_DIR}/cache/{tag}"
            adb_sh(f"rm -rf {path} && mkdir -p {path}")
            return path
        path = os.path.join(self.workdir, "cache", tag)
        shutil.rmtree(path, ignore_errors=True)
        os.makedirs(path)
        return path

    def cache_bytes(self, path: str) -> int:
        if self.name == "android":
            out = adb_sh(f"du -sk {path} | cut -f1", check=False).strip()
        else:
            out = run(["du", "-sk", path], check=False).stdout.split("\t")[0].strip()
        return int(out) * 1024 if out.isdigit() else -1

    def drop_page_cache(self) -> str:
        if self.name == "android":
            r = adb_sh("su 0 sh -c 'sync; echo 3 > /proc/sys/vm/drop_caches' && echo ok", check=False).strip()
            return "dropped (echo 3 > drop_caches)" if r.endswith("ok") else "not dropped"
        r = run(["sudo", "-n", "/usr/sbin/purge"], check=False)
        return "purged (sudo purge)" if r.returncode == 0 else "not dropped (purge needs sudo)"

    extra_args: list[str] = []

    def bench(self, model: str, backend: str, args: list[str], cache: str, label: str, timeout: float) -> dict:
        common = ["--backend", backend, "--cache-dir", cache, "--label", label, *self.extra_args]
        before = load_probe()
        t0 = time.time()
        if self.name == "android":
            out = f"{DEV_DIR}/out-{label}.json"
            cmd = (
                f"cd {DEV_DIR} && LD_LIBRARY_PATH={DEV_DIR} LD_PRELOAD={DEV_DIR}/libhwcap_mask.so "
                f"./litert_bench --model {DEV_DIR}/{MODELS[model]} "
                + " ".join(common + args)
                + f" --out {out}"
            )
            p = run([ADB, "-s", SERIAL, "shell", cmd], timeout=timeout, check=False)
            text = adb_sh(f"cat {out} 2>/dev/null", check=False)
            adb_sh(f"rm -f {out}", check=False)
            extra = {}
        else:
            out = os.path.join(self.workdir, f"out-{label}.json")
            model_path = os.path.join(IAG_DATA, "litertlm", MODELS[model])
            exe = os.path.join(BIN, "macos" if self.name == "macos" else "iossim", "litert_bench")
            harness = [exe, "--model", model_path, *common, *args, "--out", out]
            if self.name == "macos":
                cmd = ["/usr/bin/time", "-l", *harness]
            else:
                cmd = ["xcrun", "simctl", "spawn", SIM, *harness]
            p = run(cmd, timeout=timeout, check=False)
            text = open(out).read() if os.path.exists(out) else ""
            extra = parse_time_l(p.stderr) if self.name == "macos" else {}
        try:
            res = json.loads(text)
        except json.JSONDecodeError:
            res = {"status": "error", "error": f"no JSON (exit {p.returncode})"}
        if p.returncode != 0:
            res.setdefault("process", {})["exit_code"] = p.returncode
            tail = [l for l in p.stderr.splitlines() if l.strip() and not l.startswith(("INFO", "I0000", "VERBOSE"))]
            res["process"]["stderr_tail"] = tail[-15:]
        if extra:
            res["time_l"] = extra
        res["wall_s"] = round(time.time() - t0, 3)
        res["host_load"] = {"before": before, "after": load_probe()}
        return res


def android_app_size(pkg: str, apk: str) -> dict:
    """An APK's size, the native libraries' ABIs and bytes inside it, and the installed
    app's size on the device (the APK plus extracted libraries, not its data)."""
    import zipfile
    out: dict = {"package": pkg, "apk_bytes": os.path.getsize(apk) if os.path.exists(apk) else None}
    if out["apk_bytes"]:
        with zipfile.ZipFile(apk) as z:
            libs: dict = {}
            for i in z.infolist():
                if i.filename.startswith("lib/") and i.filename.endswith(".so"):
                    abi = i.filename.split("/")[1]
                    libs[abi] = libs.get(abi, 0) + i.file_size
            out["native_lib_bytes_by_abi"] = libs
    path = adb_sh(f"pm path {pkg}", check=False).strip().splitlines()
    if path:
        d = os.path.dirname(path[0].replace("package:", ""))
        kb = adb_sh(f"su 0 du -sk {d} | cut -f1", check=False).strip()
        out["installed_bytes"] = int(kb) * 1024 if kb.isdigit() else None
        ver = adb_sh(f"dumpsys package {pkg} | grep -m1 versionName", check=False).strip()
        out["version"] = ver.partition("=")[2] or None
    return out


def parse_time_l(stderr: str) -> dict:
    out = {}
    for key, pat in (
        ("max_rss_bytes", r"(\d+)\s+maximum resident set size"),
        ("peak_footprint_bytes", r"(\d+)\s+peak memory footprint"),
    ):
        m = re.search(pat, stderr)
        if m:
            out[key] = int(m.group(1))
    return out


# ------------------------------------------------------------------ summary


def summarize(entry: dict) -> dict:
    m = entry.get("median") or {}
    mem = entry.get("memory") or {}
    runs = [r for r in entry.get("runs", []) if r.get("ok")]
    return {
        "status": entry.get("status"),
        "load_s": (entry.get("load") or {}).get("total_s"),
        "ttft_s": m.get("ttft_s") if m.get("ttft_s") is not None else m.get("engine_ttft_s"),
        "prefill_tps": m.get("engine_prefill_tps"),
        "decode_tps": m.get("decode_tps_wall") if m.get("decode_tps_wall") is not None else m.get("engine_decode_tps"),
        "decode_tps_engine": m.get("engine_decode_tps"),
        "prefill_tokens": runs[0]["engine"]["prefill_tokens"] if runs else None,
        "decode_tokens": [r["engine"]["decode_tokens"] for r in runs],
        "peak_rss_bytes": (entry.get("time_l") or {}).get("max_rss_bytes") or mem.get("peak_rss_bytes"),
        "peak_footprint_bytes": (entry.get("time_l") or {}).get("peak_footprint_bytes") or split_peak(entry, "footprint"),
        "peak_anon_bytes": split_peak(entry, "anon"),
        "peak_file_bytes": split_peak(entry, "file"),
        "error": (entry.get("error") or "")[:300] or None,
    }


def split_peak(entry: dict, key: str):
    """The peak of one part of memory_split: the kernel's own counter where it has one
    (Apple), else the harness's sampler (every 20 ms)."""
    ms = entry.get("memory_split") or {}
    vals = [v for v in ((ms.get("kernel_peak") or {}).get(key), (ms.get("peak") or {}).get(key)) if isinstance(v, (int, float)) and v > 0]
    return max(vals) if vals else None


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--platform", choices=["android", "macos", "iossim"], required=True)
    ap.add_argument("--models", nargs="+", default=["E4B", "E2B"], choices=sorted(MODELS))
    ap.add_argument("--backends", nargs="+", default=["cpu", "gpu"])
    ap.add_argument("--lengths", nargs="+", type=int, default=list(LENGTHS))
    ap.add_argument("--runs", type=int, default=3)
    ap.add_argument("--warmup", type=int, default=1)
    ap.add_argument("--max-tokens", type=int, default=128)
    ap.add_argument("--no-prompts", action="store_true",
                    help="skip the timed prompt runs (the cold load still runs, as the gate)")
    ap.add_argument("--no-synthetic", action="store_true", help="skip LiteRT-LM's benchmark mode")
    ap.add_argument("--no-quality", action="store_true", help="skip the fixed question set")
    ap.add_argument("--no-tools", action="store_true", help="skip the Gemma 4 tool-calling cases")
    ap.add_argument("--no-media", action="store_true", help="skip the image and audio questions")
    ap.add_argument("--quality-max-tokens", type=int, default=256)
    ap.add_argument("--gallery-app", action="store_true", help="android: also run Gallery 1.0.25's Benchmark screen")
    ap.add_argument("--gallery-only", action="store_true", help="android: only Gallery's Benchmark screen, no harness runs")
    ap.add_argument("--speculative", default="default", choices=["default", "off", "on", "adaptive"],
                    help="LiteRT-LM speculative decoding (MTP); default leaves the library's choice")
    ap.add_argument("--threads", type=int, default=0, help="CPU threads; 0 leaves the library's default")
    ap.add_argument("--quiet-machine", action="store_true", help="declare that no other jobs are running")
    ap.add_argument("--keep-device-files", action="store_true")
    ap.add_argument("--timeout", type=float, default=3600)
    ap.add_argument("--out-dir", default=os.path.join(BENCH, "results", "google"))
    args = ap.parse_args()
    args.gallery_app = args.gallery_app or args.gallery_only
    # A stopped run still writes what it measured (the `finally` below).
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(143))

    stamp = dt.datetime.now().strftime("%Y%m%dT%H%M%S")
    plat_dir = {"android": "android-emulator", "macos": "macos", "iossim": "ios-simulator"}[args.platform]
    out_path = os.path.join(args.out_dir, plat_dir, f"{stamp}.json")
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    os.makedirs(os.path.join(IAG_DATA, "google", "work"), exist_ok=True)
    workdir = tempfile.mkdtemp(prefix=f"{args.platform}-", dir=os.path.join(IAG_DATA, "google", "work"))

    prompts_dir = os.path.join(BENCH, "prompts", "perf")
    prompts = [os.path.join(prompts_dir, f"p{n}.txt") for n in args.lengths]
    questions = os.path.join(BENCH, "prompts", "quality", "questions.jsonl")
    tools_g4 = os.path.join(BENCH, "prompts", "tools", "gemma4.jsonl")
    media = os.path.join(BENCH, "prompts", "media", "cases.jsonl")
    media_files = [os.path.join(BENCH, "prompts", "media", json.loads(l).get("image") or json.loads(l).get("audio"))
                   for l in open(media) if l.strip()]
    manifest = json.load(open(os.path.join(BENCH, "prompts", "manifest.json")))
    target = Target(args.platform, workdir)
    if args.speculative != "default":
        target.extra_args += ["--speculative", args.speculative]
    if args.threads > 0:
        target.extra_args += ["--threads", str(args.threads)]
    started = host_info()
    doc: dict = {
        "side": "google",
        "platform": plat_dir,
        "started_at": dt.datetime.now().astimezone().isoformat(timespec="seconds"),
        "runtime": {
            "litert_lm": "v0.21.0 (C API 1.2.0), Google's prebuilt release binaries",
            "library": {
                "android": "liblitert-lm.so android_arm64 from litert_lm_c_api-1.2.0.zip",
                "macos": "liblitert-lm.dylib macos_arm64 from litert_lm_c_api-1.2.0.zip",
                "iossim": "CLiteRTLM.xcframework ios-arm64-simulator (v0.21.0)",
            }[args.platform],
            "harness": "benchmarks/google/harness/litert_bench.c",
        },
        "models": {m: {"file": MODELS[m], "sha256": open(os.path.join(IAG_DATA, "litertlm", MODELS[m] + ".sha256-ok")).read().strip(),
                       "bytes": os.path.getsize(os.path.join(IAG_DATA, "litertlm", MODELS[m]))} for m in args.models},
        "method": {
            "sampler": "greedy", "max_tokens": args.max_tokens, "runs": args.runs, "warmup_runs": args.warmup,
            "aggregate": "median", "prompts": manifest["prompts"], "speculative_decoding": args.speculative,
            "threads": args.threads or "library default", "chat_template": "model's own (Conversation API), thinking off",
        },
        "host": started,
        "entries": [],
    }
    if args.platform == "android":
        doc["device"] = android_info()
        doc["device"]["workaround"] = (
            "litert_bench runs with LD_PRELOAD=libhwcap_mask.so: the emulator advertises SVE2 hwcaps "
            "the Apple Silicon host cannot execute (SIGILL in XNNPACK sve2 kernels otherwise)"
        )
    elif args.platform == "iossim":
        doc["device"] = ios_info()
        doc["device"]["note"] = "litert_bench runs as an iOS-simulator process via `xcrun simctl spawn` (no app bundle)"

    try:
        if not args.gallery_only:
            target.prepare(args.models, prompts + [questions, tools_g4, media] + media_files)
        for model in [] if args.gallery_only else args.models:
            for backend in args.backends:
                tag = f"{model}-{backend}"
                cache = target.fresh_cache(tag)
                page = target.drop_page_cache()
                log(f"{tag}: cold load ({page})")
                e = target.bench(model, backend, ["--prompt", rel_prompt(args.platform, prompts[0]), "--runs", "1",
                                                  "--max-tokens", str(args.max_tokens)], cache, f"{tag}-cold", args.timeout)
                doc["entries"].append({"model": model, "backend": backend, "kind": "cold_load", "page_cache": page,
                                       "prompt_tokens": args.lengths[0], "summary": summarize(e), "raw": e})
                log(f"  -> {summarize(e)}")
                if e.get("status") != "ok":
                    continue  # backend does not work here: recorded once, skip the rest
                for n, p in zip(args.lengths, prompts) if not args.no_prompts else []:
                    e = target.bench(model, backend, ["--prompt", rel_prompt(args.platform, p), "--runs", str(args.runs),
                                                      "--warmup", str(args.warmup), "--max-tokens", str(args.max_tokens)],
                                     cache, f"{tag}-p{n}", args.timeout)
                    doc["entries"].append({"model": model, "backend": backend, "kind": "prompt", "prompt_tokens": n,
                                           "summary": summarize(e), "raw": e})
                    log(f"{tag} p{n}: {summarize(e)}")
                doc["entries"].append({"model": model, "backend": backend, "kind": "cache_dir",
                                       "bytes": target.cache_bytes(cache),
                                       "note": "LiteRT-LM cache directory (compiled/weight caches) after the runs"})
                if not args.no_quality:
                    e = target.bench(model, backend, ["--prompts-jsonl", rel_prompt(args.platform, questions),
                                                      "--max-tokens", str(args.quality_max_tokens)],
                                     cache, f"{tag}-quality", args.timeout)
                    doc["entries"].append({"model": model, "backend": backend, "kind": "quality",
                                           "answers": e.get("answers"), "raw": {k: v for k, v in e.items() if k != "answers"}})
                    log(f"{tag} quality: {e.get('status')} {len(e.get('answers') or [])} answers")
                if not args.no_tools:
                    e = target.bench(model, backend, ["--tools-jsonl", rel_prompt(args.platform, tools_g4),
                                                      "--max-tokens", str(args.quality_max_tokens)],
                                     cache, f"{tag}-tools", args.timeout)
                    doc["entries"].append({"model": model, "backend": backend, "kind": "tools", "cases": "gemma4",
                                           "answers": e.get("answers"), "raw": {k: v for k, v in e.items() if k != "answers"}})
                    log(f"{tag} tools: {e.get('status')} {len(e.get('answers') or [])} answers")
                if not args.no_media:
                    # Vision encoder on the row's backend (Gallery's own default is GPU), audio on
                    # the CPU as in Gallery, so a CPU row runs on the CPU alone.
                    e = target.bench(model, backend, ["--media-jsonl", rel_prompt(args.platform, media),
                                                      "--max-tokens", str(args.quality_max_tokens)],
                                     cache, f"{tag}-media", args.timeout)
                    doc["entries"].append({"model": model, "backend": backend, "kind": "media",
                                           "answers": e.get("answers"), "raw": {k: v for k, v in e.items() if k != "answers"}})
                    ok = sum(1 for a in e.get("answers") or [] if a.get("ok"))
                    log(f"{tag} media: {e.get('status')} {ok}/{len(e.get('answers') or [])} answered")
                if not args.no_synthetic:
                    for n in args.lengths:
                        e = target.bench(model, backend, ["--synthetic-prefill", str(n), "--runs", str(args.runs),
                                                          "--warmup", str(args.warmup), "--max-tokens", str(args.max_tokens)],
                                         cache, f"{tag}-s{n}", args.timeout)
                        doc["entries"].append({"model": model, "backend": backend, "kind": "synthetic", "prompt_tokens": n,
                                               "summary": summarize(e), "raw": e})
                        log(f"{tag} synthetic {n}: {summarize(e)}")
        if args.gallery_app and args.platform == "android":
            doc["entries"].append({"model": "-", "backend": "-", "kind": "app_size", "app": "AI Edge Gallery 1.0.25",
                                   "sizes": android_app_size("com.google.ai.edge.gallery",
                                                             os.path.join(IAG_DATA, "google", "ai_edge_gallery_app.apk"))})
            for model in args.models:
                for backend in args.backends:
                    out = os.path.join(workdir, f"gallery-{model}-{backend}.json")
                    cmd = [sys.executable, os.path.join(HERE, "android", "gallery_bench.py"), "--model", model,
                           "--accelerator", backend, "--prefill", *map(str, args.lengths), "--decode",
                           str(args.max_tokens), "--runs", str(args.runs), "--out", out]
                    log(f"Gallery app {model} {backend} (stock)")
                    before = load_probe()
                    p = run(cmd, timeout=args.timeout * 2, check=False)
                    g = json.load(open(out)) if os.path.exists(out) else {"error": p.stderr[-2000:]}
                    g["host_load"] = {"before": before, "after": load_probe()}
                    doc["entries"].append({"model": model, "backend": backend, "kind": "gallery_app", "workaround": False, "raw": g})
                    stock_ok = all(r.get("status") == "ok" for r in g.get("results", [])) and g.get("results")
                    if not stock_ok and backend == "cpu":
                        log(f"Gallery app {model} {backend} (with the SVE hwcap workaround)")
                        out2 = out.replace(".json", "-workaround.json")
                        before = load_probe()
                        p = run(cmd[:-2] + ["--emulator-workaround", "--out", out2], timeout=args.timeout * 2, check=False)
                        g2 = json.load(open(out2)) if os.path.exists(out2) else {"error": p.stderr[-2000:]}
                        g2["host_load"] = {"before": before, "after": load_probe()}
                        doc["entries"].append({"model": model, "backend": backend, "kind": "gallery_app", "workaround": True, "raw": g2})
    finally:
        target.cleanup(remove_models=not args.keep_device_files)
        ended = host_info()
        doc["host_at_end"] = ended
        doc["ended_at"] = dt.datetime.now().astimezone().isoformat(timespec="seconds")
        doc["load_note"] = load_note(started, ended, args.quiet_machine)
        with open(out_path, "w") as f:
            json.dump(sanitize(doc), f, indent=2)
            f.write("\n")
        shutil.rmtree(workdir, ignore_errors=True)
        log(f"wrote {out_path}")


def rel_prompt(platform: str, host_path: str) -> str:
    if platform == "android":
        return f"{DEV_DIR}/prompts/{os.path.basename(host_path)}"
    return host_path


if __name__ == "__main__":
    main()
