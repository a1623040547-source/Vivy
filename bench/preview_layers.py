"""Measure local screenshot evidence for a designated interaction layer.

Supply a settled frame and three same-size captures from the same state.
Use opacity:0 to hide the subject (-without), occluder (-clear) or both
(-neither). Pause animation and keep layout fixed. A failed check needs
visual review. It cannot tell intentional masking from a layout defect.
"""
import argparse
import hashlib
import subprocess
import sys
import json
from pathlib import Path

import numpy as np
from PIL import Image


def visibility(frame, delta, verify_restore=False):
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
    result = dict(frame=frame.name, delta=delta, expected=total, visible=shown,
                  fraction=shown / total if total else None)
    if verify_restore:
        drift = np.max(abs(actual - pixels('-restored')), axis=2) > delta
        result.update(stable=not drift.any(), drift_pixels=int(drift.sum()))
    return result


def capture(args):
    destination = args.output.resolve()
    destination.mkdir(mode=0o700, parents=True, exist_ok=False)
    data = args.html.read_bytes()
    settings = dict(selectors={key: vars(args)[key] for key in ('target', 'subject', 'occluder', 'after')},
                    views=args.viewport or [(320, 430), (367, 657), (640, 288)], settle=args.settle)
    settings['actions'] = [dict(target=t,after=a) for t,a in (args.action or [(args.target,args.after)])]
    process = subprocess.run(['node', str(Path(__file__).with_name('preview_capture.cjs').resolve())],
                             cwd=destination, check=True, capture_output=True, timeout=90,
                             input=json.dumps(dict(settings, html=data.decode(), minTarget=args.min_target)).encode())
    report = json.loads(process.stdout)
    report.update(visual_review_required=True, source_sha256=hashlib.sha256(data).hexdigest(),
                  settings=settings, minimum=args.minimum, min_target=args.min_target)
    for row in report['screens']:
        row.update(visibility(destination / row['frame'], args.delta, verify_restore=True))
        prefix = row['frame'].removesuffix('-tap.png')
        def crop(name):
            with Image.open(destination / (prefix + '-' + name + '.png')) as im:
                return np.asarray(im.convert('RGB'), dtype=np.int16)
        first, masked, restored = map(crop, ('start','masked','restored'))
        box = row['box']
        row['paint_pixels'] = 0
        if box:
            x,y,w,h = (box[k] for k in ('x','y','width','height'))
            region = np.s_[max(0,int(y)):max(0,int(y+h)),max(0,int(x)):max(0,int(x+w))]
            def diff(image):
                return np.max(abs(first[region] - image[region]), axis=2) > 12
            row['paint_pixels'] = int((diff(masked) & ~diff(restored)).sum())
        row['review'] = (bool(row['omitted']) or not row['paint_pixels'] or
                         any(c['gap'] is not None or not c['expected'] or min(c['spans']) < args.min_target for c in row['controls']) or
                         row['fraction'] is None or row['fraction'] < args.minimum or
                         not row['changed'] or not row['stable'] or bool(row['blocked'] or row['errors']) or
                         any(not all(c['hits']) or not c['enabled'] or not c['visible'] or
                             min(c['size']) < args.min_target for c in row['controls']))
    code = int(any(row['review'] for row in report['screens']))
    if args.surface_check:
        script, contract, captures = args.surface_check
        result = subprocess.run([sys.executable, str(script), str(contract), str(captures)],
                                capture_output=True, timeout=30)
        report['android'] = json.loads(result.stdout)
        code = max(code, result.returncode if result.returncode in (0, 1) else 2)
    report['sha256'] = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in destination.glob('*.png')}
    (destination / 'result.json').write_text(json.dumps(report, indent=2))
    for row in report['screens']:
        print(json.dumps({k: v for k, v in row.items() if k != 'controls'}))
    print(json.dumps(dict(result=str(destination / 'result.json'), android=bool(args.surface_check),
                          visual_review_required=True, exit=code)))
    return code


def viewport(value):
    w, h = map(int, value.split('x'))
    if not (120 <= w <= 2048 and 120 <= h <= 2048):
        raise ValueError(value)
    return w, h


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("frames", type=Path, nargs="*")
    parser.add_argument("--delta", type=int, required=True)
    parser.add_argument("--minimum", type=float, required=True)
    parser.add_argument('--html', type=Path, help='Trusted synthetic interactive HTML')
    parser.add_argument('--output', type=Path, help='New private capture directory')
    for name in ('target', 'subject', 'occluder', 'after'):
        parser.add_argument('--' + name, help='CSS selector')
    parser.add_argument('--action', nargs=2, action='append', metavar=('TARGET','AFTER'),
                        help='Distinct action and expected state, repeat for each variant in --target')
    parser.add_argument('--viewport', action='append', type=viewport, help='WIDTHxHEIGHT')
    parser.add_argument('--min-target', type=float, default=44, help='Screen pixels at device scale 1')
    parser.add_argument('--settle', type=int, default=800, help='Milliseconds after the selected state appears (floor 400)')
    parser.add_argument('--surface-check', type=Path, nargs=3, metavar=('SCRIPT', 'CONTRACT', 'CAPTURES'),
                        help='Also run the existing Android design check on real captures')
    args = parser.parse_args()
    if not 0 <= args.delta < 255 or not 0 < args.minimum <= 1:
        parser.error("Use delta 0..254 and minimum in (0,1]")
    if args.html:
        if args.frames or not all((args.output, args.target, args.subject, args.occluder, args.after or args.action)):
            parser.error('HTML mode requires --output, --target, --subject, --occluder and --after or --action without frames')
        if not (0 < args.min_target <= 2048 and 0 <= args.settle <= 10000):
            parser.error('Invalid target size or settle time')
        if args.viewport and len(set(args.viewport)) != len(args.viewport):
            parser.error('Duplicate viewport')
        try:
            raise SystemExit(capture(args))
        except (OSError, ValueError, subprocess.SubprocessError) as error:
            parser.error('Capture failed. Check dependencies, selectors and input files: ' + type(error).__name__)
    if not args.frames or args.surface_check:
        parser.error('Supply PNG frames or use --html for combined review')
    failed = False
    for frame in args.frames:
        result = visibility(frame, args.delta)
        result["review"] = result["fraction"] is None or result["fraction"] < args.minimum
        failed |= result["review"]
        print(json.dumps(result))
    raise SystemExit(int(failed))
