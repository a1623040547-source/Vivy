"""Check a redacted device.project round trip from the Android chat fixture."""
import json
import re
import sys
from pathlib import Path


def verify(records):
    receipts = set()
    stored = {}
    seen = set()
    pending = None
    for event in records:
        if event['event'] == 'request' and event.get('tool') == 'device.project':
            assert pending is None, 'No receipt for previous request'
            pending = event
        if event['event'] != 'response' or 'step' not in event:
            continue
        assert pending and event['step'] == pending['step']
        assert event['valid'] and event['scenario'] == pending['scenario']
        step, op = event['step'], pending['op']
        if step == 'cancel':
            assert not event['ok'] and event['error'] == 'cancelled'
        else:
            key = event['requestId']
            assert key and key not in receipts and event['op'] == op
            receipts.add(key)
            if step == 'stale':
                assert not event['ok'] and event['error'] == 'changed'
                assert pending['expected'] not in stored.values()
            else:
                assert event['ok']
                if op == 'save':
                    name = event['project']
                    assert pending['expected'] == stored.get(name, '')
                    assert re.fullmatch('[0-9a-f]{64}', event['submittedSha256'])
                    stored[name] = event['submittedSha256']
                elif op == 'read':
                    assert event['untrusted'] and event['localHash'] == event['sha256']
                    assert event['sha256'] == stored.setdefault(event['project'], event['sha256'])
                elif op == 'play':
                    assert event['launchRequested'] and event['project'] in stored
                else:
                    assert op == 'status' and event['hasOld']
        seen.add(step)
        pending = None
    assert pending is None
    assert {'status','old','create','checkA','replace','stale','cancel','checkB','play'} <= seen
    return len(receipts)


if __name__ == '__main__':
    print('Verified editor receipts:', verify(json.loads(line) for arg in sys.argv[1:]
          for line in Path(arg).read_text().splitlines() if line.strip()))
