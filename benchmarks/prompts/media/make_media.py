"""Makes the image and audio inputs of the media cases, so nothing in them comes from
anyone else: PNGs drawn here (standard library only), WAVs spoken by macOS's `say`.

    python3 benchmarks/prompts/media/make_media.py

The files are committed; this records how they were made. `say` voices differ between
macOS versions, so a regenerated WAV may not match byte for byte.
"""

from __future__ import annotations

import json
import os
import struct
import subprocess
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))


def png(path: str, w: int, h: int, pixel) -> None:
    rows = b"".join(b"\x00" + b"".join(bytes(pixel(x, y)) for x in range(w)) for y in range(h))

    def chunk(tag: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    with open(path, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n")
        f.write(chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)))
        f.write(chunk(b"IDAT", zlib.compress(rows, 9)))
        f.write(chunk(b"IEND", b""))


WHITE, RED, BLUE, GREEN = (255, 255, 255), (220, 30, 30), (30, 60, 210), (20, 150, 60)


def red_circle(x, y):
    return RED if (x - 192) ** 2 + (y - 192) ** 2 <= 120 ** 2 else WHITE


def three_squares(x, y):
    for x0 in (40, 160, 280):
        if x0 <= x < x0 + 70 and 155 <= y < 225:
            return BLUE
    return WHITE


def stripes(x, y):
    return GREEN if y < 128 else WHITE if y < 256 else RED


CASES = [
    {"id": "i01-shape", "image": "red_circle.png",
     "prompt": "What shape is in this image, and what color is it? Answer in a few words.",
     "expect_re": r"(?=.*\bred\b)(?=.*\bcircle\b)"},
    {"id": "i02-count", "image": "three_squares.png",
     "prompt": "How many squares are in this image? Answer with the number only.",
     "expect_re": r"\b(3|three)\b"},
    {"id": "i03-stripes", "image": "stripes.png",
     "prompt": "This image has three horizontal stripes. What are their colors, from top to bottom?",
     "expect_re": r"green.*white.*red"},
    {"id": "a01-transcribe", "audio": "meeting.wav", "say": "The meeting has been moved to Thursday at three o'clock.",
     "prompt": "Transcribe this audio exactly.",
     "expect_re": r"meeting.*moved.*thursday.*(three|3)"},
    {"id": "a02-items", "audio": "shopping.wav", "say": "Please buy milk, eggs and bread on the way home.",
     "prompt": "Which three things should be bought? Answer with a comma-separated list.",
     "expect_re": r"(?=.*milk)(?=.*eggs)(?=.*bread)"},
]


def main() -> None:
    png(os.path.join(HERE, "red_circle.png"), 384, 384, red_circle)
    png(os.path.join(HERE, "three_squares.png"), 384, 384, three_squares)
    png(os.path.join(HERE, "stripes.png"), 384, 384, stripes)
    for c in CASES:
        if "say" in c:
            subprocess.run(["say", "-o", os.path.join(HERE, c["audio"]), "--file-format=WAVE",
                            "--data-format=LEI16@16000", c["say"]], check=True)
    with open(os.path.join(HERE, "cases.jsonl"), "w") as f:
        for c in CASES:
            f.write(json.dumps({k: v for k, v in c.items() if k != "say"} | ({"spoken": c["say"]} if "say" in c else {}),
                               ensure_ascii=False) + "\n")


if __name__ == "__main__":
    main()
