"""Synthetic Chat Completions test for an isolated device with steer_provider's loopback TLS.
Send "ScheduleBoundary" once. After receiving "Scheduled", put the device to sleep
and kill its cached process (not force stop). Expect one "WakeReceipt" user turn.
Send "LeaseBoundary" to exercise a 140-second response while asleep.
The server never prints chat text, URLs, headers, connection material or chat IDs.
"""
from pathlib import Path
import ssl
import sys
import time
import steer_provider as fixture

def reply(data):
    rows = data["messages"]
    if rows[-1]["role"] == "tool":
        ok = "schedules" in str(rows[-1]["content"])
        print(time.monotonic(), "scheduled", ok, flush=True)
        return ("Scheduled" if ok else "Rejected"), False
    query = str(next((row["content"] for row in reversed(rows) if row["role"] == "user"), ""))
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
