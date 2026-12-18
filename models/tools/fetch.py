"""Download the files sources.json lists and check every byte.

Run with `python3 -I` (download.sh does). Standard library only.

For each entry it asks the Hugging Face API for the files at the pinned revision, then for
each file: keeps it if a previous run checked it already, clones an identical file found in
the data directory or in a seed directory (APFS clone, so no space is used twice), and
downloads it otherwise (`hf download`, or curl when the `hf` CLI is missing). Every file is
then checked: LFS files by their SHA-256, small files by their git blob id, a file of a
plain URL by the size and SHA-256 its entry gives. An entry with
`same_weights_as` must also hold the very weights of that (gated) repository: each of its
LFS files must have the SHA-256 the original publishes.
"""

import argparse
import concurrent.futures
import hashlib
import json
import os
import shutil
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request

API = "https://huggingface.co/api/models"
LOCK = threading.Lock()


def log(msg):
    with LOCK:
        print(msg, flush=True)


def http_json(url):
    req = urllib.request.Request(url, headers={"User-Agent": "iagallery-models/1"})
    token = os.environ.get("HF_TOKEN")
    if token and url.startswith("https://huggingface.co/"):
        req.add_header("Authorization", f"Bearer {token}")
    for attempt in range(5):
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return json.load(r)
        except (urllib.error.URLError, TimeoutError) as e:
            if attempt == 4:
                raise
            time.sleep(2 + attempt * 3)
            last = e
    raise last  # unreachable


def revision_info(data, repo, rev):
    """The repository's files at `rev`, cached on disk (a revision never changes)."""
    cache = os.path.join(data, "hf-meta", f"{repo.replace('/', '__')}@{rev}.json")
    if os.path.exists(cache):
        with open(cache) as f:
            return json.load(f)
    info = http_json(f"{API}/{repo}/revision/{rev}?blobs=true")
    if info.get("sha") != rev:
        raise SystemExit(f"{repo}: the API answered revision {info.get('sha')} for {rev}")
    files = {
        s["rfilename"]: {
            "size": s.get("size"),
            "sha256": (s.get("lfs") or {}).get("sha256"),
            "blob": s.get("blobId"),
        }
        for s in info.get("siblings", [])
    }
    out = {"repo": repo, "revision": rev, "gated": info.get("gated"), "files": files}
    os.makedirs(os.path.dirname(cache), exist_ok=True)
    with open(cache + ".tmp", "w") as f:
        json.dump(out, f, indent=1)
    os.replace(cache + ".tmp", cache)
    return out


WEIGHTS = (".safetensors", ".gguf", ".bin", ".pth", ".pt", ".onnx", ".litertlm", ".task", ".tflite")


def is_weights(name):
    """Files that hold weights: a mirror must have the original's bytes for these. Its
    tokenizer and configuration files may differ (a mirror often fixes them); the
    README says which do."""
    return name.endswith(WEIGHTS) or name.endswith("tokenizer.model")


def sha256_of(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            b = f.read(16 << 20)
            if not b:
                return h.hexdigest()
            h.update(b)


def git_blob_of(path):
    size = os.path.getsize(path)
    h = hashlib.sha1(f"blob {size}\0".encode())
    with open(path, "rb") as f:
        while True:
            b = f.read(16 << 20)
            if not b:
                return h.hexdigest()
            h.update(b)


class Stamps:
    """What was checked, per directory: `.verified.json` maps a file to the size and
    modification time it had when checked, and its digest."""

    def __init__(self, directory):
        self.path = os.path.join(directory, ".verified.json")
        self.data = {}
        if os.path.exists(self.path):
            with open(self.path) as f:
                self.data = json.load(f)

    def valid(self, name, path):
        s = self.data.get(name)
        if not s or not os.path.exists(path):
            return None
        st = os.stat(path)
        if s["size"] == st.st_size and abs(s["mtime"] - st.st_mtime) < 1e-3:
            return s
        return None

    def put(self, name, path, digest):
        st = os.stat(path)
        with LOCK:
            self.data[name] = {"size": st.st_size, "mtime": st.st_mtime, **digest}
            with open(self.path + ".tmp", "w") as f:
                json.dump(self.data, f, indent=1, sort_keys=True)
            os.replace(self.path + ".tmp", self.path)


def known_copies(data, seeds):
    """Files already on disk by (name, size): every checked file under the data
    directory, and every file under the seed directories (checked before use)."""
    found = {}
    for root, dirs, names in os.walk(data):
        dirs[:] = [d for d in dirs if not d.startswith(".") and d not in ("hub", "keys", "bin")]
        if ".verified.json" in names:
            with open(os.path.join(root, ".verified.json")) as f:
                for rel, s in json.load(f).items():
                    found.setdefault((os.path.basename(rel), s["size"]), []).append(os.path.join(root, rel))
    for seed in seeds:
        for root, dirs, names in os.walk(seed):
            dirs[:] = [d for d in dirs if not d.startswith(".")]
            for n in names:
                p = os.path.join(root, n)
                try:
                    found.setdefault((n, os.path.getsize(p)), []).append(p)
                except OSError:
                    pass
    return found


def clone(src, dst):
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    tmp = dst + ".clone"
    if os.path.exists(tmp):
        os.remove(tmp)
    # APFS clone: shares the blocks until one side is written.
    if subprocess.run(["cp", "-c", src, tmp], capture_output=True).returncode != 0:
        shutil.copyfile(src, tmp)
    os.replace(tmp, dst)


def download(entry, name, dest_dir, size):
    dst = os.path.join(dest_dir, name)
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    if "url" in entry:
        cmd = ["curl", "-fsSL", "--retry", "5", "-C", "-", "-o", dst + ".part", entry["url"]]
        subprocess.run(cmd, check=True)
        os.replace(dst + ".part", dst)
        return
    hf = shutil.which("hf")
    if hf:
        env = dict(os.environ, HF_XET_HIGH_PERFORMANCE="1", HF_HUB_DISABLE_PROGRESS_BARS="1")
        cmd = [hf, "download", entry["repo"], name, "--revision", entry["revision"], "--local-dir", dest_dir]
        r = subprocess.run(cmd, env=env, capture_output=True, text=True)
        if r.returncode != 0:
            raise RuntimeError(f"hf download {entry['repo']} {name}: {r.stderr.strip()[-400:]}")
        return
    url = f"https://huggingface.co/{entry['repo']}/resolve/{entry['revision']}/{name}"
    cmd = ["curl", "-fsSL", "--retry", "5", "-C", "-", "-o", dst + ".part", url]
    token = os.environ.get("HF_TOKEN")
    if token:
        cmd[1:1] = ["-H", f"Authorization: Bearer {token}"]
    subprocess.run(cmd, check=True)
    os.replace(dst + ".part", dst)


def check(path, expect):
    """The digest of `path` if it is the file expected, else an error."""
    size = os.path.getsize(path)
    if expect.get("size") is not None and size != expect["size"]:
        raise RuntimeError(f"{path}: {size} bytes, expected {expect['size']}")
    if expect.get("sha256"):
        got = sha256_of(path)
        if got != expect["sha256"]:
            raise RuntimeError(f"{path}: sha256 {got}, expected {expect['sha256']}")
        return {"sha256": got}
    if expect.get("blob"):
        got = git_blob_of(path)
        if got != expect["blob"]:
            raise RuntimeError(f"{path}: git blob {got}, expected {expect['blob']}")
        return {"blob": got, "sha256": sha256_of(path)}
    return {"sha256": sha256_of(path)}


def fetch_entry(entry, data, copies, kind):
    dest_dir = os.path.join(data, entry["dir"])
    os.makedirs(dest_dir, exist_ok=True)
    stamps = Stamps(dest_dir)
    if entry.get("gated") and not os.environ.get("HF_TOKEN"):
        log(f"[{kind} {entry['id']}] skipped: {entry['repo']} is gated ({entry['gated']}): "
            "set HF_TOKEN to a token whose account accepted its licence")
        return {"id": entry["id"], "skipped": "gated"}
    if "url" in entry:
        expect_all = {entry["files"][0]: {"size": entry.get("size"), "sha256": entry.get("sha256")}}
    else:
        info = revision_info(data, entry["repo"], entry["revision"])
        expect_all = info["files"]
        original = None
        if entry.get("same_weights_as"):
            o = entry["same_weights_as"]
            original = revision_info(data, o["repo"], o["revision"])["files"]
    total = 0
    for name in entry["files"]:
        if name not in expect_all:
            raise SystemExit(f"{entry['id']}: {name} is not in {entry.get('repo')}@{entry.get('revision')}")
        expect = expect_all[name]
        path = os.path.join(dest_dir, name)
        if "url" not in entry and entry.get("same_weights_as") and expect.get("sha256") and is_weights(name):
            want = original.get(name, {}).get("sha256")
            if want != expect["sha256"]:
                raise SystemExit(f"{entry['id']}: {name} of {entry['repo']} is not the file "
                                 f"{entry['same_weights_as']['repo']} publishes ({expect['sha256']} vs {want})")
        if stamps.valid(name, path):
            total += os.path.getsize(path)
            continue
        how = None
        if not os.path.exists(path):
            for cand in copies.get((os.path.basename(name), expect.get("size")), []):
                if os.path.abspath(cand) == os.path.abspath(path):
                    continue
                try:
                    check(cand, expect)
                except Exception:
                    continue
                clone(cand, path)
                how = f"cloned from {cand}"
                break
        if not how:
            if os.path.exists(path):
                try:
                    digest = check(path, expect)
                    stamps.put(name, path, digest)
                    total += os.path.getsize(path)
                    continue
                except RuntimeError:
                    os.remove(path)
            t = time.time()
            download(entry, name, dest_dir, expect.get("size"))
            mb = os.path.getsize(path) / 1e6
            how = f"downloaded {mb:.1f} MB in {time.time() - t:.0f} s"
        digest = check(path, expect)
        stamps.put(name, path, digest)
        with LOCK:
            copies.setdefault((os.path.basename(name), os.path.getsize(path)), []).append(path)
        total += os.path.getsize(path)
        if os.path.getsize(path) > 1 << 20:
            log(f"[{kind} {entry['id']}] {name}: {how}, checked")
    log(f"[{kind} {entry['id']}] ready: {len(entry['files'])} files, {total / 1e9:.3f} GB in {dest_dir}")
    return {"id": entry["id"], "bytes": total, "dir": dest_dir}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--sources", required=True)
    ap.add_argument("--data", required=True)
    ap.add_argument("--only", default="", help="comma-separated ids")
    ap.add_argument("--what", default="all", choices=["all", "originals", "google"])
    ap.add_argument("--seed", action="append", default=[], help="directories that may hold identical files")
    ap.add_argument("--jobs", type=int, default=3)
    a = ap.parse_args()
    with open(a.sources) as f:
        src = json.load(f)
    only = {x for x in a.only.split(",") if x}
    work = []
    for kind in ("originals", "google"):
        if a.what in ("all", kind):
            work += [(kind, e) for e in src[kind] if not only or e["id"] in only]
    if not work:
        raise SystemExit("nothing to fetch")
    copies = known_copies(a.data, [s for s in a.seed if os.path.isdir(s)])
    failed = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=a.jobs) as pool:
        futs = {pool.submit(fetch_entry, e, a.data, copies, kind): (kind, e["id"]) for kind, e in work}
        for fut in concurrent.futures.as_completed(futs):
            try:
                fut.result()
            except BaseException as e:  # report every failure, then fail
                failed.append(futs[fut])
                log(f"[{futs[fut][0]} {futs[fut][1]}] FAILED: {e}")
    if failed:
        raise SystemExit(f"{len(failed)} failed: {failed}")


if __name__ == "__main__":
    main()
