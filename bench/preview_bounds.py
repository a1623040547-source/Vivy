"""Check a synthetic preview's known background against vertical bounds in an Android recording."""
import argparse
import json
import re

import cv2
import numpy as np


def check(path, rgb, top, bottom, tolerance):
    video = cv2.VideoCapture(path)
    evidence = []
    frames = matched = 0
    try:
        while True:
            ok, image = video.read()
            if not ok:
                break
            h, w = image.shape[:2]
            stripe = image[:, w // 3:2 * w // 3].astype(np.int16)
            near = np.abs(stripe - rgb[::-1]).max(axis=2) <= tolerance
            rows = np.flatnonzero(near.mean(axis=1) > 0.6)
            if len(rows) >= h * 0.05:
                matched += 1
                if rows[0] < h * top or rows[-1] >= h * bottom:
                    evidence.append(dict(frame=frames, ms=round(video.get(cv2.CAP_PROP_POS_MSEC)),
                                         first=int(rows[0]), last=int(rows[-1])))
            frames += 1
    finally:
        video.release()
    return dict(frames=frames, matching=matched, overflow=evidence,
                passed=matched >= 2 and not evidence)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recording")
    parser.add_argument("rgb", help="Six-digit synthetic background color")
    parser.add_argument("top", type=float, help="Minimum top inset as a fraction of recording height")
    parser.add_argument("bottom", type=float, help="Exclusive bottom bound as a fraction of recording height")
    parser.add_argument("--tolerance", type=int, default=9)
    args = parser.parse_args()
    if not re.fullmatch("[0-9a-fA-F]{6}", args.rgb) or not 0 <= args.top < args.bottom <= 1 or not 0 <= args.tolerance < 64:
        parser.error("Invalid color, bounds or tolerance")
    result = check(args.recording, list(bytes.fromhex(args.rgb)), args.top, args.bottom, args.tolerance)
    print(json.dumps(result))
    raise SystemExit(0 if result["passed"] else 1)
