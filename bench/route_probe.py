"""Optional offline benchmark. With mlx-lm installed, set VIVY_LOCAL_ROUTE_MODEL
to one absolute local Qwen3 directory when running bench/protocol.sh. Run the same
cases once per model. Generation times exclude model load and JVM execution.
Only stdout receives results. No model output is executed as code.
"""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

os.environ.update(HF_HUB_OFFLINE="1", HF_HUB_DISABLE_IMPLICIT_TOKEN="1",
                  HF_HUB_DISABLE_TELEMETRY="1", TRANSFORMERS_OFFLINE="1")


def bridge(task, proposal=None):
    cmd = ["java", "app.vivy.android.RouteProbe", task]
    if proposal is not None:
        cmd.append("step")
    return json.loads(subprocess.check_output(cmd, input=json.dumps(proposal), text=True))


def parse(text):
    blocks = re.findall(r"<tool_call>(.*?)</tool_call>", text, re.S)
    if len(blocks) == 1 and text.count("<tool_call>") == 1:
        try:
            call = json.loads(blocks[0])
            if isinstance(call, dict) and isinstance(call.get("arguments"), dict):
                return call
        except ValueError:
            pass
    return None


def main(directory):
    folder = Path(directory).resolve(strict=True)
    config = json.loads((folder / "config.json").read_text())
    assert config["model_type"] == "qwen3" and (folder / "model.safetensors").is_file()
    from metal_lease import acquire
    lease = acquire()
    from mlx_lm import generate, load
    from mlx_lm.sample_utils import make_sampler
    model, tok = load(str(folder))

    def infer(request):
        for message in request["messages"]:
            if message.get("content") is None:
                message["content"] = ""
            for call in message.get("tool_calls", []):
                fn = call["function"]
                if isinstance(fn["arguments"], str):
                    fn["arguments"] = json.loads(fn["arguments"])
        prompt = tok.apply_chat_template(request["messages"], tools=request["tools"],
                                         tokenize=False, add_generation_prompt=True, enable_thinking=False)
        started = time.monotonic()
        answer = generate(model, tok, prompt, max_tokens=192, sampler=make_sampler(temp=0))
        return dict(text=answer.strip(), ms=round(1000 * (time.monotonic() - started)),
                    inputs=len(tok.encode(prompt)), outputs=len(tok.encode(answer)))

    version = json.loads(Path("application/skills/git/skill.json").read_text())["version"]
    for task, expected in [("git", version), ("routine", "ink-check")]:
        first = infer(bridge(task))
        proposal = parse(first["text"])
        result = bridge(task, proposal) if proposal else {}
        followup = infer(result.pop("next")) if "next" in result else None
        final = (followup or first)["text"]
        print(json.dumps(dict(task=task, width=config["hidden_size"], first=first, followup=followup,
                              selected=result.get("selected", False), receipt=result.get("receipt", False),
                              rejected=result.get("rejected"), exact=final == expected,
                              complete=result.get("receipt", False) and final == expected)), flush=True)


if __name__ == "__main__":
    main(sys.argv[1])
