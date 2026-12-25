"""Offline only. Cross-check synthetic Chat Completions traces and Android UI dumps."""
import hashlib
import json
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()


def check(request, screen, prior=None):
    body = json.loads(request.read_text())
    rows = body["messages"]
    assert rows[-1]["role"] == "user"
    if prior:
        assert [m["role"] for m in rows[-3:]] == ["user", "assistant", "user"]
        assert [m["content"] for m in rows[-3:-1]] == list(prior)
    question = rows[-1]["content"]
    reply = json.loads(request.with_suffix(".res").read_text())["choices"][0]
    assert reply["finish_reason"] == "stop" and not reply["message"].get("tool_calls")
    text = reply["message"]["content"]
    if text.startswith("{"):
        action = json.loads(text)
        assert action["op"] in ("answer", "chat")
        text = action["text"]
    labels = [n.get("text") for n in ET.parse(screen).iter("node")]
    assert labels[labels.index(question)+1:].count(text) == 1
    print(screen.name, [(m["role"], len(m["content"])) for m in rows],
          "question_occurrences", sum(m["content"].count(question) for m in rows),
          "answer_sha256", digest(text))
    return question, text


if __name__ == "__main__":
    first, second, screen1, screen2 = map(Path, sys.argv[1:])
    initial = check(first, screen1)
    follow = check(second, screen2, initial)
    if initial[1] == follow[1]:
        raise SystemExit("Repeated answer")
    print("Turn correspondence verified. Review reply meaning separately.")
