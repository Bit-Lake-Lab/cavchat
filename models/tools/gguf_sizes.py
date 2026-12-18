"""Bytes of a GGUF by tensor type and by tensor group: `python3 -I gguf_sizes.py FILE [--json]`.

Reads the header only (standard library)."""

import json
import re
import struct
import sys
from collections import defaultdict

# ggml type: (block elements, block bytes)
TYPES = {
    0: ("F32", 1, 4), 1: ("F16", 1, 2), 2: ("Q4_0", 32, 18), 3: ("Q4_1", 32, 20),
    6: ("Q5_0", 32, 22), 7: ("Q5_1", 32, 24), 8: ("Q8_0", 32, 34), 9: ("Q8_1", 32, 36),
    10: ("Q2_K", 256, 84), 11: ("Q3_K", 256, 110), 12: ("Q4_K", 256, 144), 13: ("Q5_K", 256, 176),
    14: ("Q6_K", 256, 210), 15: ("Q8_K", 256, 292), 16: ("IQ2_XXS", 256, 66), 17: ("IQ2_XS", 256, 74),
    18: ("IQ3_XXS", 256, 98), 19: ("IQ1_S", 256, 50), 20: ("IQ4_NL", 32, 18), 21: ("IQ3_S", 256, 110),
    22: ("IQ2_S", 256, 82), 23: ("IQ4_XS", 256, 136), 24: ("I8", 1, 1), 25: ("I16", 1, 2),
    26: ("I32", 1, 4), 27: ("I64", 1, 8), 28: ("F64", 1, 8), 29: ("IQ1_M", 256, 56), 30: ("BF16", 1, 2),
    34: ("TQ1_0", 256, 54), 35: ("TQ2_0", 256, 66), 39: ("MXFP4", 32, 17),
}


def main(path, as_json):
    f = open(path, "rb")
    rd = lambda fmt: struct.unpack("<" + fmt, f.read(struct.calcsize("<" + fmt)))[0]

    def rstr():
        return f.read(rd("Q")).decode("utf-8", "replace")

    def rval(t):
        if t in (0, 1): return rd("B" if t == 0 else "b")
        if t in (2, 3): return rd("H" if t == 2 else "h")
        if t in (4, 5): return rd("I" if t == 4 else "i")
        if t == 6: return rd("f")
        if t == 7: return rd("?")
        if t == 8: return rstr()
        if t == 9:
            et, n = rd("I"), rd("Q")
            return [rval(et) for _ in range(n)]
        if t in (10, 11): return rd("Q" if t == 10 else "q")
        if t == 12: return rd("d")
        raise ValueError(f"kv type {t}")

    assert f.read(4) == b"GGUF"
    rd("I")
    nt, nkv = rd("Q"), rd("Q")
    kv = {}
    for _ in range(nkv):
        k = rstr()
        v = rval(rd("I"))
        kv[k] = v if not isinstance(v, list) else f"[{len(v)}]"
    by_type, by_group = defaultdict(int), defaultdict(int)
    for _ in range(nt):
        name = rstr()
        dims = [rd("Q") for _ in range(rd("I"))]
        t = rd("I")
        rd("Q")
        n = 1
        for d in dims:
            n *= d
        tname, be, bb = TYPES[t]
        b = n // be * bb
        by_type[tname] += b
        by_group[re.sub(r"^blk\.\d+\.", "blk.N.", name)] += b
    total = sum(by_type.values())
    out = {"file": path, "arch": kv.get("general.architecture"), "file_type": kv.get("general.file_type"),
           "tensor_bytes": total, "by_type": dict(sorted(by_type.items(), key=lambda x: -x[1])),
           "largest_groups": dict(sorted(by_group.items(), key=lambda x: -x[1])[:8])}
    if as_json:
        print(json.dumps(out, indent=1))
    else:
        print(f"{path}: {out['arch']}, {total / 1e9:.3f} GB of tensors")
        for k, v in out["by_type"].items():
            print(f"  {k:8} {v / 1e9:8.3f} GB")
        for k, v in out["largest_groups"].items():
            print(f"  {k:40} {v / 1e9:8.3f} GB")


if __name__ == "__main__":
    main(sys.argv[1], "--json" in sys.argv)
