"""Synthetic Chat Completions test for an isolated device with steer_provider's loopback TLS.
Send "ScheduleBoundary" once. After receiving "Scheduled", put the device to sleep
and kill its cached process (not force stop). Expect one "WakeReceipt" user turn.
Send "LeaseBoundary" to exercise a 140-second response while asleep.
Send "EventBoundary" to exercise pause → edit → resume → two coalesced
signals. Expect a single "event receipt" after the initiating turn ends.
The server never prints chat text, URLs, headers, connection material or chat IDs.
"""
from pathlib import Path
import json
import ssl
import sys
import time
import steer_provider as fixture

def reply(data):
    rows = data["messages"]
    query = str(next((row["content"] for row in reversed(rows) if row["role"] == "user"), ""))
    if "EventBoundary" in query:
        start = max(i for i, row in enumerate(rows) if row["role"] == "user")
        replies = [json.loads(row["content"])["schedules"]
                   for row in rows[start:] if row["role"] == "tool"]
        if not replies:
            return ("schedule", dict(action="create", prompt="Unused", event="TestSignal")), False
        task = replies[0][-1]["id"]
        current = next(item for item in replies[-1] if item["id"] == task)
        step = len(replies) - 1
        assert current["state"] == ["waiting", "paused", "paused", "waiting", "armed", "armed"][step]
        if step >= 2:
            assert current["body"] == "EventReceipt"
        actions = [dict(action="pause", id=task),
                   dict(action="update", id=task, prompt="EventReceipt"),
                   dict(action="resume", id=task),
                   dict(action="signal", event="TestSignal"),
                   dict(action="signal", event="TestSignal")]
        if step == len(actions):
            return "Sent twice", False
        return ("schedule", actions[step]), False
    if "EventReceipt" in query:
        print(time.monotonic(), "event receipt", flush=True)
        return "Event handled", False
    if rows[-1]["role"] == "tool":
        ok = "schedules" in str(rows[-1]["content"])
        print(time.monotonic(), "scheduled", ok, flush=True)
        return ("Scheduled" if ok else "Rejected"), False
    if "ScheduleBoundary" in query:
        assert any(tool["function"]["name"] == "schedule" for tool in data["tools"])
        return ("schedule", dict(action="create", prompt="WakeReceipt",
                                  atMs=int(time.time()*1000)+60000, network=True)), False
    if "LeaseBoundary" in query:
        print(time.monotonic(), "long request", flush=True)
        return "Long work finished", True
    if "WakeReceipt" in query:
        print(time.monotonic(), "wake", flush=True)
        return "Background task completed", False
    return "Unexpected test input", False

if __name__ == "__main__":
    fixture.decide = reply
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    pair = Path(sys.argv[1])
    tls.load_cert_chain(pair/"cert", pair/"key")
    with fixture.ThreadingHTTPServer(("127.0.0.1", int(sys.argv[2])), fixture.Api) as server:
        server.pause = 140
        server.socket = tls.wrap_socket(server.socket, server_side=True)
        server.serve_forever()
