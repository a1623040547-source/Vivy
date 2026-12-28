"""Count recorded outcomes, never inferred task success. Supply exports from ONE installation."""
import collections
import json
import sys

def category(code):
    code = code.split('/')[0]
    if code.startswith(('core_', 'rpc_', 'child_exit')): return 'runtime'
    if code in {'auth','configuration','plan_limit','plan_background','plan_unavailable','refusal','quota'}: return 'access'
    if code in {'network','timeout','io','unavailable','rate_limit','incomplete_stream'}: return 'transport'
    if code in {'protocol','tool_format','tool_pair','tools_unsupported','service','continuation'}: return 'protocol_or_service'
    if code in {'context_limit','response_limit','truncated'}: return 'size_limit'
    return 'unknown'

def summarize(paths):
    seen = {}
    turns = collections.defaultdict(list)
    for path in paths:
        with open(path) as f:
            for line in f:
                r = json.loads(line)
                if not isinstance(r,dict): raise ValueError('Invalid event object')
                if "record" in r and "kind" not in r: continue
                if not all(k in r for k in ('eventId','turn','session','seq','kind','status','code')):
                    raise ValueError('Incomplete event')
                identity = r['eventId']
                if identity in seen:
                    if seen[identity] != r: raise ValueError('Conflicting event. Check the export source.')
                    continue
                seen[identity] = r
                if r['turn']:
                    turns[r['session'],r['turn']].append(r)
    outcomes, signals, attempts = collections.Counter(), collections.Counter(), collections.Counter()
    for group in turns.values():
        rows = sorted(group,key=lambda r:r['seq'])
        # A different in-flight request may have logged HTTP 200. Match usage
        # and completions by span, including failed attempts in a resumed turn.
        active, usage = set(), set()
        for r in rows:
            span = r.get('span')
            if r['kind']=='model' and span:
                if r['status']=='start':
                    if active: attempts['overlapping_start'] += 1
                    active.add(span)
                else:
                    active.discard(span)
                    usage.discard(span)
            elif r['kind']=='usage' and span in active:
                usage.add(span)
            elif r['kind']=='turn' and r['status'] in {'error','cancelled','end'}:
                if r['status']=='error':
                    attempts['error'] += 1
                    if usage: attempts['error_with_unpaired_usage'] += 1
                active.clear()
                usage.clear()
        ends = [r for r in rows if r['kind']=='turn' and r['status'] in {'error','cancelled','end'}]
        if not ends:
            outcomes['no_terminal_in_export'] += 1
            continue
        end = ends[-1]
        if any(r['kind']=='turn' and r['status']=='start' and r['seq']>end['seq'] for r in rows):
            outcomes['reopened_in_export'] += 1
            continue
        outcomes[end['status']] += 1
        if end['status']=='error':
            # Model failures can be recovered. Report the terminal code separately
            # from the last observed failure, which need not be the root cause.
            code = category(end['code'])
            http = end.get('http')
            if type(http) is int and 400<=http<=599:
                code += '_http_'+str(http)
            signals['terminal_'+code] += 1
            prior = next((r for r in reversed(rows) if r['seq']<end['seq'] and
                          r['status']=='error' and r['kind'] in {'tool','build','model','recovery'}),None)
            if prior:
                signals['preceding_'+prior['kind']+'_'+category(prior['code'])] += 1
    return dict(attempt_signals=attempts,unique_events=len(seen),turns=len(turns),last_recorded=outcomes,error_signals=signals,
                dropped=sum(r.get('lost',0) for r in seen.values()))

if __name__ == '__main__':
    if len(sys.argv)<2: raise SystemExit('Provide JSONL exports from one installation')
    print(json.dumps(summarize(sys.argv[1:]),sort_keys=True))
