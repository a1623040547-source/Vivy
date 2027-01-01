"""Verify a synthetic create/read/update/stale/list/[read/restore/read]/remove/list trace without launching the app."""
import argparse
import json
from pathlib import Path
import re


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def audit(frames, require_readback=False):
    steps = []
    seen = set()
    for frame in frames:
        messages = frame['messages']
        result = messages[-1]
        if result['role'] == 'user':
            continue
        require(result['role'] == 'tool' and messages[-2]['role'] == 'assistant', 'receipt order')
        call, = messages[-2]['tool_calls']
        key = call['id']
        require(key and key == result['tool_call_id'] and key not in seen, 'receipt identity')
        seen.add(key)
        fn = call['function']
        require(fn['name'] == 'vivy_application', 'unexpected tool')
        steps.append((json.loads(fn['arguments']), json.loads(result['content'])))
    count = len(steps)
    for index, (_, result) in enumerate(steps):
        require(isinstance(result, dict), 'receipt shape')
        if index != 3:
            require('error' not in result and result.get('ok', True) is True, 'failed operation')
    restoration = steps[6:8] if count == 10 else None
    if restoration:
        del steps[6:8]
    reread = steps.pop(5) if len(steps) == 8 else None
    require([q['action'] for q, _ in steps] ==
            ['create', 'read', 'update', 'update', 'list', 'remove', 'list'], 'incomplete lifecycle')
    (create, first), (_, read), (edit, updated), (retry, stale), (_, listed), (delete, removed), (_, final) = steps
    app = create['id']
    require(app and all(q['id'] == app for q, _ in steps if q['action'] != 'list'), 'wrong target')
    for row in (first, read, updated):
        require(row['id'] == app and row['enabled'] is True and
                re.fullmatch('[0-9a-f]{64}', row['revision']), 'invalid application')
    require(first['registered'] is True and updated['registered'] is True, 'not registered')
    require(first['name'] == create['name'].strip() == read['name'] and
            updated['name'] == edit.get('name', read['name']).strip(), 'unexpected name')
    old, new = first['revision'], updated['revision']
    require(read['html'] == create['html'] and read['revision'] == old and
            read['version'] == first['version'], 'stale read')
    require(edit['revision'] == old and old != new and first['version'] != updated['version'],
            'no revision advance')
    require(retry['revision'] == old and stale.get('error') == 'read_current_revision'
            and not stale.get('registered') and stale.get('ok', False) is False, 'stale edit not rejected')
    current, = [a for a in listed['applications'] if a['id'] == app]
    require(all(current[k] == updated[k] for k in ('revision', 'version', 'name', 'enabled')),
            'catalog lost committed version')
    if reread is not None:
        query, body = reread
        require(query['action'] == 'read' and query['id'] == app and
                all(body[k] == updated[k] for k in ('id', 'version', 'revision', 'name', 'enabled'))
                and body['html'] == edit['html'], 'updated content mismatch')
    require(not require_readback or reread is not None, 'missing content readback')
    if restoration:
        (restore, restored), (query, body) = restoration
        require(restore['action'] == 'update' and restore['id'] == app and
                restore['revision'] == new and restore['html'] == read['html'] != edit['html'],
                'restore must replay the original body against the latest revision')
        require(restored['registered'] is True and restored['enabled'] is True and
                restored['id'] == app and restored['name'] == first['name'] and
                restored['version'] not in (first['version'], updated['version']) and
                restored['revision'] not in (old, new) and re.fullmatch('[0-9a-f]{64}', restored['revision']),
                'restore did not create a distinct revision')
        require(query['action'] == 'read' and query['id'] == app and body['html'] == read['html'] and
                all(body[k] == restored[k] for k in ('id', 'version', 'revision', 'name', 'enabled')),
                'restore readback mismatch')
        new = restored['revision']
    require(delete['revision'] == new and removed['removed'] == app and
            all(a['id'] != app for a in final['applications']), 'removal not confirmed')
    return dict(receiptCount=count, lifecycleVerified=True, updatedContentVerified=reread is not None,
                originalBodyRestored=bool(restoration), uiVerified=False)


def load(folder):
    files = sorted(folder.glob('*.json'), key=lambda p: int(p.stem))
    require([int(p.stem) for p in files] == list(range(len(files))), 'capture gap')
    return [json.loads(p.read_bytes()) for p in files]


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('wire', type=Path)
    parser.add_argument('--require-readback', action='store_true',
                        help='Require a full HTML update followed by read after the catalog check')
    args = parser.parse_args()
    try:
        print(json.dumps(audit(load(args.wire), args.require_readback)))
    except (KeyError, TypeError, IndexError, ValueError, OSError) as error:
        parser.error('trace rejected: ' + type(error).__name__)
