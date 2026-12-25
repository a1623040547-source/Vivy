"""Inspect raw local completions and tool schemas in an isolated synthetic run."""
from pathlib import Path
import argparse
import json
import re


def inspect(path):
    request = json.loads(path.read_text())
    tools = {t["function"]["name"]: t["function"] for t in request.get("tools", [])}
    if "export_apk" not in tools:
        return
    reply = json.loads(path.with_suffix(".res").read_text())["choices"][0]["message"]
    calls = reply.get("tool_calls", [])
    raw = path.with_suffix(".raw").read_text()
    if not calls:
        if reply.get("content") != raw:
            raise ValueError("unexpected final text transformation")
        return
    encoded = [json.loads(row) for row in re.findall(r"<tool_call>(.*?)</tool_call>", raw, re.S)]
    delivered = [{"name": c["function"]["name"], "arguments": json.loads(c["function"]["arguments"])}
                 for c in calls]
    if encoded != delivered:
        raise ValueError(f"provider call mismatch at {path.stem}")
    for call in delivered:
        if call["name"] != "export_apk":
            continue
        schema = tools["export_apk"]["parameters"]["properties"]["expected"]
        fields = schema.get("properties", {})
        if any(set(field) != {"type"} for field in fields.values()):
            raise ValueError("unexpected constraints or prefilled values")
        expected = call["arguments"].get("expected")
        latest = None
        for item in request["messages"]:
            if item["role"] != "tool":
                continue
            observation = json.loads(item["content"])
            for source in ("evidence", "validation"):
                if source in observation and "changedPreviewSettings" in observation[source]:
                    latest = observation[source]["changedPreviewSettings"]
        print(path.stem, "fields", sorted(fields), "generated before transport", expected, "observed", latest,
              "exact visual match", bool(latest) and latest == expected)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("trace", type=Path)
    args = parser.parse_args()
    for item in sorted(args.trace.glob("*.req")):
        inspect(item)
