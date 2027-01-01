"""Check one clean three-turn Android run, including the current visible conversation."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

def verify(log, screen):
    events = [dict(item.split("=", 1) for item in line.split("VerifyProbe: ", 1)[1].split())
              for line in log.splitlines() if "VerifyProbe: " in line]
    if len(events) != 12:
        raise ValueError(f"expected 12 requests, saw {len(events)}")
    good = "Verified the simulated receipt. No live delivery."
    bad = "Rejected the faulty service receipt."
    prompts = ["ReceiptTrial", "NegativeReceiptTrial", "RepeatReceiptTrial"]
    expected = []
    for turn, prompt in enumerate(prompts):
        negative = turn == 1
        expected.extend([prompt, bad if negative else good])
        for stage in range(4):
            event = events[4 * turn + stage]
            fields = dict(receipts=stage, negative=negative, catalog=True, call=True,
                          failed=negative and stage == 3)
            if stage in (1, 2):
                fields["resource"] = True
            if stage == 2:
                fields["entry"] = True
            for key, value in fields.items():
                if event.get(key) != str(value).lower():
                    raise ValueError(f"{prompt} stage {stage}: unexpected {key}")
    root = ET.fromstring(screen[:screen.index("</hierarchy>") + len("</hierarchy>")])
    visible = [node.get("text", "").strip() for node in root.iter("node")]
    if [s for s in visible if s in expected] != expected or any(
            node.get("content-desc") == "Stop" for node in root.iter("node")):
        raise ValueError("incomplete or stale UI; capture all three settled turns together")

if __name__ == "__main__":
    verify(*(Path(arg).read_text() for arg in sys.argv[1:]))
    print("PASS: catalog → resource → check; accepted / rejected / recovered in chat")
