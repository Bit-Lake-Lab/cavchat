"""What a .litertlm (or .task, or .tflite) holds: each TFLite model in it, and the bytes of
its weights by element type. `python3 -I litertlm_sizes.py FILE [--json] [--names N]`.

Standard library only; reads the flatbuffers without running anything. A TFLite model is
found by its "TFL3" identifier at a 16 KiB-aligned section start (.litertlm), or at a zip
member (.task), or at the start of the file (.tflite)."""

import json
import mmap
import re
import struct
import sys
import zipfile
from collections import defaultdict

TYPES = {0: "FLOAT32", 1: "FLOAT16", 2: "INT32", 3: "UINT8", 4: "INT64", 5: "STRING", 6: "BOOL",
         7: "INT16", 8: "COMPLEX64", 9: "INT8", 10: "FLOAT64", 11: "COMPLEX128", 12: "UINT64",
         13: "RESOURCE", 14: "VARIANT", 15: "UINT32", 16: "UINT16", 17: "INT4", 18: "BFLOAT16", 19: "INT2"}


class FB:
    def __init__(self, buf, base):
        self.b, self.base = buf, base

    def u32(self, p): return struct.unpack_from("<I", self.b, p)[0]
    def i32(self, p): return struct.unpack_from("<i", self.b, p)[0]
    def u16(self, p): return struct.unpack_from("<H", self.b, p)[0]

    def field(self, t, i):
        vt = t - self.i32(t)
        vlen = self.u16(vt)
        o = 4 + 2 * i
        if o >= vlen:
            return None
        off = self.u16(vt + o)
        return t + off if off else None

    def table(self, t, i):
        p = self.field(t, i)
        return p + self.u32(p) if p is not None else None

    def vector(self, t, i):
        p = self.field(t, i)
        if p is None:
            return None, 0
        v = p + self.u32(p)
        return v + 4, self.u32(v)

    def tables(self, t, i):
        v, n = self.vector(t, i)
        return [v + 4 * k + self.u32(v + 4 * k) for k in range(n)] if v else []

    def string(self, t, i):
        v, n = self.vector(t, i)
        return bytes(self.b[v:v + n]).decode("utf-8", "replace") if v else ""

    def scalar(self, t, i, fmt, default=0):
        p = self.field(t, i)
        return struct.unpack_from("<" + fmt, self.b, p)[0] if p is not None else default


def tflite(buf, start, group):
    fb = FB(buf, start)
    root = start + fb.u32(start)
    buffers = fb.tables(root, 4)
    sizes = []
    for b in buffers:
        _, n = fb.vector(b, 0)
        size = n or fb.scalar(b, 2, "Q")
        sizes.append(size)
    by_type, by_name, seen = defaultdict(int), defaultdict(int), set()
    for sg in fb.tables(root, 2):
        for t in fb.tables(sg, 0):
            bi = fb.scalar(t, 2, "I")
            if bi == 0 or bi in seen or bi >= len(sizes) or sizes[bi] == 0:
                continue
            seen.add(bi)
            ty = TYPES.get(fb.scalar(t, 1, "b"), "?")
            name = fb.string(t, 3)
            by_type[ty] += sizes[bi]
            by_name[group(name)] += sizes[bi]
    return {"weights": sum(by_type.values()), "by_type": dict(sorted(by_type.items(), key=lambda x: -x[1])),
            "by_name": dict(sorted(by_name.items(), key=lambda x: -x[1]))}


def group(name):
    name = re.sub(r"\d+", "N", name)
    return "/".join(name.split("/")[:3])[:80]


def main(path, as_json, top):
    out = {"file": path, "models": []}
    with open(path, "rb") as f:
        mm = mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ)
        out["bytes"] = len(mm)
        starts = []
        if mm[:4] == b"PK\x03\x04":
            with zipfile.ZipFile(path) as z:
                for zi in z.infolist():
                    if zi.compress_type == 0:
                        hdr = zi.header_offset
                        n, e = struct.unpack_from("<HH", mm, hdr + 26)
                        starts.append((hdr + 30 + n + e, zi.filename, zi.file_size))
                    else:
                        out["models"].append({"name": zi.filename, "bytes": zi.file_size, "compressed": True})
        elif mm[4:8] == b"TFL3":
            starts.append((0, "model", len(mm)))
        else:
            p = mm.find(b"TFL3")
            while p != -1:
                s = p - 4
                if s % 16384 == 0:
                    starts.append((s, f"section@{s}", None))
                p = mm.find(b"TFL3", p + 4)
        for s, name, size in starts:
            if mm[s + 4:s + 8] != b"TFL3":
                out["models"].append({"name": name, "bytes": size, "tflite": False})
                continue
            r = tflite(mm, s, group)
            r["name"] = name
            names = list(r["by_name"].items())[:top]
            r["by_name"] = dict(names)
            out["models"].append(r)
    if as_json:
        print(json.dumps(out, indent=1))
        return
    print(f"{path}: {out['bytes'] / 1e9:.3f} GB")
    for m in out["models"]:
        if "weights" not in m:
            print(f"  {m['name']}: {m.get('bytes')} bytes (not a TFLite model)")
            continue
        types = ", ".join(f"{k} {v / 1e6:.1f} MB" for k, v in m["by_type"].items())
        print(f"  {m['name']}: weights {m['weights'] / 1e6:.1f} MB ({types})")
        for k, v in m["by_name"].items():
            print(f"      {k:60} {v / 1e6:9.1f} MB")


if __name__ == "__main__":
    top = 6
    if "--names" in sys.argv:
        top = int(sys.argv[sys.argv.index("--names") + 1])
    main(sys.argv[1], "--json" in sys.argv, top)
