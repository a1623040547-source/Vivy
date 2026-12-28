"""Loopback Chat Completions fixture. Run in a synthetic test environment:
python3 steer_provider.py /path/to/isolated/tls [port=38673] [pause_seconds=15]
Use a new Vivy chat. Send "Inspect BirchTrial rules", then during WINDOW
send "Prefer CedarRule" via Steer. Queue "Next WillowTrial" to verify order.
To test background delivery, send "StreamKey marathon" in a fresh thread,
then "StreamKey parallel" in another. After the second result, sleep the
device until the first finishes. Reopen both and check ownership, order and
duplicates against the monotonic ticks (60 pause intervals, default 15 min).
Same flow supports plan mode. Reuse only test certificates and synthetic data.
"""
import json,ssl,sys,time,uuid
from pathlib import Path
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer

def decide(data):
    msgs=data['messages']
    users=[str(m.get('content','')) for m in msgs if m['role']=='user']
    if any("OverlapTrial" in text for text in users):
        # Both requests stay in flight. The cancelled one answers first.
        corrected=any("CorrectionTrial" in text for text in users)
        print("replacement" if corrected else "original",time.monotonic(),flush=True)
        return ("Correction accepted" if corrected else "Stale reply"),1
    start=next((i for i,m in enumerate(msgs) if m['role']=='user' and 'BirchTrial' in str(m.get('content'))),None)
    tools=[t['function']['name'] for t in data.get('tools',[])]
    ids=[m['tool_call_id'] for m in msgs[start:] if m['role']=='tool']
    hits=[sum(t.count(tag) for t in users) for tag in ['BirchTrial','CedarRule','WillowTrial']]
    effort=data.get('reasoning_effort','default')
    print(round(time.monotonic(),3),'effort',effort if effort in ['default','low','high'] else 'other','user markers',hits,'receipts',len(ids),'unique',len(set(ids)),flush=True)
    if any(n>1 for n in hits) or len(ids)!=len(set(ids)):
        return 'Duplicate marker or receipt',0
    if start is None: return 'Independent chat',0
    if hits[2]: return 'Willow task received',0
    if not ids:
        if 'read' in tools:return ('read',dict(path='AGENTS.md',start=1,end=3)),0
        if 'exec_command' in tools:return ('exec_command',dict(cmd='head -3 AGENTS.md')),0
        return 'No compatible read tool',0
    if len(ids)!=1:return 'Unexpected repeated tool',0
    if hits[1]:return 'Cedar correction reached the model with the prior tool receipt.',0
    return 'Original read returned.',1

class Api(BaseHTTPRequestHandler):
    def log_message(self,*a):pass
    def do_GET(self):
        self.reply('application/json',json.dumps(dict(data=[dict(id='Iris',supported_reasoning_efforts=['low','high'])])).encode())
    def reply(self,mime,body):
        self.send_response(200)
        self.send_header('Content-Type',mime)
        self.send_header('Content-Length',str(len(body)))
        self.end_headers()
        try:self.wfile.write(body)
        except (BrokenPipeError,ConnectionResetError,ssl.SSLError):pass
    def do_POST(self):
        data=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        users=[m.get("content") for m in data["messages"] if m["role"]=="user"]
        if users and "StreamKey" in str(users[-1]):
            # Keep the first reply visible long enough to stop it, then resume
            # it after another turn has filled the original answer slot.
            second="followup" in str(users[-1])
            self.send_response(200)
            self.send_header("Content-Type","text/event-stream")
            self.send_header("Connection","close")
            self.end_headers()
            def emit(delta,end=None):
                event=dict(choices=[dict(index=0,delta=delta,finish_reason=end)])
                self.wfile.write(("data: "+json.dumps(event)+"\n\n").encode())
                self.wfile.flush()
            try:
                emit(dict(role="assistant"))
                if "marathon" in str(users[-1]):
                    for tick in range(60):
                        emit(dict(content=f"Checkpoint {tick:02d}. "))
                        print(round(time.monotonic(), 3), "checkpoint", tick, flush=True)
                        time.sleep(self.server.pause)
                    emit(dict(content="Marathon complete."))
                elif "parallel" in str(users[-1]):
                    emit(dict(content="Parallel complete."))
                else:
                    emit(dict(content="Later answer" if second and "identical" not in str(users[-1]) else "First result"))
                    if not second:time.sleep(self.server.pause)
                    emit(dict(content=" complete."))
                emit({},"stop")
                self.wfile.write(b"data: [DONE]\n\n")
            except (BrokenPipeError,ConnectionResetError,ssl.SSLError):pass
            return
        result,pause=decide(data)
        if pause:
            print('WINDOW: send correction now',flush=True)
            time.sleep(self.server.pause)
        if isinstance(result,tuple):
            name,args=result
            end='tool_calls'
            chunk=dict(tool_calls=[dict(index=0,id='call_'+uuid.uuid4().hex,type='function',function=dict(name=name,arguments=json.dumps(args)))])
        else:
            end='stop'
            chunk=dict(content=result)
        print('emit',end,result[0] if isinstance(result,tuple) else result,flush=True)
        self.reply('text/event-stream',(''.join('data: '+json.dumps(dict(choices=[dict(index=0,delta=v,finish_reason=None if v else end)]))+'\n\n' for v in [dict(role='assistant'),chunk,{}])+'data: [DONE]\n\n').encode())

if __name__=='__main__':
    cert=Path(sys.argv[1])
    tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(cert/'cert',cert/'key')
    server=ThreadingHTTPServer(('127.0.0.1',int(sys.argv[2]) if len(sys.argv)>2 else 38673),Api)
    server.pause=float(sys.argv[3]) if len(sys.argv)>3 else 15
    server.socket=tls.wrap_socket(server.socket,server_side=True)
    server.serve_forever()
