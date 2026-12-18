"""Memory of an Android app process while it runs, sampled on the device.

A shell loop on the device reads /proc/<pid>/status every 100 ms (as root; the emulator's
`su`), so the peak between two adb round trips is not missed. Used by both app drivers
(google/android/gallery_bench.py and ours/app/iag_bench.py), so the two apps are measured
the same way.
"""

from __future__ import annotations

import shlex
import subprocess

FIELDS = ("VmRSS", "VmHWM", "RssAnon", "RssFile", "RssShmem")


def start(adb: list[str], pid: str) -> subprocess.Popen:
    """`adb` is the command prefix, e.g. [ADB, "-s", SERIAL]."""
    loop = (f"while [ -d /proc/{pid} ]; do grep -E '^({'|'.join(FIELDS)}):' /proc/{pid}/status; "
            "echo --; sleep 0.1; done")
    return subprocess.Popen([*adb, "shell", f"su 0 sh -c {shlex.quote(loop)}"],
                            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)


def peaks(p: subprocess.Popen) -> dict:
    """Stops the loop; the peaks in bytes: resident (VmRSS), hwm (VmHWM, the kernel's),
    anon (RssAnon + RssShmem), file (RssFile), and the number of samples."""
    if p.poll() is None:
        p.terminate()
    try:
        out = p.communicate(timeout=30)[0]
    except subprocess.TimeoutExpired:
        p.kill()
        out = p.communicate()[0]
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
