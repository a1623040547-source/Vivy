"""Check host UI resource fallback and positional arguments without a device."""
from collections import Counter
from pathlib import Path
import re
import xml.etree.ElementTree as ET

res = Path(__file__).resolve().parents[1] / "android/app/res"


def entries(folder):
    values = {}
    for path in folder.glob("*.xml"):
        for node in ET.parse(path).iterfind("string"):
            key = node.attrib["name"]
            if key in values:
                raise ValueError(f"{path}: duplicate {key}")
            text = "".join(node.itertext())
            values[key] = Counter(re.findall(r"%(?:[1-9]\d*\$)?[a-zA-Z]", text.replace("%%", "")))
    return values


default = entries(res / "values")
for folder in sorted(res.glob("values-*")):
    localized = entries(folder)
    for key, arguments in localized.items():
        if default.get(key) != arguments:
            raise ValueError(f"{folder}: {key} has no default or different arguments")
    print(folder.name, len(localized), "overrides,", len(default.keys() - localized.keys()), "defaults")
