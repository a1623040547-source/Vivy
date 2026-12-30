"""Measure local screenshot evidence for a designated interaction layer.

Supply a settled frame and three same-size captures from the same state.
Use opacity:0 to hide the subject (-without), occluder (-clear) or both
(-neither). Pause animation and keep layout fixed. A failed check needs
visual review. It cannot tell intentional masking from a layout defect.
"""
import argparse
import json
from pathlib import Path

import numpy as np
from PIL import Image


def visibility(frame, delta):
    def pixels(suffix):
        with Image.open(frame.with_name(frame.stem + suffix + ".png")) as image:
            return np.asarray(image.convert("RGB"), dtype=np.int16)

    actual, absent, clear, empty = map(pixels, ("", "-without", "-clear", "-neither"))
    if len({im.shape for im in (actual, absent, clear, empty)}) != 1:
        raise ValueError("Viewport changed during capture")
    expected = np.max(abs(clear - empty), axis=2) > delta
    rendered = np.max(abs(actual - absent), axis=2) > delta
    total = int(expected.sum())
    shown = int((expected & rendered).sum())
    return dict(frame=frame.name, delta=delta, expected=total, visible=shown,
                fraction=shown / total if total else None)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("frames", type=Path, nargs="+")
    parser.add_argument("--delta", type=int, required=True)
    parser.add_argument("--minimum", type=float, required=True)
    args = parser.parse_args()
    if not 0 <= args.delta < 255 or not 0 < args.minimum <= 1:
        parser.error("Use delta 0..254 and minimum in (0,1]")
    failed = False
    for frame in args.frames:
        result = visibility(frame, args.delta)
        result["review"] = result["fraction"] is None or result["fraction"] < args.minimum
        failed |= result["review"]
        print(json.dumps(result))
    raise SystemExit(int(failed))
