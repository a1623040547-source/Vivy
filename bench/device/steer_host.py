"""Local desktop app-server with temporary HOME and loopback Responses only."""
import os,json,threading,tempfile,subprocess,uuid,signal
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
from queue import Queue
plans = ["<proposed_plan>\n# Harbor\nFinal text\n</proposed_plan>",
         "<proposed_plan>\n# Incomplete", "Ordinary response"]
class Server(BaseHTTPRequestHandler):
 def log_message(self,*args):pass
 def do_POST(self):
    data=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
    users=[str(m.get('content')) for m in data['input'] if m.get('role')=='user']
    seen.append([sum(x.count(t) for x in users) for t in ['BirchTrial','CedarRule']])
    if len(seen)==1: window.set(); ready.wait(7)
    item=dict(type='message',role='assistant',id=f'msg_{len(seen)}',content=[dict(type='output_text',text='response '+str(len(seen)))])
    if len(seen)>2:
        item.update(phase='final_answer',content=[dict(type='output_text',text=plans[len(seen)-3])])
    events=[dict(type='response.created',response=dict(id=f'r_{len(seen)}')),dict(type='response.output_item.done',item=item),dict(type='response.completed',response=dict(id=f'r_{len(seen)}',status='completed'))]
    body=(''.join('event: '+e['type']+'\ndata: '+json.dumps(e)+'\n\n' for e in events)).encode()
    self.send_response(200);self.send_header('Content-Type','text/event-stream');self.send_header('Content-Length',str(len(body)));self.end_headers()
    self.wfile.write(body)
window,ready=threading.Event(),threading.Event()
seen=[];q=Queue()
s=ThreadingHTTPServer(('127.0.0.1',0),Server)
threading.Thread(target=s.serve_forever,daemon=True).start()
with tempfile.TemporaryDirectory() as d:
 env=dict(HOME=d,CODEX_HOME=d,PATH='/opt/homebrew/bin:/usr/bin:/bin',TMPDIR=d)
 Path(d,'config.toml').write_text(f"""model='gpt-5.5'
model_provider='local_steer'
check_for_update_on_startup=false
[analytics]
enabled=false
[model_providers.local_steer]
name='fixture'
base_url='http://127.0.0.1:{s.server_port}/v1'
wire_api='responses'
request_max_retries=0
stream_max_retries=0
""")
 print(subprocess.check_output(['codex','--version'],env=env,cwd=d).decode().strip())
 p=subprocess.Popen(['codex','app-server','--listen','stdio://'],env=env,cwd=d,stdin=-1,stdout=-1,stderr=subprocess.DEVNULL,text=True)
 def read():
    for line in p.stdout:q.put(json.loads(line))
 threading.Thread(target=read,daemon=True).start()
 def recv():
    m=q.get(timeout=8)
    if m.get('method') in ['item/started','item/completed']:
        item=m['params']['item']
        print(m['method'],item['type'],bool(item.get('clientId')))
    return m
 def call(i,method,**params):
    p.stdin.write(json.dumps(dict(id=i,method=method,params=params))+'\n');p.stdin.flush()
    while True:
        m=recv()
        if m.get('id')==i:
            if 'error' in m:raise ValueError(m['error']['code'])
            return m['result']
 try:
    call(1,'initialize',clientInfo=dict(name='vivy',version='1'),capabilities=dict(experimentalApi=True))
    p.stdin.write('{"method":"initialized"}\n');p.stdin.flush()
    tid=call(2,'thread/start',cwd=d,ephemeral=True)['thread']['id']
    turn=call(3,'turn/start',threadId=tid,input=[dict(type='text',text='BirchTrial')])['turn']['id']
    assert window.wait(8)
    rid=str(uuid.uuid4())
    assert call(rid,'turn/steer',threadId=tid,expectedTurnId=turn,clientUserMessageId=rid,input=[dict(type='text',text='CedarRule')])['turnId']==turn
    ready.set()
    while True:
        m=recv()
        if m.get('method')=='turn/completed':
            assert m['params']['turn']['id']==turn and m['params']['turn']['status']=='completed'
            break
    print(seen)
    assert seen==[[1,0],[1,1]]
    for i,sample in enumerate(plans):
        mode=dict(mode='plan',settings=dict(model='gpt-5.5',reasoning_effort=None,developer_instructions=None))
        turn=call(10+i,'turn/start',threadId=tid,collaborationMode=mode,
                  input=[dict(type='text',text='Plan '+str(i))])['turn']['id']
        proposals=[]
        while True:
            m=recv()
            event=m.get('params',{})
            if event.get('threadId')!=tid:continue
            if m.get('method')=='item/completed' and event['item']['type']=='plan':
                assert event['turnId']==turn
                proposals.append(event['item']['text'].strip())
            if m.get('method')=='turn/completed':
                assert event['turn']['id']==turn and event['turn']['status']=='completed'
                break
        if i==0:assert proposals==['# Harbor\nFinal text']
        if i==2:assert not proposals
        print('closed envelope', '</proposed_plan>' in sample, 'native plan count', len(proposals))
 finally:
    ready.set();p.stdin.close()
    try:p.wait(timeout=3)
    except subprocess.TimeoutExpired:p.terminate()
