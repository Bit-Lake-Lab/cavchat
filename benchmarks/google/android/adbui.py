"""Small adb + uiautomator driver used by the Gallery benchmark automation.

Only addresses the device named by $ANDROID_SERIAL (default emulator-5554).
"""

from __future__ import annotations

import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass

ADB = os.environ.get(
    "ADB", os.path.expanduser("~/Library/Android/sdk/platform-tools/adb")
)
SERIAL = os.environ.get("ANDROID_SERIAL", "emulator-5554")


def adb(*args: str, check: bool = True, timeout: float | None = 600) -> str:
    out = subprocess.run(
        [ADB, "-s", SERIAL, *args],
        capture_output=True,
        text=True,
        timeout=timeout,
    )
    if check and out.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} failed: {out.stderr.strip()}")
    return out.stdout


def sh(cmd: str, check: bool = True, timeout: float | None = 600) -> str:
    return adb("shell", cmd, check=check, timeout=timeout)


@dataclass
class Node:
    text: str
    desc: str
    rid: str
    cls: str
    clickable: bool
    scrollable: bool
    bounds: tuple[int, int, int, int]

    @property
    def center(self) -> tuple[int, int]:
        x1, y1, x2, y2 = self.bounds
        return (x1 + x2) // 2, (y1 + y2) // 2

    @property
    def label(self) -> str:
        return self.text or self.desc


_BOUNDS = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")

# Called before every dump, so a caller can put its app back in front first (the device
# may be shared, and another app can come to the front between two steps).
BEFORE_DUMP = None


def dump() -> list[Node]:
    """Return every node of the current window (uiautomator dump)."""
    if BEFORE_DUMP:
        BEFORE_DUMP()
    for _ in range(5):
        xml = sh(
            "uiautomator dump /sdcard/iagf-ui.xml >/dev/null 2>&1; cat /sdcard/iagf-ui.xml",
            check=False,
        )
        if "<hierarchy" in xml:
            break
        time.sleep(1)
    else:
        raise RuntimeError("uiautomator dump failed")
    xml = xml[xml.index("<?xml") if "<?xml" in xml else xml.index("<hierarchy") :]
    root = ET.fromstring(xml)
    nodes = []
    for n in root.iter("node"):
        m = _BOUNDS.match(n.get("bounds", ""))
        if not m:
            continue
        nodes.append(
            Node(
                text=n.get("text", ""),
                desc=n.get("content-desc", ""),
                rid=n.get("resource-id", ""),
                cls=n.get("class", ""),
                clickable=n.get("clickable") == "true",
                scrollable=n.get("scrollable") == "true",
                bounds=tuple(int(g) for g in m.groups()),  # type: ignore[arg-type]
            )
        )
    return nodes


def find(label: str | re.Pattern, nodes: list[Node] | None = None, exact: bool = False) -> Node | None:
    nodes = nodes if nodes is not None else dump()
    for n in nodes:
        for value in (n.text, n.desc):
            if not value:
                continue
            if isinstance(label, re.Pattern):
                if label.search(value):
                    return n
            elif (value == label) if exact else (label.lower() in value.lower()):
                return n
    return None


def wait_for(label: str | re.Pattern, timeout: float = 30, exact: bool = False) -> Node:
    deadline = time.time() + timeout
    while time.time() < deadline:
        n = find(label, exact=exact)
        if n:
            return n
        time.sleep(1)
    raise TimeoutError(f"'{label}' did not appear within {timeout}s")


def tap_xy(x: int, y: int) -> None:
    sh(f"input tap {x} {y}")


def tap(label: str | re.Pattern, timeout: float = 30, exact: bool = False) -> Node:
    n = wait_for(label, timeout=timeout, exact=exact)
    tap_xy(*n.center)
    return n


def tap_if_present(label: str | re.Pattern, exact: bool = False) -> bool:
    n = find(label, exact=exact)
    if n:
        tap_xy(*n.center)
        return True
    return False


def swipe_up(fraction: float = 0.5) -> None:
    size = sh("wm size").strip().split()[-1]
    w, h = (int(v) for v in size.split("x"))
    y1 = int(h * 0.75)
    y2 = int(h * (0.75 - fraction))
    sh(f"input swipe {w // 2} {y1} {w // 2} {y2} 400")


def type_text(text: str) -> None:
    sh("input text " + text.replace(" ", "%s"))


def screenshot(path: str) -> None:
    with open(path, "wb") as f:
        subprocess.run([ADB, "-s", SERIAL, "exec-out", "screencap", "-p"], stdout=f, check=True)


def print_tree(nodes: list[Node] | None = None) -> None:
    for n in nodes if nodes is not None else dump():
        if n.text or n.desc or n.clickable:
            print(
                f"{n.text!r:50.50} {n.desc!r:30.30} {n.bounds} {'C' if n.clickable else ''}{'S' if n.scrollable else ''}",
                file=sys.stderr,
            )


if __name__ == "__main__":
    # `python3 adbui.py` prints the current screen's nodes; `python3 adbui.py tap <label>` taps.
    if len(sys.argv) >= 3 and sys.argv[1] == "tap":
        tap(" ".join(sys.argv[2:]))
    else:
        print_tree()
