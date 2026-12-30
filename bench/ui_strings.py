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

# A missing counter argument otherwise surfaces only when a completed trial is opened.
connection = (res.parent / "Connections.kt").read_text()
refs = set(re.findall(r"R\.string\.(vi_connection_\w+)", connection))
owned = {key for key in default if key.startswith("vi_connection_")}
if refs != owned:
    raise ValueError(f"Connection key mismatch: {sorted(refs ^ owned)}")
for key in owned:
    args = default[key]
    if not args:
        continue
    positions = {int(value[1:value.index("$")]) for value in args}
    if positions != set(range(1, len(positions) + 1)):
        raise ValueError(f"{key}: use contiguous numbered arguments")
    for use in re.finditer(r"R\.string\." + key + r"\b([^\n]*)", connection):
        # Current argument expressions are names, property accesses or no-arg getters.
        tail = use[1].replace("()", "").partition(")")[0]
        if tail.count(",") != len(positions):
            raise ValueError(f"{key}: check format arguments in {use[0]}")
print("Connection", len(refs), "resources checked")
