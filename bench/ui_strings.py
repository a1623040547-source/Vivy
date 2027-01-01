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
chinese = entries(res / "values-zh")
for folder in sorted(res.glob("values-*")):
    localized = entries(folder)
    for key, arguments in localized.items():
        if default.get(key) != arguments:
            raise ValueError(f"{folder}: {key} has no default or different arguments")
    print(folder.name, len(localized), "overrides,", len(default.keys() - localized.keys()), "defaults")

# Check references outside the fully migrated surfaces too. A translated key
# alone does not supply the default used on other devices.
def check_host_keys(root, keys):
    reference = re.compile(r"\bR\.string\.(vi_\w+)")
    count = 0
    for path in root.rglob("*"):
        if path.suffix not in {".java", ".kt"}:
            continue
        refs = set(reference.findall(path.read_text()))
        missing = refs - keys
        if missing:
            raise ValueError(f"{path}: missing default string {sorted(missing)}")
        count += 1
    return count


print("host source files checked:", check_host_keys(res.parents[1], default.keys()))

# Resource owners with complete UI inventories. Keep names independent of the English copy.
owners = {
    "document": ["DocumentReader"],
    "connection": ["Connections"],
    "workspace": ["WorkspacePanel", "SessionMenu", "../environment/SharedSpace.java"],
    "schedule": ["SchedulePanel", "../features/ConversationUI"],
    "activity": ["../features/ActivityTimeline"],
    "turn": ["../features/TurnActions"],
    "question": ["../features/InlineQuestion"],
    "widget": ["TaskWidget"],
    "sidebar": ["SessionMenu", "ChatDirectory", "SidebarShortcuts"],
    "peer": ["PeerTransfer", "PeerNearby"],
}
for owner, screens in owners.items():
    code = "\n".join((res.parent / (screen if screen.endswith(".java") else screen + ".kt")).read_text() for screen in screens)
    prefix = f"vi_{owner}_"
    refs = set(re.findall(r"R\.string\.(" + prefix + r"\w+)", code))
    owned = {key for key in default if key.startswith(prefix)}
    if owner in {"document", "activity", "turn", "question", "widget", "sidebar"}:
        missing = owned - chinese.keys()
        if missing:
            raise ValueError(f"{owner}: lost Chinese copy {sorted(missing)}")
        if re.search(r'\bt\(".*?",\s*"|if\s*\(zh\)\s*"[\u4e00-\u9fff]', code):
            raise ValueError(f"{owner}: resolve bilingual labels from Android resources")
    if owner == "sidebar" and re.search(
        r'"[^"\n]*[\u4e00-\u9fff]|\b(?:message|Text)\(\s*(?:if\s*\([^()]*\)\s*)?"[A-Za-z]', code
    ):
        raise ValueError("sidebar: inline translation bypasses resource fallback")
    if refs != owned:
        raise ValueError(f"{owner} key mismatch: {sorted(refs ^ owned)}")
    for key in owned:
        args = default[key]
        if not args:
            continue
        positions = {int(value[1:value.index("$")]) for value in args}
        if positions != set(range(1, len(positions) + 1)):
            raise ValueError(f"{key}: use contiguous numbered arguments")
        for use in re.finditer(r"getString\(R\.string\." + key + r"\b([^\n]*)", code):
            # These surfaces pass names and simple calls on a single line.
            tail = re.sub(r"\([^()]*\)", "", use[1]).partition(")")[0]
            if tail.count(",") != len(positions):
                raise ValueError(f"{key}: check format arguments in {use[0]}")
    print(owner, len(refs), "resources checked")
