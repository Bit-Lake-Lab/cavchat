"""Print Markdown tables from benchmark result files.

    python3 benchmarks/report.py                       # latest file of every side/platform
    python3 benchmarks/report.py results/google/macos/20261217T235000.json ...

Both sides write the same layout (see benchmarks/README.md, "Result files"), so the
same table compares them: one row per side, model, backend and prompt length.
"""

from __future__ import annotations

import glob
import json
import os
import statistics
import sys

HERE = os.path.dirname(os.path.abspath(__file__))


def latest_files() -> list[str]:
    out = []
    for side_dir in sorted(glob.glob(os.path.join(HERE, "results", "*"))):
        for plat_dir in sorted(glob.glob(os.path.join(side_dir, "*"))):
            files = sorted(glob.glob(os.path.join(plat_dir, "*.json")))
            if files:
                out.append(files[-1])
    return out


def fmt(v, nd=1):
    if v is None:
        return "–"
    if isinstance(v, (int, float)):
        return f"{v:.{nd}f}"
    return str(v)


def gib(v):
    return "–" if not v or v < 0 else f"{v / 2**30:.2f}"


def crash_reason(r: dict) -> str:
    for line in r.get("crash_log") or []:
        for key in ("Fatal signal", "Exception:"):
            if key in line:
                text = line[line.index(key):]
                if "sve2" in " ".join(r["crash_log"]):
                    text += " (XNNPACK sve2 kernel)"
                return ": " + text[:90].replace("|", "/")
    return ""


def main() -> None:
    files = sys.argv[1:] or latest_files()
    print("| side | platform | model | backend | kind | prompt tok | load s | TTFT s | prefill tok/s | decode tok/s | peak RSS GiB | status |")
    print("|---|---|---|---|---|---|---|---|---|---|---|---|")
    notes = []
    for f in files:
        d = json.load(open(f))
        side, plat = d.get("side", "?"), d.get("platform", "?")
        notes.append(f"- `{os.path.relpath(f, HERE)}`: {d.get('load_note', '')}" + (f" {d['note']}" if d.get("note") else ""))
        for e in d.get("entries", []):
            if e.get("kind") not in ("cold_load", "prompt", "synthetic"):
                continue
            s = e.get("summary", {})
            print(
                f"| {side} | {plat} | {e['model']} | {e['backend']} | {e['kind']} | {e.get('prompt_tokens', '')} "
                f"| {fmt(s.get('load_s'), 2)} | {fmt(s.get('ttft_s'), 2)} | {fmt(s.get('prefill_tps'))} "
                f"| {fmt(s.get('decode_tps'))} | {gib(s.get('peak_rss_bytes'))} | {s.get('status')}"
                + (f": {s['error'][:80]}" if s.get("error") else "")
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
    print("\n".join(notes))


if __name__ == "__main__":
    main()
