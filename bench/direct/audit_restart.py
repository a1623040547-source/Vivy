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


def check(root, version, job, prior_screen):
    suffix = "-1" if job else ""
    ui = root / ("ui1" if job else "ui")
    before = identity(root / f"before{version}{suffix}")
    after = identity(root / f"after{version}{suffix}")
    if before[0]+1 != version or after != (version, *before[1:]):
        raise ValueError("inconsistent identity or version")
    restart = labels(ui / f"restart{version}.xml")
    fresh = labels(ui / f"new{version}.xml")
    value = (root / f"value{job}").read_text()
    if fresh.count(value) != 1 or (root / f"goal{job}").read_text() in fresh:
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
    parser.add_argument("job", type=int, choices=[0, 1])
    parser.add_argument("prior", type=Path)
    opts = parser.parse_args()
    check(opts.root, opts.version, opts.job, opts.prior)
