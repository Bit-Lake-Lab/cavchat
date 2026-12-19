"""Memory of an Android app process while it runs, sampled on the device.

A shell loop on the device reads /proc/<pid>/status every 100 ms (as root; the emulator's
`su`), so the peak between two adb round trips is not missed. Used by both app drivers
(google/android/gallery_bench.py, and the former ours/app/iag_bench.py), so the two apps were measured
the same way.
"""

from __future__ import annotations

import shlex
import subprocess
import threading

FIELDS = ("VmRSS", "VmHWM", "RssAnon", "RssFile", "RssShmem")


def start(adb: list[str], pid: str) -> subprocess.Popen:
    """`adb` is the command prefix, e.g. [ADB, "-s", SERIAL]."""
    loop = (f"while [ -d /proc/{pid} ]; do grep -E '^({'|'.join(FIELDS)}):' /proc/{pid}/status; "
            "echo --; sleep 0.1; done")
    p = subprocess.Popen([*adb, "shell", f"su 0 sh -c {shlex.quote(loop)}"],
                         stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
    # Drain the pipe as it fills: left unread, it blocks the loop after 64 KiB (~600 samples,
    # about a minute) and every later sample is lost.
    p.lines = []  # type: ignore[attr-defined]
    p.reader = threading.Thread(target=lambda: p.lines.extend(p.stdout), daemon=True)  # type: ignore[attr-defined]
    p.reader.start()  # type: ignore[attr-defined]
    return p


def peaks(p: subprocess.Popen) -> dict:
    """Stops the loop; the peaks in bytes: resident (VmRSS), hwm (VmHWM, the kernel's),
    anon (RssAnon + RssShmem), file (RssFile), and the number of samples."""
    if p.poll() is None:
        p.terminate()
    try:
        p.wait(timeout=30)
    except subprocess.TimeoutExpired:
        p.kill()
        p.wait()
    p.reader.join(timeout=30)  # type: ignore[attr-defined]
    out = "".join(p.lines)  # type: ignore[attr-defined]
    peak: dict = {}
    cur: dict = {}
    n = 0
    for line in out.splitlines() + ["--"]:
        if line.strip() == "--":
            if cur:
                n += 1
                cur["Anon"] = cur.get("RssAnon", 0) + cur.get("RssShmem", 0)
                for k, v in cur.items():
                    peak[k] = max(peak.get(k, 0), v)
            cur = {}
            continue
        name, _, rest = line.partition(":")
        if rest.split():
            cur[name.strip()] = int(rest.split()[0]) * 1024
    return {"resident": peak.get("VmRSS"), "hwm": peak.get("VmHWM"), "anon": peak.get("Anon"),
            "file": peak.get("RssFile"), "samples": n,
            "note": "the app's /proc/<pid>/status every 100 ms on the device; anon includes RssShmem"}
