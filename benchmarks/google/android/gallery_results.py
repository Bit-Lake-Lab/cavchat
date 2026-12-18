"""Decode Gallery's benchmark DataStore (files/datastore/benchmark_results.pb).

Schema: Android/src/app/src/main/proto/benchmark.proto of google-ai-edge/gallery 1.0.25.
A minimal protobuf wire-format reader, so no protobuf package is needed.
"""

from __future__ import annotations

import struct
import sys
import json


def _varint(b: bytes, i: int) -> tuple[int, int]:
    shift = v = 0
    while True:
        c = b[i]
        i += 1
        v |= (c & 0x7F) << shift
        if not c & 0x80:
            return v, i
        shift += 7


def _fields(b: bytes):
    i = 0
    while i < len(b):
        key, i = _varint(b, i)
        num, wt = key >> 3, key & 7
        if wt == 0:
            v, i = _varint(b, i)
        elif wt == 1:
            v = b[i : i + 8]
            i += 8
        elif wt == 2:
            n, i = _varint(b, i)
            v = b[i : i + n]
            i += n
        elif wt == 5:
            v = b[i : i + 4]
            i += 4
        else:
            raise ValueError(f"unsupported wire type {wt}")
        yield num, wt, v


def _double(v: bytes) -> float:
    return struct.unpack("<d", v)[0]


def _value_series(b: bytes) -> dict:
    out: dict = {"value": []}
    names = {2: "min", 3: "max", 4: "avg", 5: "median", 7: "pct25", 8: "pct75"}
    for num, wt, v in _fields(b):
        if num == 1:
            if wt == 2:  # packed
                out["value"] += [struct.unpack("<d", v[k : k + 8])[0] for k in range(0, len(v), 8)]
            else:
                out["value"].append(_double(v))
        elif num in names and wt == 1:
            out[names[num]] = _double(v)
    return out


def _basic_info(b: bytes) -> dict:
    out: dict = {}
    for num, wt, v in _fields(b):
        if num == 1:
            out["start_ms"] = v
        elif num == 2:
            out["end_ms"] = v
        elif num == 3:
            out["model_name"] = v.decode()
        elif num == 4:
            out["accelerator"] = v.decode()
        elif num == 5:
            out["prefill_tokens"] = v
        elif num == 6:
            out["decode_tokens"] = v
        elif num == 7:
            out["number_of_runs"] = v
        elif num == 8:
            out["app_version"] = v.decode()
    return out


def _stats(b: bytes) -> dict:
    out: dict = {}
    for num, wt, v in _fields(b):
        if num == 1:
            out["prefill_speed_tps"] = _value_series(v)
        elif num == 2:
            out["decode_speed_tps"] = _value_series(v)
        elif num == 3:
            out["time_to_first_token_s"] = _value_series(v)
        elif num == 4:
            out["first_init_time_ms"] = _double(v)
        elif num == 5:
            out["non_first_init_time_ms"] = _value_series(v)
    return out


def decode(data: bytes) -> list[dict]:
    results = []
    for num, _, v in _fields(data):
        if num != 1:
            continue
        for rnum, _, rv in _fields(v):
            if rnum != 2:  # llm_result
                continue
            res: dict = {}
            for lnum, _, lv in _fields(rv):
                if lnum == 2:
                    res["basic_info"] = _basic_info(lv)
                elif lnum == 3:
                    res["stats"] = _stats(lv)
            results.append(res)
    return results


if __name__ == "__main__":
    print(json.dumps(decode(open(sys.argv[1], "rb").read()), indent=2))
