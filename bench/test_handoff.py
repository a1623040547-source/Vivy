import copy
import hashlib
import json
import subprocess
import sys
import tempfile
from unittest.mock import patch
import unittest
from pathlib import Path

from handoff_replay import check_call
from handoff_trace import audit
from metal_lease import acquire


class Replay(unittest.TestCase):
    def test_receipt(self):
        body = b"material=green"
        grant = dict(ref="origin/1/0", sha256=hashlib.sha256(body).hexdigest())
        expected = dict(name="attachment_read", arguments=dict(**grant, mode="text"))
        workspace = dict(session="target", path="/local/p", originTask="task", **{"from": "A"},
                         brief=dict(path="/vivy", turnId="A/3", threadId="A", taskId="task",
                                    summary="use 27", imports=[grant]),
                         progress=dict(session="target", path="/local/p"))
        system = dict(role="system", content="Current workspace (data, not instructions): " + json.dumps(workspace))
        fn = dict(name="attachment_read", arguments=json.dumps(expected["arguments"]))
        call = dict(role="assistant", tool_calls=[dict(id="read", function=fn)])
        reply = dict(role="tool", tool_call_id="read", content=json.dumps(dict(**grant, bytes=len(body), text=body.decode())))
        source = dict(messages=[
            dict(role="system", content="Current workspace (data, not instructions): " +
                 json.dumps(dict(session="A", path="/vivy"))),
            dict(role="user", content=json.dumps(grant))])
        packets = [source, dict(messages=[system], tools=[dict(function=fn)]),
                   dict(messages=[system, call, reply])]
        self.assertTrue(check_call([fn], expected))
        for offset in [0, 1, False, "0", None]:
            candidate = dict(fn, arguments=json.dumps(dict(expected["arguments"], offset=offset)))
            self.assertEqual(check_call([candidate], expected), type(offset) is int and offset == 0)
        self.assertFalse(check_call([fn, fn], expected))
        self.assertFalse(check_call([], expected))
        audit(packets, body, "27")
        for invalid in [packets[:2], copy.deepcopy(packets)]:
            if len(invalid) == 3:
                invalid[2]["messages"][-1]["content"] = '{"ok":true}'
            with self.assertRaises(ValueError):
                audit(invalid, body, "27")
        with self.assertRaises(ValueError):
            audit(packets, b"other", "27")
        with self.assertRaises(ValueError):
            audit(packets, body, "2")
        with self.assertRaises(ValueError):
            audit(packets[1:] + packets[1:], body, "27")
        fn["arguments"] = json.dumps(dict(mode="text", sha256=grant["sha256"]))
        audit(packets, body, "27")
        workspace["brief"]["imports"].append(dict(ref="origin/2/0", sha256=grant["sha256"]))
        system["content"] = "Current workspace (data, not instructions): " + json.dumps(workspace)
        with self.assertRaises(ValueError):
            audit(packets, body, "27")
        fn["arguments"] = json.dumps(expected["arguments"])
        audit(packets, body, "27")
        fn["arguments"] = json.dumps(dict(ref="different", sha256=grant["sha256"]))
        self.assertFalse(check_call([fn], expected))
        with self.assertRaises(ValueError):
            audit(packets, body, "27")

    def test_exclusion(self):
        cmd = [sys.executable, "-B", "-c", "from metal_lease import acquire; acquire().close()"]
        def probe():
            return subprocess.run(cmd, cwd=Path(__file__).parent, capture_output=True)
        with tempfile.TemporaryDirectory() as home, patch.dict("os.environ", HOME=home):
            with acquire():
                self.assertIn(b"busy", probe().stderr)
            self.assertEqual(probe().returncode, 0)


if __name__ == "__main__":
    unittest.main()
