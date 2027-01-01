"""Offline comparison of private synthetic Chat Completions captures. Never run a tool."""
import argparse
import json
import os
from pathlib import Path
import runpy
import time

os.environ.update(HF_HUB_OFFLINE="1", HF_HUB_DISABLE_IMPLICIT_TOKEN="1")


def check_call(calls, expected):
    if len(calls) != 1:
        return False
    actual = calls[0]
    if actual.get("name") != expected["name"]:
        return False
    args = json.loads(actual["arguments"])
    required = expected["arguments"]
    if (expected["name"] == "attachment_read" and required.get("mode") == "text"
            and "offset" not in required and isinstance(args, dict)
            and type(args.get("offset")) is int and args["offset"] == 0):
        args.pop("offset")
    return isinstance(args, dict) and args == required


def replay(weights, captures, reuse, expected):
    from mlx_lm.models.cache import make_prompt_cache, trim_prompt_cache

    api = runpy.run_path(str(Path(__file__).with_name("local-mlx.py")))
    model, tok = api["load"](str(weights))
    cache = make_prompt_cache(model)
    passed = True
    previous = []
    for source in captures:
        data = json.loads(source.read_text())
        for msg in data["messages"]:
            if msg.get("content") is None:
                msg["content"] = ""
            for call in msg.get("tool_calls", []):
                fn = call["function"]
                if isinstance(fn["arguments"], str):
                    fn["arguments"] = json.loads(fn["arguments"])
        prompt = tok.apply_chat_template(data["messages"], tools=data.get("tools") or None,
                                         tokenize=False, add_generation_prompt=True,
                                         enable_thinking=False)
        tokens = tok.encode(prompt, add_special_tokens=False)
        shared = 0
        if reuse:
            for a, b in zip(previous, tokens[:-1]):
                if a != b:
                    break
                shared += 1
        discard = cache[0].offset - shared
        if not shared or trim_prompt_cache(cache, discard) != discard:
            cache = make_prompt_cache(model)
            shared = 0
        start = time.monotonic()
        answer = api["generate"](model, tok, tokens[shared:], prompt_cache=cache,
                                 prefill_step_size=512, max_tokens=320, sampler=api["make_sampler"](temp=0))
        elapsed = time.monotonic() - start
        msg = api["completion"](answer)["choices"][0]["message"]
        calls = [c["function"] for c in msg.get("tool_calls", [])]
        matched = check_call(calls, expected)
        passed &= matched is not False
        print(json.dumps(dict(matched=matched, case=source.stem, seconds=round(elapsed, 3),
                              input=len(tokens), reused=shared, output=len(tok.encode(answer)),
                              tools=[c["name"] for c in calls])), flush=True)
        previous = tokens
    return passed


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("weights", type=Path)
    parser.add_argument("captures", type=Path, nargs="+")
    parser.add_argument("--cold", action="store_true")
    parser.add_argument("--expect", type=Path, required=True,
                        help="Private JSON with name and required argument values. Fail on any mismatch.")
    args = parser.parse_args()
    expected = json.loads(args.expect.read_text())
    raise SystemExit(0 if replay(args.weights, args.captures, not args.cold, expected) else 1)
