import json,os,http.server,threading,subprocess,tempfile,shutil
# Run with a disposable home, no inherited credentials, and a loopback-only provider.
tmp=tempfile.TemporaryDirectory()
root=tmp.name
calls=[]
class Server(http.server.BaseHTTPRequestHandler):
 def do_POST(self):
  x=json.loads(self.rfile.read(int(self.headers['content-length'])))
  calls.append(x)
  print('model',len(calls),[(r['type'],r.get('role'),r.get('call_id')) for r in x['input']],flush=True)
  if len(calls)==2:
   p.kill();return
  item=dict(type='function_call',name='side_effect',call_id='call_once',id='fc_x',arguments='{}') if len(calls)==1 else dict(type='message',role='assistant',id='msg_x',content=[dict(type='output_text',text='ok')])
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
for i in range(2):
 p=subprocess.Popen([shutil.which('codex'),'app-server','--listen','stdio://'],cwd=root,env=dict(CODEX_HOME=root,HOME=root,PATH=os.environ['PATH']),stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,text=True)
 request(1,'initialize',clientInfo=dict(name='test',version='1'),capabilities=dict(experimentalApi=True));send(method='initialized')
 if i==0: tid=request(2,'thread/start',cwd=root,dynamicTools=[dict(name='side_effect',description='test',inputSchema=dict(type='object',properties={}))])['thread']['id']
 else: request(2,'thread/resume',cwd=root,threadId=tid)
 request(3,'turn/start',threadId=tid,input=[] if i else [dict(type='text',text='unique-original-278')])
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
assert len(calls)==3 and json.dumps(calls[-1]['input']).count('unique-original-278')==1 and 'receipt278' in json.dumps(calls[-1]['input']) and open(root+'/count').read()=='X'
assert calls[1]["input"]==calls[2]["input"]
print('PASS')
