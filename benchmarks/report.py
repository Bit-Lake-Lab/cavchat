"""Print Markdown tables from benchmark result files, both sides side by side.

    python3 benchmarks/report.py                     # every result file, newest entries win
    python3 benchmarks/report.py results/google/macos/X.json results/ours/macos/Y.json ...

Files of one side and platform are read oldest first, and an entry (model, backend,
kind, prompt length, case set) replaces the same entry of an older file, so a later run
of a few entries (say, only the tool cases) updates the tables without hiding the rest.
The file list at the end says which file every entry came from.

Both sides write the same layout (see benchmarks/README.md, "Result files"). Sections:
speed (Google | ours on the same platform, model, device and prompt), download and
storage, quality answers, tool calls, then every row of every file.
"""

from __future__ import annotations

import glob
import json
import os
import re
import statistics
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
SIDES = ("google", "ours")


def all_files() -> list[str]:
    return sorted(glob.glob(os.path.join(HERE, "results", "*", "*", "*.json")))


def fmt(v, nd=1):
    if v is None or (isinstance(v, float) and v != v):
        return "–"
    if isinstance(v, (int, float)):
        return f"{v:.{nd}f}"
    return str(v)


def gib(v):
    return "–" if not v or v < 0 else f"{v / 2**30:.2f}"


def gb(v):
    return "–" if not v or v < 0 else f"{v / 1e9:.2f}"


def cell(text) -> str:
    return str(text).replace("|", "/").replace("\n", " ")


def crash_reason(r: dict) -> str:
    for line in r.get("crash_log") or []:
        for key in ("Fatal signal", "Exception:"):
            if key in line:
                text = line[line.index(key):]
                if "sve2" in " ".join(r["crash_log"]):
                    text += " (XNNPACK sve2 kernel)"
                return ": " + text[:90].replace("|", "/")
    return ""


# ------------------------------------------------------------------ loading


def entry_key(d: dict, e: dict) -> tuple:
    return (d.get("side"), d.get("platform"), e.get("model"), e.get("backend"), e.get("kind"),
            e.get("prompt_tokens"), e.get("cases"), e.get("workaround"))


def load(files: list[str]) -> list[dict]:
    docs = []
    for f in files:
        d = json.load(open(f))
        d["_file"] = os.path.relpath(f, HERE)
        docs.append(d)
    # Oldest first within a side and platform (file names are timestamps); a newer
    # file's entry replaces the older one with the same key.
    docs.sort(key=lambda d: (d.get("side") or "", d.get("platform") or "", os.path.basename(d["_file"])))
    newest = {}
    for i, d in enumerate(docs):
        for e in d.get("entries", []):
            newest[entry_key(d, e)] = i
    for i, d in enumerate(docs):
        kept = [e for e in d.get("entries", []) if newest[entry_key(d, e)] == i]
        d["_replaced"] = len(d.get("entries", [])) - len(kept)
        d["entries"] = kept
    return docs


def entries(docs, side=None, kinds=None):
    for d in docs:
        if side and d.get("side") != side:
            continue
        for e in d.get("entries", []):
            if kinds and e.get("kind") not in kinds:
                continue
            yield d, e


# ------------------------------------------------------------------ speed


def pair(sides, k, nd=1, f=None):
    vals = []
    for s in SIDES:
        if s not in sides:
            vals.append("–")
        elif sides[s].get("status") != "ok":
            vals.append("✗")
        else:
            v = sides[s].get(k)
            vals.append(f(v) if f else fmt(v, nd))
    return " \\| ".join(vals)


def speed_table(docs) -> None:
    rows: dict = {}
    for d, e in entries(docs, kinds=("cold_load", "prompt")):
        key = (d.get("platform"), e["model"], e["backend"], e["kind"], e.get("prompt_tokens"))
        rows.setdefault(key, {})[d.get("side")] = e.get("summary", {})
    if not rows:
        return
    print("## Speed: Google | ours\n")
    print("Same platform, model, device and prompt. `load` is engine creation from files already on the")
    print("device (cold: page cache dropped where allowed); TTFT and decode on the wall clock; prefill as")
    print("each engine reports it. Memory is in its own table below. – : not measured; ✗ failed (see below).\n")
    print("| platform | model | device | kind | prompt | load s | TTFT s | prefill tok/s | decode tok/s |")
    print("|---|---|---|---|---|---|---|---|---|")

    for key in sorted(rows, key=lambda k: (k[0] or "", k[1], k[2], k[3] != "cold_load", k[4] or 0)):
        plat, model, backend, kind, n = key
        sides = rows[key]
        print(f"| {plat} | {model} | {backend} | {kind.replace('_', ' ')} | {n or ''} "
              f"| {pair(sides, 'load_s', 2)} | {pair(sides, 'ttft_s', 2)} | {pair(sides, 'prefill_tps')} "
              f"| {pair(sides, 'decode_tps')} |")
    fails = [(d, e) for d, e in entries(docs, kinds=("cold_load",)) if e.get("summary", {}).get("status") != "ok"]
    if fails:
        print("\nFailures (✗):\n")
        for d, e in fails:
            err = (e.get("summary", {}).get("error") or "").splitlines()[0][:160] if e.get("summary", {}).get("error") else ""
            print(f"- {d['side']}, {d['platform']}, {e['model']} {e['backend']}: {cell(err)}")
    print()


# ------------------------------------------------------------------ memory


def memory_table(docs) -> None:
    rows: dict = {}
    for d, e in entries(docs, kinds=("prompt",)):
        key = (d.get("platform"), e["model"], e["backend"])
        cur = rows.setdefault(key, {})
        s = e.get("summary", {})
        if s.get("status") != "ok":
            cur.setdefault(d["side"], s)
            continue
        have = cur.get(d["side"])
        # The largest prompt's process: the most memory either side used.
        if not have or have.get("status") != "ok" or (e.get("prompt_tokens") or 0) >= have.get("_n", 0):
            cur[d["side"]] = dict(s, _n=e.get("prompt_tokens") or 0)
    if not rows:
        return
    print("## Memory: Google | ours\n")
    print("Peaks of the process that ran the 1024-token prompt (warm load, 4 runs). Both runtimes map")
    print("the model's weights from files, so the resident size mixes pages the process owns (anon:")
    print("heap, copies, caches) and pages of the mapped files (file: clean, the OS can drop and re-read")
    print("them). Footprint (Apple only) is what iOS counts against an app's memory limit: anon,")
    print("compressed and GPU memory, not clean file pages. Sources: `/proc/self/status` sampled every")
    print("20 ms (Android), `task_vm_info` peaks (Apple). GiB = 2^30 bytes.\n")
    print("| platform | model | device | peak resident GiB | peak anon GiB | peak file GiB | peak footprint GiB |")
    print("|---|---|---|---|---|---|---|")
    for key in sorted(rows):
        sides = rows[key]
        print(f"| {key[0]} | {key[1]} | {key[2]} | {pair(sides, 'peak_rss_bytes', f=gib)} "
              f"| {pair(sides, 'peak_anon_bytes', f=gib)} | {pair(sides, 'peak_file_bytes', f=gib)} "
              f"| {pair(sides, 'peak_footprint_bytes', f=gib)} |")
    print()


# ------------------------------------------------------------------ apps


def app_rows(docs) -> dict:
    """(platform, model, device, prefill) -> {side: {load_first_s, load_s, ttft_s, prefill_tps, decode_tps, status}}"""
    rows: dict = {}

    def med(st, k):
        series = st.get(k) or {}
        if isinstance(series, dict) and series.get("median") is not None:
            return series["median"]
        vals = sorted(series.get("value") or []) if isinstance(series, dict) else []
        return statistics.median(vals) if vals else None

    for d, e in entries(docs, kinds=("gallery_app",)):
        g = e.get("raw", {})
        for r in g.get("results", []):
            st = r.get("stats") or {}
            ok = r.get("status") == "ok"
            row = {"status": "ok" if ok else r.get("status"), "error": crash_reason(r).lstrip(": "),
                   "load_first_s": (st.get("first_init_time_ms") or 0) / 1000 if st.get("first_init_time_ms") else None,
                   "load_s": (med(st, "non_first_init_time_ms") or 0) / 1000 if med(st, "non_first_init_time_ms") else None,
                   "ttft_s": med(st, "time_to_first_token_s"), "prefill_tps": med(st, "prefill_speed_tps"),
                   "decode_tps": med(st, "decode_speed_tps"), "workaround": e.get("workaround"),
                   "mem": r.get("memory_peak") or {}}
            key = (d["platform"], e["model"], e["backend"], r.get("requested_prefill_tokens"))
            have = rows.setdefault(key, {}).get("google")
            if not have or have.get("status") != "ok":
                rows[key]["google"] = row
    for d, e in entries(docs, kinds=("iag_app",)):
        raw = e.get("raw", {})
        res = raw.get("result") or {}
        prep = res.get("prepare") or {}
        results = res.get("results") or []
        if not results:
            for n in (raw.get("settings") or {}).get("prefill") or [None]:
                rows.setdefault((d["platform"], e["model"], e["backend"], n), {})["ours"] = {
                    "status": "error", "error": raw.get("error") or res.get("error")}
            continue
        for r in results:
            sm = r.get("summary") or {}
            m = lambda k: (sm.get(k) or {}).get("median")  # noqa: E731
            rows.setdefault((d["platform"], e["model"], e["backend"], r.get("prefill_tokens")), {})["ours"] = {
                "status": "ok" if res.get("status") == "done" else res.get("status"), "error": res.get("error"),
                "load_first_s": prep.get("load_ms") / 1000 if prep.get("load_ms") else None,
                "load_s": m("load_ms") / 1000 if m("load_ms") else None,
                "ttft_s": m("ttft_ms") / 1000 if m("ttft_ms") is not None else None,
                "prefill_tps": m("prefill_tps"), "decode_tps": m("decode_tps"),
                "device": prep.get("device"), "peak_rss_bytes": (res.get("platform") or {}).get("peak_rss_bytes"),
                "mem": dict(raw.get("sampled_peak") or {}, app_peak_rss=(res.get("platform") or {}).get("peak_rss_bytes"))}
    return rows


def app_table(docs) -> None:
    rows = app_rows(docs)
    if not rows:
        return
    print("## The apps' own Benchmark screens: AI Edge Gallery 1.0.25 | CavChat\n")
    print("Each app's Benchmark screen, driven by a script: Gallery's through its UI")
    print("(`google/android/gallery_bench.py`), ours through launch keys (the former `ours/app/iag_bench.py`). Both")
    print("load the model again before every run, with no warm-up, and take the median of the runs. Gallery")
    print("feeds N synthetic tokens with no chat template. CavChat sends the real prompt of N tokens")
    print("through the template, which comes to N + 9 tokens. Gallery has no Benchmark screen on the iOS")
    print("simulator or macOS, so those rows have ours only. `first load` is the first engine creation;")
    print("`load` is the median of the reloads before each run.\n")
    print("| platform | model | device | prefill | first load s | load s | TTFT s | prefill tok/s | decode tok/s |")
    print("|---|---|---|---|---|---|---|---|---|")
    for key in sorted(rows, key=lambda k: (k[0], k[1], k[2], k[3] or 0)):
        sides = rows[key]
        print(f"| {key[0]} | {key[1]} | {key[2]} | {key[3] or ''} | {pair(sides, 'load_first_s', 2)} "
              f"| {pair(sides, 'load_s', 2)} | {pair(sides, 'ttft_s', 2)} | {pair(sides, 'prefill_tps')} "
              f"| {pair(sides, 'decode_tps')} |")
    mem: dict = {}
    for (plat, model, dev, _n), sides in rows.items():
        for side, v in sides.items():
            m = v.get("mem") or {}
            if v.get("status") != "ok" or not m:
                continue
            cur = mem.setdefault((plat, model, dev), {}).setdefault(side, {"status": "ok"})
            for k in ("resident", "hwm", "anon", "file", "footprint", "app_peak_rss"):
                if isinstance(m.get(k), (int, float)):
                    cur[k] = max(cur.get(k) or 0, m[k])
    if mem:
        print("\nThe apps' memory during their Benchmark runs. Android: the app's `/proc/<pid>/status` every")
        print("100 ms on the device, for both apps (VmHWM is the kernel's peak, which includes loading).")
        print("iOS simulator and macOS (ours only): `ps` RSS and `footprint` every second; the desktop app")
        print("is a JVM.\n")
        print("| platform | model | device | peak resident GiB | VmHWM GiB | peak anon GiB | peak file GiB | peak footprint GiB |")
        print("|---|---|---|---|---|---|---|---|")
        for k in sorted(mem):
            sd = mem[k]
            print(f"| {k[0]} | {k[1]} | {k[2]} | {pair(sd, 'resident', f=gib)} | {pair(sd, 'hwm', f=gib)} "
                  f"| {pair(sd, 'anon', f=gib)} | {pair(sd, 'file', f=gib)} | {pair(sd, 'footprint', f=gib)} |")
    fails = sorted({(k[0], k[1], k[2], s, (v.get('error') or v.get('status') or '')[:160])
                    for k, sides in rows.items() for s, v in sides.items() if v.get("status") != "ok"})
    if fails:
        print("\nFailures (✗):\n")
        for plat, model, dev, side, err in fails:
            print(f"- {'Gallery' if side == 'google' else 'CavChat'}, {plat}, {model} {dev}: {cell(err)}")
    print()


def size_table(docs) -> None:
    sizes = [(d, e) for d, e in entries(docs, kinds=("app_size",))]
    if not sizes:
        return
    print("## App size\n")
    print("MB = 10^6 bytes. Installed: the app on the device without its data (on Android the APK plus")
    print("its extracted native libraries). Models are not in either app: both download them.\n")
    print("| app | platform | package | file MB | installed MB | native libraries in the package (MB by ABI) | note |")
    print("|---|---|---|---|---|---|---|")
    mb = lambda v: "–" if not v else f"{v / 1e6:.1f}"  # noqa: E731
    for d, e in sizes:
        z = e.get("sizes") or {}
        libs = ", ".join(f"{k} {v / 1e6:.1f}" for k, v in sorted((z.get("native_lib_bytes_by_abi") or {}).items()))
        what = "APK" if z.get("apk_bytes") else "bundle"
        print(f"| {e.get('app')} | {d['platform']} | {z.get('package', '')} | {what} {mb(z.get('apk_bytes') or z.get('app_bundle_bytes'))} "
              f"| {mb(z.get('installed_bytes'))} | {libs or '–'} | {cell(z.get('note') or '')} |")
        if z.get("apk_release_unsigned_bytes"):
            print(f"| {e.get('app')} (release, unsigned) | {d['platform']} | {z.get('package', '')} "
                  f"| APK {mb(z['apk_release_unsigned_bytes'])} | – | | not minified, not signed |")
    print()


# Processes that mean another job (a build, a test run, a JVM) shared the host.
BUSY_JOBS = ("rustc", "clippy-driver", "cargo", "cc1plus", "cc1", "clang", "ld", "idf.py", "idf_tools.py",
             "ldgen.py", "arduino-cli", "cmake", "ninja", "java", "gradle", "api.test", "swift-frontend",
             "xcodebuild")


def load_table(docs) -> None:
    """Per side, platform and block (model, device): the host's load while it ran."""
    rows: dict = {}
    for d, e in entries(docs):
        raw = e.get("raw") or {}
        hl = raw.get("host_load")
        if not hl:
            continue
        key = (d["side"], d["platform"], e.get("model"), e.get("backend"))
        r = rows.setdefault(key, {"load": 0.0, "others": 0.0, "n": 0, "jobs": set()})
        for when in ("before", "after"):
            p = hl.get(when) or {}
            r["load"] = max(r["load"], (p.get("loadavg") or [0])[0])
            r["others"] = max(r["others"], p.get("others_pcpu") or 0)
            for t in p.get("top_others") or []:
                pcpu, _, name = str(t).partition(" ")
                words = set(re.split(r"[\s()]+", name))
                job = next((j for j in BUSY_JOBS if j in words), None)
                if job and float(pcpu or 0) >= 50:
                    r["jobs"].add(job)
        r["n"] += 1
    if not rows:
        return
    print("## Host load per block\n")
    print("Highest 1-minute load average and highest CPU of other programs (%, summed; not the")
    print("harnesses, the emulator, the simulator or the apps under test), taken before and after every")
    print("entry of the block. The load average includes the benchmark's own threads. Other jobs:")
    print("builds, tests or JVMs outside the benchmark seen at 50 % CPU or more at one of those moments.")
    print("A busy GPU does not show here.\n")
    print("| side | platform | model | device | entries | max load (1 min) | max others' CPU % | other jobs |")
    print("|---|---|---|---|---|---|---|---|")
    for k in sorted(rows, key=lambda k: tuple(str(x) for x in k)):
        r = rows[k]
        print(f"| {k[0]} | {k[1]} | {k[2]} | {k[3]} | {r['n']} | {r['load']:.1f} | {r['others']:.0f} "
              f"| {', '.join(sorted(r['jobs'])) or '–'} |")
    print()


# ------------------------------------------------------------------ storage


def storage_table(docs) -> None:
    pulls = list(entries(docs, side="ours", kinds=("pull",)))
    if not pulls:
        return
    print("## Download and storage\n")
    print("Ours: an empty data directory, the model pulled from CAVS DB, verified, materialized and")
    print("loaded. Google: the `.litertlm` download (Gallery downloads it whole) and LiteRT-LM's cache")
    print("directory after the runs. GB = 10^9 bytes.\n")
    print("| platform | model | ours: fetched GB | pull s (fetch, verify, materialize) | load s | data dir GB "
          "| Google: file GB | Google: cache dir GB |")
    print("|---|---|---|---|---|---|---|---|")
    gfile = {}
    gcache = {}
    for d in docs:
        if d.get("side") == "google":
            for m, info in (d.get("models") or {}).items():
                gfile[m] = info.get("bytes")
            for e in d.get("entries", []):
                if e.get("kind") == "cache_dir":
                    gcache[(d["platform"], e["model"])] = max(gcache.get((d["platform"], e["model"]), 0), e.get("bytes") or 0)
    for d, e in pulls:
        s = e.get("summary", {})
        ph = s.get("phase_s") or {}
        parts = ", ".join(fmt(ph.get(k), 1) for k in ("fetch", "verify", "materialize"))
        print(f"| {d['platform']} | {e['model']} | {gb(s.get('bytes_fetched'))} | {fmt(s.get('pull_s'), 1)} ({parts}) "
              f"| {fmt(s.get('load_s'), 2)} | {gb(s.get('data_dir_bytes'))} | {gb(gfile.get(e['model']))} "
              f"| {gb(gcache.get((d['platform'], e['model'])))} |"
              + ("" if s.get("status") == "ok" else f" ✗ {cell((s.get('error') or '')[:100])}"))
    print()


# ------------------------------------------------------------------ quality


def norm(s: str) -> str:
    return re.sub(r"\s+", " ", (s or "").replace("*", "").replace("$", "")).strip().casefold()


def answer_ok(expect: str, output: str) -> bool:
    """The expected answer appears in the output; a JSON object is compared as JSON."""
    try:
        want = json.loads(expect)
    except json.JSONDecodeError:
        want = None
    if isinstance(want, dict):
        m = re.search(r"\{.*\}", output or "", re.S)
        try:
            return bool(m) and json.loads(m.group(0)) == want
        except json.JSONDecodeError:
            return False
    return norm(expect) in norm(output)


def quality_table(docs) -> None:
    qpath = os.path.join(HERE, "prompts", "quality", "questions.jsonl")
    expect = {}
    for line in open(qpath):
        q = json.loads(line)
        expect[q["id"]] = q.get("expect")
    rows: dict = {}
    for d, e in entries(docs, kinds=("quality",)):
        for a in e.get("answers") or []:
            rows.setdefault((d["platform"], e["model"], e["backend"], a["id"]), {})[d["side"]] = a
    if not rows:
        return
    print("## Quality answers (greedy, up to 256 tokens)\n")
    print("✓/✗: the expected answer appears in the output (questions with a single right answer); the")
    print("other answers are for reading. Outputs cut at 120 characters; the files keep them whole.\n")
    score: dict = {}
    print("| platform | model | device | question | expected | Google | ours |")
    print("|---|---|---|---|---|---|---|")
    for key in sorted(rows):
        plat, model, backend, qid = key
        ex = expect.get(qid)
        cells = []
        for s in SIDES:
            a = rows[key].get(s)
            if not a:
                cells.append("–")
                continue
            out = a.get("output") or ""
            mark = ""
            if ex:
                ok = answer_ok(ex, out)
                mark = "✓ " if ok else "✗ "
                sc = score.setdefault((plat, model, backend, s), [0, 0])
                sc[0] += ok
                sc[1] += 1
            cells.append(mark + cell(out[:120]))
        print(f"| {plat} | {model} | {backend} | {qid} | {cell(ex or '')} | {cells[0]} | {cells[1]} |")
    print()
    if score:
        print("| platform | model | device | Google ✓ | ours ✓ |")
        print("|---|---|---|---|---|")
        for k in sorted({k[:3] for k in score}):
            g = score.get((*k, "google"))
            o = score.get((*k, "ours"))
            print(f"| {k[0]} | {k[1]} | {k[2]} | {f'{g[0]}/{g[1]}' if g else '–'} | {f'{o[0]}/{o[1]}' if o else '–'} |")
        print()


# ------------------------------------------------------------------ tools


def tool_call(answer: dict) -> tuple:
    """(name or None, arguments, text) from either side's answer."""
    msg = answer.get("message") or answer.get("response") or {}
    calls = msg.get("tool_calls") or []
    text = msg.get("content")
    if isinstance(text, list):
        text = " ".join(p.get("text", "") for p in text if isinstance(p, dict))
    if not calls:
        return None, {}, text or answer.get("output") or ""
    fn = calls[0].get("function") or {}
    args = fn.get("arguments") or {}
    if isinstance(args, str):
        try:
            args = json.loads(args)
        except json.JSONDecodeError:
            args = {"_raw": args}
    return fn.get("name"), args, text or ""


def same(a, b) -> bool:
    if isinstance(a, (int, float)) and not isinstance(a, bool):
        try:
            return float(a) == float(b)
        except (TypeError, ValueError):
            return False
    return norm(str(a)) == norm(str(b))


def tools_table(docs) -> None:
    cases = {}
    for name in ("gemma4", "mobile_actions"):
        p = os.path.join(HERE, "prompts", "tools", f"{name}.jsonl")
        if os.path.exists(p):
            for line in open(p):
                c = json.loads(line)
                cases[c["id"]] = c
    rows: dict = {}
    for d, e in entries(docs, kinds=("tools",)):
        for a in e.get("answers") or []:
            rows.setdefault((d["platform"], e["model"], e["backend"], a["id"]), {})[d["side"]] = a
    if not rows:
        return
    print("## Tool calls (greedy)\n")
    print("Gemma 4 cases on both sides; Mobile Actions (model `MA`: FunctionGemma 270M Mobile Actions)")
    print("on ours only, since Google's Mobile Actions `.litertlm` is gated. ✓ name and every expected")
    print("argument right; ~ the right function, some argument different; ✗ wrong or no call.\n")
    print("| platform | model | device | case | expected | Google | ours |")
    print("|---|---|---|---|---|---|---|")
    score: dict = {}
    for key in sorted(rows):
        plat, model, backend, cid = key
        ex = (cases.get(cid) or {}).get("expect") or {}
        cells = []
        for s in SIDES:
            a = rows[key].get(s)
            if not a:
                cells.append("–")
                continue
            if not a.get("ok"):
                cells.append("✗ " + cell((a.get("output") or "")[:80]))
                continue
            name, args, text = tool_call(a)
            if ex.get("name") is None:
                ok = name is None and (not ex.get("content") or norm(ex["content"]) in norm(text))
                mark = "✓" if ok else "✗"
            elif name != ex.get("name"):
                mark = "✗"
            else:
                mark = "✓" if all(k in args and same(v, args[k]) for k, v in (ex.get("arguments") or {}).items()) else "~"
            sc = score.setdefault((plat, model, backend, s), [0, 0, 0])
            sc[0] += mark == "✓"
            sc[1] += mark in "✓~"
            sc[2] += 1
            shown = f"{name}({json.dumps(args, ensure_ascii=False)})" if name else f"text: {text[:60]}"
            cells.append(f"{mark} {cell(shown[:110])}")
        exs = f"{ex.get('name')}({json.dumps(ex.get('arguments') or {}, ensure_ascii=False)})" if ex.get("name") else f"no call: {ex.get('content', '')}"
        print(f"| {plat} | {model} | {backend} | {cid} | {cell(exs[:90])} | {cells[0]} | {cells[1]} |")
    print()
    print("| platform | model | device | Google ✓ / right function | ours ✓ / right function |")
    print("|---|---|---|---|---|")
    for k in sorted({k[:3] for k in score}):
        g = score.get((*k, "google"))
        o = score.get((*k, "ours"))
        print(f"| {k[0]} | {k[1]} | {k[2]} | {f'{g[0]} / {g[1]} of {g[2]}' if g else '–'} "
              f"| {f'{o[0]} / {o[1]} of {o[2]}' if o else '–'} |")
    print()


# ------------------------------------------------------------------ media


def media_table(docs) -> None:
    cases = {}
    p = os.path.join(HERE, "prompts", "media", "cases.jsonl")
    for line in open(p):
        if line.strip():
            c = json.loads(line)
            cases[c["id"]] = c
    rows: dict = {}
    first: dict = {}
    for d, e in entries(docs, kinds=("media",)):
        for a in e.get("answers") or []:
            if a["id"].startswith("first:"):
                kind = "image" if a["id"][6:7] == "i" else "audio"
                first.setdefault((d["platform"], e["model"], e["backend"], kind), {})[d["side"]] = a
                continue
            rows.setdefault((d["platform"], e["model"], e["backend"], a["id"]), {})[d["side"]] = a
    if not rows:
        return
    if first:
        print("## First image and first sound turn\n")
        print("The first turn with an image (and the first with a sound) in a process, before the cases")
        print("below: it includes preparing the vision (audio) tower or encoder, which both runtimes do on")
        print("first use. Whole turn, wall clock, seconds; ours also gives the tower's own time.\n")
        print("| platform | model | device | first | Google s | ours s | ours tower ms |")
        print("|---|---|---|---|---|---|---|")
        for k in sorted(first):
            gs, os_ = first[k].get("google"), first[k].get("ours")
            cellv = lambda a: ("✗" if not a.get("ok") else fmt(a.get("total_s"), 2)) if a else "–"  # noqa: E731
            tower = os_.get("image_ms") if os_ and k[3] == "image" else (os_.get("audio_ms") if os_ else None)
            print(f"| {k[0]} | {k[1]} | {k[2]} | {k[3]} | {cellv(gs)} | {cellv(os_)} | {fmt(tower, 0)} |")
        print()
    print("## Image and audio questions (greedy)\n")
    print("Images: 384x384 PNGs drawn by `prompts/media/make_media.py`; audio: 16 kHz WAVs spoken by")
    print("macOS `say`. ✓ the answer matches the case's pattern; s: the whole turn (encode, prefill, decode)")
    print("on the wall clock, with the towers already prepared. ✗ with a message: the turn failed.\n")
    print("| platform | model | device | case | Google | ours |")
    print("|---|---|---|---|---|---|")
    score: dict = {}
    for key in sorted(rows):
        plat, model, backend, cid = key
        pat = (cases.get(cid) or {}).get("expect_re")
        cells = []
        for s in SIDES:
            a = rows[key].get(s)
            if not a:
                cells.append("–")
                continue
            out = a.get("output") or ""
            if not a.get("ok"):
                cells.append("✗ " + cell(out[:100]))
                ok = False
            else:
                ok = bool(pat and re.search(pat, out, re.I | re.S))
                cells.append(f"{'✓' if ok else '✗'} {fmt(a.get('total_s'), 2)} s: {cell(out[:90])}")
            sc = score.setdefault((plat, model, backend, s), [0, 0])
            sc[0] += ok
            sc[1] += 1
        print(f"| {plat} | {model} | {backend} | {cid} | {cells[0]} | {cells[1]} |")
    print()
    print("Median whole-turn time of the warm turns, seconds, image cases and sound cases apart.\n")
    print("| platform | model | device | Google ✓ | ours ✓ | image s | sound s |")
    print("|---|---|---|---|---|---|---|")

    def med_turn(k, side, kind):
        vals = [a.get("total_s") for (pl, m, b, cid), sides in rows.items() if (pl, m, b) == k
                for sd, a in sides.items() if sd == side and a.get("ok") and cid[0] == kind and a.get("total_s")]
        return statistics.median(vals) if vals else None

    for k in sorted({k[:3] for k in score}):
        g = score.get((*k, "google"))
        o = score.get((*k, "ours"))
        sides = {sd: {"status": "ok", "i": med_turn(k, sd, "i"), "a": med_turn(k, sd, "a")}
                 for sd in SIDES if score.get((*k, sd))}
        print(f"| {k[0]} | {k[1]} | {k[2]} | {f'{g[0]}/{g[1]}' if g else '–'} | {f'{o[0]}/{o[1]}' if o else '–'} "
              f"| {pair(sides, 'i', 2)} | {pair(sides, 'a', 2)} |")
    print()


# ------------------------------------------------------------------ every row


def all_rows(docs) -> None:
    print("## Every row\n")
    print("| side | platform | model | backend | kind | prompt tok | load s | TTFT s | prefill tok/s | decode tok/s | peak RSS GiB | status |")
    print("|---|---|---|---|---|---|---|---|---|---|---|---|")
    for d in docs:
        side, plat = d.get("side", "?"), d.get("platform", "?")
        for e in d.get("entries", []):
            if e.get("kind") not in ("cold_load", "prompt", "synthetic"):
                continue
            s = e.get("summary", {})
            print(
                f"| {side} | {plat} | {e['model']} | {e['backend']} | {e['kind']} | {e.get('prompt_tokens', '')} "
                f"| {fmt(s.get('load_s'), 2)} | {fmt(s.get('ttft_s'), 2)} | {fmt(s.get('prefill_tps'))} "
                f"| {fmt(s.get('decode_tps'))} | {gib(s.get('peak_rss_bytes'))} | {s.get('status')}"
                + (f": {cell(s['error'][:80])}" if s.get("error") else "")
                + " |"
            )
        for e in d.get("entries", []):
            if e.get("kind") != "gallery_app":
                continue
            g = e.get("raw", {})
            if not g.get("results"):
                err = (g.get("error") or "no result").strip().splitlines()[-1][:90].replace("|", "/")
                print(f"| {side} | {plat} | {e['model']} | {e['backend']} | gallery app"
                      f"{' (workaround)' if e.get('workaround') else ''} | | – | – | – | – | – | error: {err} |")
            for r in g.get("results", []):
                st = r.get("stats", {})

                def med(k):
                    series = st.get(k) or {}
                    if series.get("median") is not None:
                        return series["median"]
                    vals = sorted(series.get("value") or [])
                    return statistics.median(vals) if vals else None

                print(
                    f"| {side} | {plat} | {e['model']} | {e['backend']} | gallery app"
                    f"{' (workaround)' if e.get('workaround') else ''} | {r.get('requested_prefill_tokens', '')} "
                    f"| {fmt((st.get('first_init_time_ms') or 0) / 1000 if st else None, 2)} "
                    f"| {fmt(med('time_to_first_token_s'), 2)} | {fmt(med('prefill_speed_tps'))} "
                    f"| {fmt(med('decode_speed_tps'))} | – | {r.get('status')}{crash_reason(r)} |"
                )
    print()


def main() -> None:
    files = sys.argv[1:] or all_files()
    docs = load(files)
    print("# Benchmarks: Google's stack and ours\n")
    busy = [d["_file"] for d in docs if d["entries"] and str(d.get("load_note", "")).startswith("PRELIMINARY")]
    if busy:
        print(f"**PRELIMINARY**: {len(busy)} of these files were taken while other jobs ran on the host (see")
        print("the file list at the end). Their numbers show what works and roughly where; they are not a")
        print("comparison. Each pair of cells is Google | ours.\n")
    else:
        print("Each pair of cells is Google | ours.\n")
    speed_table(docs)
    memory_table(docs)
    app_table(docs)
    storage_table(docs)
    size_table(docs)
    quality_table(docs)
    tools_table(docs)
    media_table(docs)
    load_table(docs)
    all_rows(docs)
    print("Files:\n")
    for d in docs:
        if not d["entries"]:
            print(f"- `{d['_file']}`: every entry replaced by a newer file")
            continue
        kinds = sorted({e.get("kind") for e in d["entries"]})
        print(f"- `{d['_file']}` ({d.get('side')}, {d.get('platform')}; {', '.join(kinds)}"
              + (f"; {d['_replaced']} older entries replaced" if d["_replaced"] else "")
              + f"): {d.get('load_note', '')}" + (f" {d['note']}" if d.get("note") else ""))


if __name__ == "__main__":
    main()
