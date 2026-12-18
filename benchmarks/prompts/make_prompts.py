"""Build the shared performance prompts: user turns of exactly 128, 512 and 1024 tokens.

Each prompt is a prefix of source/passage.txt followed by a fixed instruction that asks
for a long answer, so that greedy decoding produces at least 128 tokens. Token counts
are those of Gemma 4's tokenizer (the same for E2B and E4B), without special tokens and
without the chat template; the chat template adds the same few tokens on both sides.

Run (needs the `tokenizers` package, 0.x API and Gemma 4's tokenizer.json):
    uv run --no-project --with 'tokenizers<1' python benchmarks/prompts/make_prompts.py \
        --tokenizer /Volumes/Data/iagallery/hf/gemma-4-E4B-it/tokenizer.json
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os

from tokenizers import Tokenizer

HERE = os.path.dirname(os.path.abspath(__file__))
LENGTHS = (128, 512, 1024)
INSTRUCTION = (
    "\n\nUsing only the notes above, write a detailed report for the town newsletter. "
    "Retell the work in order, explain why each repair was needed and how it was done, "
    "and finish with a paragraph about what still has to be checked. "
    "Write at least five paragraphs."
)


def count(tok: Tokenizer, text: str) -> int:
    return len(tok.encode(text, add_special_tokens=False).ids)


def build(tok: Tokenizer, passage: str, target: int) -> str:
    ids = tok.encode(passage, add_special_tokens=False).ids
    lo, hi = 1, len(ids)
    # Largest passage prefix (in tokens) whose prompt is <= target tokens.
    best = None
    while lo <= hi:
        mid = (lo + hi) // 2
        text = tok.decode(ids[:mid]).rstrip() + INSTRUCTION
        n = count(tok, text)
        if n <= target:
            best = (mid, text, n)
            lo = mid + 1
        else:
            hi = mid - 1
    assert best is not None
    mid, text, n = best
    # Walk forward one token at a time to land exactly on the target if a prefix
    # boundary re-tokenizes differently.
    k = mid
    while n != target and k < len(ids):
        k += 1
        cand = tok.decode(ids[:k]).rstrip() + INSTRUCTION
        m = count(tok, cand)
        if m == target:
            text, n = cand, m
            break
        if m > target + 2:
            break
    if n != target:
        raise SystemExit(f"could not build a prompt of exactly {target} tokens (got {n})")
    return text


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--tokenizer", required=True)
    args = ap.parse_args()
    tok = Tokenizer.from_file(args.tokenizer)
    with open(os.path.join(HERE, "source", "passage.txt"), encoding="utf-8") as f:
        passage = f.read().strip()
    os.makedirs(os.path.join(HERE, "perf"), exist_ok=True)
    manifest = {
        "tokenizer": "Gemma 4 (google/gemma-4-E4B-it tokenizer.json)",
        "tokenizer_sha256": hashlib.sha256(open(args.tokenizer, "rb").read()).hexdigest(),
        "counted_without_special_tokens_or_chat_template": True,
        "instruction": INSTRUCTION.strip(),
        "generated_tokens": 128,
        "sampling": "greedy",
        "prompts": [],
    }
    for n in LENGTHS:
        text = build(tok, passage, n)
        name = f"p{n}.txt"
        with open(os.path.join(HERE, "perf", name), "w", encoding="utf-8") as f:
            f.write(text + "\n")
        manifest["prompts"].append(
            {
                "file": f"perf/{name}",
                "tokens": count(tok, text),
                "characters": len(text),
                "sha256": hashlib.sha256(text.encode("utf-8")).hexdigest(),
            }
        )
        print(f"{name}: {count(tok, text)} tokens, {len(text)} chars")
    with open(os.path.join(HERE, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=2)
        f.write("\n")


if __name__ == "__main__":
    main()
