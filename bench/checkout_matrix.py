"""Project private synthetic captures using the compiled production tool selector."""
import argparse
import json
from pathlib import Path
import subprocess


def overlay(original, patch):
    if not isinstance(patch, dict):
        return patch
    if not isinstance(original, dict):
        original = {}
    keys = list(original) + sorted(patch.keys() - original.keys())
    return {k: overlay(original.get(k), patch[k]) for k in keys if k in patch}


def project(path, mode, classpath):
    packet = json.loads(path.read_text())
    original = {t["function"]["name"]: t for t in packet["tools"]}
    if len(original) != len(packet["tools"]):
        raise ValueError("Duplicate tools")
    if mode == "minimal":
        if not {"core_info", "attachment_read"} <= original.keys():
            raise ValueError("Absent discovery or attachment tool")
        menu = [original[k]["function"] for k in original if k in ("attachment_read", "core_info")]
    else:
        menu = json.loads(subprocess.check_output(
            ["java", "-cp", classpath, "app.vivy.android.CheckoutReplay", mode, str(path)]))
    packet["tools"] = [overlay(original[t["name"]], dict(type="function", function=t)) for t in menu]
    return packet


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("capture", type=Path)
    parser.add_argument("classpath", help="ProviderTest classes with CheckoutReplay and org.json")
    parser.add_argument("directory", type=Path, help="New private output directory, outside the checkout")
    parser.add_argument("modes", nargs="+", choices=("room", "checkout", "transfer", "minimal"))
    args = parser.parse_args()
    checkout = Path(__file__).resolve().parents[1]
    if args.directory.resolve().is_relative_to(checkout):
        parser.error("Keep captures outside the checkout")
    args.directory.mkdir(mode=0o700)
    for name in args.modes:
        data = project(args.capture, name, args.classpath)
        (args.directory / (name + ".json")).write_text(json.dumps(data))
        print(name, len(data["tools"]))
