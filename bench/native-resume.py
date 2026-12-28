import json,os,http.server,threading,subprocess,tempfile,shutil
# Run with a disposable home, no inherited credentials, and a loopback-only provider.
import sys,uuid
trace=sys.argv[1:]==['trace']
tmp=tempfile.TemporaryDirectory()
root=tmp.name
calls=[]
marker=uuid.uuid4().hex
if trace:
 open(root+'/Connection.java','w').write('class Connection { String title(){return Label.value();} }')
 open(root+'/Label.java','w').write('class Label { static String value(){return "'+marker+'";} }')
class Server(http.server.BaseHTTPRequestHandler):
 def do_POST(self):
  x=json.loads(self.rfile.read(int(self.headers['content-length'])))
  calls.append(x)
  print('model',len(calls),[(r['type'],r.get('role'),r.get('call_id')) for r in x['input']],flush=True)
  if not trace and len(calls)==2:
   p.kill();return
  item=dict(type='function_call',name='side_effect',call_id='call_once',id='fc_x',arguments='{}') if len(calls)==1 else dict(type='message',role='assistant',id='msg_x',content=[dict(type='output_text',text='ok')])
  if trace:
   if len(calls)==1:
    assert any(t.get('name')=='exec_command' for t in x['tools'])
    item=dict(type='function_call',name='exec_command',call_id='call_read',id='fc_x',arguments=json.dumps(dict(cmd='cat Connection.java Label.java',login=False)))
   elif len(calls)>2: self.send_error(400);return
  body=''.join('data: '+json.dumps(dict(type=t,**data))+'\n\n' for t,data in [('response.created',dict(response=dict(id='r1'))),('response.output_item.done',dict(output_index=0,item=item)),('response.completed',dict(response=dict(id='r1',status='completed',output=[item]))) ]).encode()
  self.send_response(200);self.send_header('Content-Type','text/event-stream');self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body)
s=http.server.ThreadingHTTPServer(('127.0.0.1',0),Server)
threading.Thread(target=s.serve_forever,daemon=True).start()
open(root+'/config.toml','w').write(f"""model='gpt-5.4'
model_provider='localtest'
check_for_update_on_startup=false
[analytics]
enabled=false
[model_providers.localtest]
name='Local'
base_url='http://127.0.0.1:{s.server_port}/v1'
wire_api='responses'
request_max_retries=0
stream_max_retries=0
""")
def send(**kw):print(json.dumps(kw),file=p.stdin,flush=True)
def receive():
 m=json.loads(p.stdout.readline())
 if 'error' in m:print(m['error']);exit(1)
 return m
def request(i,method,**params):
 send(id=i,method=method,params=params)
 while True:
  m=receive()
  if m.get('id')==i:return m['result']
def launch():
 return subprocess.Popen([shutil.which('codex'),'app-server','--listen','stdio://'],cwd=root,env=dict(CODEX_HOME=root,HOME=root,PATH=os.environ['PATH']),stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,text=True)
for i in range(1 if trace else 2):
 p=launch()
 request(1,'initialize',clientInfo=dict(name='test',version='1'),capabilities=dict(experimentalApi=True));send(method='initialized')
 if i==0: tid=request(2,'thread/start',cwd=root,approvalPolicy='never',sandbox='read-only',dynamicTools=[dict(name='side_effect',description='test',inputSchema=dict(type='object',properties={}))])['thread']['id']
 else: request(2,'thread/resume',cwd=root,threadId=tid)
 request(3,'turn/start',threadId=tid,input=[] if i else [dict(type='text',text='Trace the title through both Java files without editing.' if trace else 'unique-original-278')])
 while True:
  try: m=receive()
  except json.JSONDecodeError:
   assert not i and len(calls)==2
   break
  if m.get('method')=='item/tool/call':
   assert not i
   open(root+'/count','a').write('X')
   send(id=m['id'],result=dict(success=True,contentItems=[dict(type='inputText',text='receipt278')]))
  if m.get('method')=='turn/completed':break
 p.kill();p.wait()
if trace:
 receipts=[r['output'] for r in calls[-1]['input'] if r.get('call_id')=='call_read' and r.get('type')=='function_call_output']
 assert len(calls)==2 and len(receipts)==1 and marker in str(receipts) and 'Label.value' in str(receipts)
 print('PASS')
 sys.exit()
assert len(calls)==3 and json.dumps(calls[-1]['input']).count('unique-original-278')==1 and 'receipt278' in json.dumps(calls[-1]['input']) and open(root+'/count').read()=='X'
assert calls[1]["input"]==calls[2]["input"]
# Only the disposable rollout is damaged. A fresh thread must not execute its old tool.
from pathlib import Path
rollout, = Path(root,'sessions').rglob(f'*-{tid}.jsonl')
rollout.write_bytes(b'')
p=launch()
try:
 request(1,'initialize',clientInfo=dict(name='test',version='1'),capabilities=dict(experimentalApi=True))
 send(method='initialized')
 send(id=2,method='thread/resume',params=dict(cwd=root,threadId=tid))
 while True:
  reply=json.loads(p.stdout.readline())
  if reply.get('id')==2:break
 error=reply['error']
 text=error['message']
 assert error['code']==-32603 and ('empty session file' in text or 'rollout at ' in text and text.endswith('.jsonl is empty')),error
 fresh=request(5,'thread/start',cwd=root,approvalPolicy='never',sandbox='read-only')['thread']['id']
 assert fresh!=tid
 request(3,'turn/start',threadId=fresh,input=[dict(type='text',text='next-message-only')])
 while True:
  method=receive().get('method')
  assert method!='item/tool/call'
  if method=='turn/completed':break
 body=json.dumps(calls[-1]['input'])
 assert len(calls)==4 and 'next-message-only' in body and 'receipt278' not in body and 'unique-original-278' not in body
 assert Path(root,'count').read_text()=='X'
finally:
 p.kill();p.wait()
print('PASS')
