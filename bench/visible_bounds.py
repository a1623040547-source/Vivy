"""Check that each expected control in a light fixture has visible ink in a paired screenshot.

Use a JSON object of test aliases and [left, top, right, bottom] accessibility
bounds, captured at the same resolution as the PNG. This catches white overlays
even when accessibility tests pass. Nonblank bounds still need visual review.
"""
import argparse
import json
from pathlib import Path

from PIL import Image


def ink_counts(frame, bounds):
    if not isinstance(bounds, dict) or not bounds:
        raise ValueError("No control bounds")
    gray = frame.convert("L")
    result = {}
    for name, box in bounds.items():
        left, top, right, bottom = box
        if not (0 <= left < right <= gray.width and 0 <= top < bottom <= gray.height):
            raise ValueError(f"Outside frame: {name}")
        result[name] = sum(gray.crop(box).histogram()[:190])
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("screenshot")
    parser.add_argument("bounds", type=Path)
    args = parser.parse_args()
    with Image.open(args.screenshot) as frame:
        counts = ink_counts(frame, json.loads(args.bounds.read_text(encoding="utf-8")))
    print(json.dumps(counts))
    raise SystemExit(0 if all(counts.values()) else 1)
