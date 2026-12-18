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
    print("each engine reports it; peak RSS of the whole process (it counts the mapped model file), and on")
    print("macOS the peak footprint (what iOS counts against an app). – : not measured or failed (see below).\n")
    print("| platform | model | device | kind | prompt | load s | TTFT s | prefill tok/s | decode tok/s | peak RSS GiB | peak footprint GiB |")
    print("|---|---|---|---|---|---|---|---|---|---|---|")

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

    for key in sorted(rows, key=lambda k: (k[0] or "", k[1], k[2], k[3] != "cold_load", k[4] or 0)):
        plat, model, backend, kind, n = key
        sides = rows[key]
        print(f"| {plat} | {model} | {backend} | {kind.replace('_', ' ')} | {n or ''} "
              f"| {pair(sides, 'load_s', 2)} | {pair(sides, 'ttft_s', 2)} | {pair(sides, 'prefill_tps')} "
              f"| {pair(sides, 'decode_tps')} | {pair(sides, 'peak_rss_bytes', f=gib)} "
              f"| {pair(sides, 'peak_footprint_bytes', f=gib)} |")
    fails = [(d, e) for d, e in entries(docs, kinds=("cold_load",)) if e.get("summary", {}).get("status") != "ok"]
    if fails:
        print("\nFailures (✗):\n")
        for d, e in fails:
            err = (e.get("summary", {}).get("error") or "").splitlines()[0][:160] if e.get("summary", {}).get("error") else ""
            print(f"- {d['side']}, {d['platform']}, {e['model']} {e['backend']}: {cell(err)}")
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
    for d, e in entries(docs, kinds=("media",)):
        for a in e.get("answers") or []:
            rows.setdefault((d["platform"], e["model"], e["backend"], a["id"]), {})[d["side"]] = a
    if not rows:
        return
    print("## Image and audio questions (greedy)\n")
    print("Images: 384x384 PNGs drawn by `prompts/media/make_media.py`; audio: 16 kHz WAVs spoken by")
    print("macOS `say`. ✓ the answer matches the case's pattern; s: the whole turn (encode, prefill, decode)")
    print("on the wall clock. ✗ with a message: the turn failed.\n")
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
    print("| platform | model | device | Google ✓ | ours ✓ |")
    print("|---|---|---|---|---|")
    for k in sorted({k[:3] for k in score}):
        g = score.get((*k, "google"))
        o = score.get((*k, "ours"))
        print(f"| {k[0]} | {k[1]} | {k[2]} | {f'{g[0]}/{g[1]}' if g else '–'} | {f'{o[0]}/{o[1]}' if o else '–'} |")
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
    storage_table(docs)
    quality_table(docs)
    tools_table(docs)
    media_table(docs)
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
