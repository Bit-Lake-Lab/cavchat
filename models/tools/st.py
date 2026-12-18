"""Safetensors files from the checkpoints the TTS models are published in, without PyTorch.

    python3 -I st.py pack OUT.safetensors [PREFIX=]IN ...   # IN: a torch.save file or a .safetensors
    python3 -I st.py index DIR FILE.safetensors ...          # model.safetensors.index.json over them

`pack` writes every tensor of the inputs into one safetensors file, each name prefixed with
PREFIX (and a dot) when one is given, the values as they are (same dtype, same bytes; a
strided tensor is gathered into row-major order). A `torch.save` zip is read by a pickle
machine that only knows the handful of names a state dictionary uses (OrderedDict, the
tensor and parameter rebuilders, the typed storages) and builds plain data from them: any
other name in the pickle stops the read, so nothing the file names is ever run.

`index` writes the index CAVS DB reads a model of several safetensors files through.
"""

import collections
import io
import json
import os
import pickle
import struct
import sys
import zipfile

DTYPES = {  # torch storage -> (safetensors dtype, item size)
    "DoubleStorage": ("F64", 8), "FloatStorage": ("F32", 4), "HalfStorage": ("F16", 2),
    "BFloat16Storage": ("BF16", 2), "LongStorage": ("I64", 8), "IntStorage": ("I32", 4),
    "ShortStorage": ("I16", 2), "CharStorage": ("I8", 1), "ByteStorage": ("U8", 1),
    "BoolStorage": ("BOOL", 1),
}
SIZES = {"F64": 8, "F32": 4, "F16": 2, "BF16": 2, "I64": 8, "I32": 4, "I16": 2, "I8": 1, "U8": 1, "BOOL": 1}


class Storage:
    def __init__(self, zf, prefix, kind, key):
        if kind not in DTYPES:
            raise pickle.UnpicklingError(f"storage type {kind} is not supported")
        self.zf, self.name = zf, f"{prefix}data/{key}"
        self.dtype, self.item = DTYPES[kind]
        self._bytes = None

    def bytes(self):
        if self._bytes is None:
            self._bytes = self.zf.read(self.name)
        return self._bytes


class Tensor:
    def __init__(self, storage, offset, size, stride):
        self.storage, self.offset, self.shape, self.stride = storage, offset, tuple(size), tuple(stride)
        self.dtype = storage.dtype

    def data(self):
        item, raw = self.storage.item, self.storage.bytes()
        n = 1
        for d in self.shape:
            n *= d
        contiguous, acc = [], 1
        for d in reversed(self.shape):
            contiguous.insert(0, acc)
            acc *= d
        if n == 0:
            return b""
        if tuple(contiguous) == self.stride or n == 1:
            return raw[self.offset * item:(self.offset + n) * item]
        # Gather a strided view, a row at a time where rows are contiguous.
        out = bytearray()
        shape, stride = self.shape, self.stride
        last = shape[-1] if shape else 1
        lead = shape[:-1]
        idx = [0] * len(lead)
        while True:
            base = self.offset + sum(i * s for i, s in zip(idx, stride[:-1]))
            if stride[-1] == 1:
                out += raw[base * item:(base + last) * item]
            else:
                for j in range(last):
                    p = (base + j * stride[-1]) * item
                    out += raw[p:p + item]
            k = len(lead) - 1
            while k >= 0:
                idx[k] += 1
                if idx[k] < lead[k]:
                    break
                idx[k] = 0
                k -= 1
            if k < 0:
                return bytes(out)


def rebuild_tensor(storage, offset, size, stride, *_):
    return Tensor(storage, offset, size, stride)


def rebuild_parameter(data, *_):
    return data


def rebuild_from_type(func, _new_type, args, _state):
    if func not in (rebuild_tensor, rebuild_parameter):
        raise pickle.UnpicklingError("unexpected rebuild function")
    return func(*args)


class StorageType:
    def __init__(self, name):
        self.name = name


ALLOWED = {
    ("collections", "OrderedDict"): collections.OrderedDict,
    ("torch._utils", "_rebuild_tensor_v2"): rebuild_tensor,
    ("torch._utils", "_rebuild_tensor"): rebuild_tensor,
    ("torch._utils", "_rebuild_parameter"): rebuild_parameter,
    ("torch._tensor", "_rebuild_from_type_v2"): rebuild_from_type,
}


class SafeUnpickler(pickle.Unpickler):
    def __init__(self, data, zf, prefix):
        super().__init__(io.BytesIO(data))
        self.zf, self.prefix, self.storages = zf, prefix, {}

    def find_class(self, module, name):
        if (module, name) in ALLOWED:
            return ALLOWED[(module, name)]
        if module == "torch" and name in DTYPES:
            return StorageType(name)
        raise pickle.UnpicklingError(f"{module}.{name} is not allowed in a checkpoint")

    def persistent_load(self, pid):
        if not (isinstance(pid, tuple) and pid and pid[0] == "storage"):
            raise pickle.UnpicklingError(f"unexpected persistent id {pid!r}")
        kind, key = pid[1], pid[2]
        if not isinstance(kind, StorageType):
            raise pickle.UnpicklingError("untyped storage is not supported")
        if key not in self.storages:
            self.storages[key] = Storage(self.zf, self.prefix, kind.name, key)
        return self.storages[key]


def flatten(obj, prefix, out):
    if isinstance(obj, Tensor):
        out[prefix] = obj
    elif isinstance(obj, dict):
        for k, v in obj.items():
            flatten(v, f"{prefix}.{k}" if prefix else str(k), out)
    else:
        raise ValueError(f"{prefix}: {type(obj).__name__} is not a tensor or a dictionary of tensors")


def read_torch(path):
    zf = zipfile.ZipFile(path)
    pkl = [n for n in zf.namelist() if n.endswith("data.pkl")]
    if len(pkl) != 1:
        raise ValueError(f"{path}: not a torch.save zip")
    prefix = pkl[0][: -len("data.pkl")]
    obj = SafeUnpickler(zf.read(pkl[0]), zf, prefix).load()
    out = {}
    flatten(obj, "", out)
    return {k: (t.dtype, list(t.shape), t.data) for k, t in out.items()}


def read_safetensors(path):
    with open(path, "rb") as f:
        n = struct.unpack("<Q", f.read(8))[0]
        header = json.loads(f.read(n))
    base = 8 + n
    out = {}
    for k, v in header.items():
        if k == "__metadata__":
            continue
        a, b = v["data_offsets"]

        def data(a=a, b=b):
            with open(path, "rb") as f:
                f.seek(base + a)
                return f.read(b - a)

        out[k] = (v["dtype"], v["shape"], data)
    return out


def pack(out_path, inputs):
    tensors = {}
    for spec in inputs:
        prefix, _, path = spec.rpartition("=") if "=" in spec else ("", "", spec)
        src = read_safetensors(path) if path.endswith(".safetensors") else read_torch(path)
        for k, v in src.items():
            name = f"{prefix}.{k}" if prefix else k
            if name in tensors:
                raise ValueError(f"{name} appears twice")
            tensors[name] = v
    header, offset = {}, 0
    for name in sorted(tensors):
        dtype, shape, _ = tensors[name]
        n = SIZES[dtype]
        for d in shape:
            n *= d
        header[name] = {"dtype": dtype, "shape": shape, "data_offsets": [offset, offset + n]}
        offset += n
    header["__metadata__"] = {"format": "pt"}
    h = json.dumps(header, separators=(",", ":")).encode()
    h += b" " * (-len(h) % 8)
    tmp = out_path + ".tmp"
    with open(tmp, "wb") as f:
        f.write(struct.pack("<Q", len(h)))
        f.write(h)
        for name in sorted(tensors):
            b = tensors[name][2]()
            a0, a1 = header[name]["data_offsets"]
            if len(b) != a1 - a0:
                raise ValueError(f"{name}: {len(b)} bytes, expected {a1 - a0}")
            f.write(b)
    os.replace(tmp, out_path)
    print(f"{out_path}: {len(tensors)} tensors, {offset / 1e6:.1f} MB")


def index(directory, files):
    weight_map, total = {}, 0
    for f in files:
        for k, (dtype, shape, _) in read_safetensors(os.path.join(directory, f)).items():
            if k in weight_map:
                raise ValueError(f"{k} is in {weight_map[k]} and {f}")
            weight_map[k] = f
            n = SIZES[dtype]
            for d in shape:
                n *= d
            total += n
    with open(os.path.join(directory, "model.safetensors.index.json"), "w") as out:
        json.dump({"metadata": {"total_size": total}, "weight_map": dict(sorted(weight_map.items()))}, out, indent=1)
    print(f"{directory}/model.safetensors.index.json: {len(weight_map)} tensors in {len(files)} files")


if __name__ == "__main__":
    if len(sys.argv) >= 4 and sys.argv[1] == "pack":
        pack(sys.argv[2], sys.argv[3:])
    elif len(sys.argv) >= 4 and sys.argv[1] == "index":
        index(sys.argv[2], sys.argv[3:])
    else:
        raise SystemExit(__doc__)
