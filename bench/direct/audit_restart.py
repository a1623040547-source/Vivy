"""Compare two independent Android UI dumps and package identity for a lab update."""
import argparse
import re
import xml.etree.ElementTree as ET
from pathlib import Path


def labels(path):
    return [node.get("text") for node in ET.parse(path).iter("node")
            if node.get("class") == "android.widget.TextView" and node.get("text")]


def identity(path):
    fields = {}
    for line in path.read_text().splitlines():
        match = re.fullmatch(r"\s*(appId|versionCode|firstInstallTime)=(.*)", line)
        if not match or match[1] in fields:
            raise ValueError(f"invalid package identity row {line}")
        fields[match[1]] = match[2]
    if not fields.get("appId") or not fields.get("firstInstallTime"):
        raise ValueError("incomplete package identity")
    return int(fields["versionCode"].split()[0]), fields["appId"], fields["firstInstallTime"]


def check(root, version, job, prior_screen, slot=None, color=False):
    if slot is None:
        slot = str(job) if job else ""
    suffix = "-" + slot if slot else ""
    ui = root / ("ui" + slot)
    before = identity(root / f"before{version}{suffix}")
    after = identity(root / f"after{version}{suffix}")
    if before[0]+1 != version or after != (version, *before[1:]):
        raise ValueError("inconsistent identity or version")
    restart = labels(ui / f"restart{version}.xml")
    fresh = labels(ui / f"new{version}.xml")
    value = (root / f"value{job}").read_text()
    if color:
        from PIL import Image, ImageColor
        rgb = ImageColor.getrgb(value)
        def count(image):
            with Image.open(image) as screenshot:
                return sum(px[:3] == rgb for px in screenshot.getdata())
        old = count(prior_screen.with_suffix(".png"))
        new = count(ui / f"new{version}.png")
        print(value, "prior pixels", old, "new pixels", new)
        if new-old < 10000:
            raise ValueError("expected background color absent")
    elif fresh.count(value) != 1 or (root / f"goal{job}").read_text() in fresh:
        raise ValueError("incorrect fresh chat")
    # Compare the prior visible conversation, excluding labels for the changed UI.
    prior = labels(prior_screen)
    retained = set(restart).intersection(prior) - set(fresh)
    if not any(len(label) >= 20 for label in retained):
        raise ValueError("no prior conversation evidence")
    print(root.name, job, after[0], "identity stable, fresh value visible, prior content retained")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("root", type=Path)
    parser.add_argument("version", type=int)
    parser.add_argument("job", type=int)
    parser.add_argument("prior", type=Path)
    parser.add_argument("--slot")
    parser.add_argument("--color", action="store_true")
    opts = parser.parse_args()
    check(opts.root, opts.version, opts.job, opts.prior, opts.slot, opts.color)
