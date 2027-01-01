"""Grade first-action choices from synthetic local-mlx captures without executing them."""
import json
import re
import sys
from pathlib import Path

from handoff_replay import check_call


def grade(capture, case):
    if capture["query"] != case["query"]:
        raise ValueError("wrong prompt")
    text = capture["text"]
    blocks = re.findall(r"<tool_call>(.*?)</tool_call>", text, re.S)
    if len(blocks) != text.count("<tool_call") or len(blocks) != text.count("</tool_call"):
        return False
    if "answers" in case:
        return not blocks and text.strip() in case["answers"]
    if len(blocks) != 1:
        return False
    try:
        call = json.loads(blocks[0])
        args = call["arguments"]
        if not isinstance(args, dict) or call["name"] != case["name"]:
            return False
        if "alternatives" in case:
            normalized = dict(name=call["name"], arguments=json.dumps(args))
            return any(check_call([normalized], dict(name=case["name"], arguments=expected))
                       for expected in case["alternatives"])
        return any(all(args.get(k) == v for k, v in fields.items()) for fields in case["routes"])
    except (KeyError, ValueError, TypeError):
        return False


def audit(cases, records):
    by_query = {case["query"]: case for case in cases}
    if len(cases) != len(by_query) or len({c["id"] for c in cases}) != len(cases):
        raise ValueError("duplicate case")
    result = {}
    for capture in records:
        if capture["query"] not in by_query:
            raise ValueError("unrecognized prompt")
        case = by_query[capture["query"]]
        if case["id"] in result:
            raise ValueError("duplicate capture")
        result[case["id"]] = grade(capture, case)
    if len(result) != len(cases):
        raise ValueError("incomplete batch")
    return result


if __name__ == "__main__":
    def load(path):
        return json.loads(Path(path).read_text(encoding="utf-8"))
    result = audit(load(Path(__file__).with_name("intent_cases.json")), map(load, sys.argv[1:]))
    print(json.dumps(dict(first_action=result, delivery=None)))
    raise SystemExit(0 if all(result.values()) else 1)
