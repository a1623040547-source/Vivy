"""MLX inference for the isolated UI fixture. No network provider or saved prompts."""
import json
import os
from pathlib import Path
import re
import runpy
import socketserver
import struct
import sys
import time
import uuid

os.environ["HF_HUB_OFFLINE"] = "1"
os.environ["HF_HUB_DISABLE_IMPLICIT_TOKEN"] = "1"
from mlx_lm import generate, load as _load
from mlx_lm.sample_utils import make_sampler


_lease = None


def load(*args, **kwargs):
    global _lease
    if _lease is None:
        _lease = runpy.run_path(str(Path(__file__).with_name("metal_lease.py")))["acquire"]()
    return _load(*args, **kwargs)


def completion(text):
    calls = []
    for part in re.findall(r"<tool_call>(.*?)</tool_call>", text, re.S):
        try:
            data = json.loads(part)
            arguments = json.dumps(data["arguments"])
            calls.append({"id": uuid.uuid4().hex, "type": "function",
                          "function": {"name": data["name"], "arguments": arguments}})
        except (ValueError, KeyError, TypeError):
            # Leave an unparseable generation visible to the normal codec.
            break
    message = {"role": "assistant", "content": None if calls else text}
    if calls:
        message["tool_calls"] = calls
    return {"choices": [{"message": message, "finish_reason": "tool_calls" if calls else "stop"}]}


class Exchange(socketserver.StreamRequestHandler):
    def handle(self):
        self.connection.settimeout(120)
        size, = struct.unpack(">I", self.rfile.read(4))
        if not 0 < size <= 1_000_000:
            return
        payload = json.loads(self.rfile.read(size))
        messages = payload["messages"]
        for message in messages:
            # Chat Completions permits null content on a tool-only turn.
            if message.get("content") is None:
                message["content"] = ""
            if message["role"] == "tool":
                try:
                    result = json.loads(message["content"])
                    keys = ("saved", "compiled", "error", "passed", "changes", "source", "files", "matches")
                    print("receipt", [k for k in keys if isinstance(result,dict) and k in result], flush=True)
                except ValueError:
                    print("non-object receipt", flush=True)
            for call in message.get("tool_calls", []):
                fn = call["function"]
                if isinstance(fn["arguments"], str):
                    fn["arguments"] = json.loads(fn["arguments"])
        prompt = tokenizer.apply_chat_template(messages, tools=payload.get("tools"),
                                               tokenize=False, add_generation_prompt=True,
                                               enable_thinking=False)
        started = time.monotonic()
        result = generate(model, tokenizer, prompt, max_tokens=512, sampler=make_sampler(temp=0))
        response = completion(result)
        choice = response["choices"][0]
        print(json.dumps(dict(input=len(tokenizer.encode(prompt)), output=len(tokenizer.encode(result)),
                              finish=choice["finish_reason"], seconds=round(time.monotonic()-started, 2))),
              flush=True)
        data = json.dumps(response).encode()
        self.wfile.write(struct.pack(">I", len(data)) + data)


class Local(socketserver.TCPServer):
    allow_reuse_address = True

    def handle_error(self, request, client_address):
        print("Exchange failed", type(sys.exc_info()[1]).__name__, flush=True)


if __name__ == "__main__":
    weights = Path(sys.argv[1]).resolve(strict=True)
    if not weights.is_dir():
        raise SystemExit("Provide a local MLX model directory")
    model, tokenizer = load(str(weights))
    with Local(("127.0.0.1", 38468), Exchange) as server:
        print("ready", flush=True)
        server.serve_forever()
