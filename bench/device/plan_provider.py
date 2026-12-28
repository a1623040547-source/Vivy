from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import ssl,time,sys,json,re
from pathlib import Path
class Api(BaseHTTPRequestHandler):
 def log_message(self,*a):pass
 def do_GET(self):
  m="Iris"
  print("catalog",m,flush=True)
  levels=[] if Path('unsupported').exists() else ['none','low','high','max']
  payload=json.dumps(dict(data=[dict(id='unsupported-other',supported_reasoning_efforts=['medium']),dict(id=m,supported_reasoning_levels=[dict(effort=x) for x in levels])])).encode()
  self.send_response(200);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(payload)));self.end_headers();self.wfile.write(payload)
 def do_POST(self):
  data=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
  print('effort', data.get('reasoning_effort','default')); msgs=data['messages']
  user=max(i for i,m in enumerate(msgs) if m['role']=='user')
  text=msgs[user]['content']
  rs=[m['content'] for m in msgs[user:] if m['role']=='tool']
  names=[t['function']['name'] for t in data['tools']]
  print("modes",re.findall('Plan Mode .Conversational.|Collaboration Mode: Default',str(msgs)),"planKept",'Harbor plan' in str(msgs),"tools",names,"receipts",len(rs),[(len(t),[v for v in ['工作区','AGENTS','Harbor','Success','error','Compact','failed'] if v in t]) for t in rs])
  question=dict(questions=[dict(header='Density',id='density',question='Which spacing?',options=[dict(label='Compact',description='Short header'),dict(label='Standard',description='Usual spacing')])])
  question['questions'].append(dict(id='detail',header='Details',question='Which detail should remain visible?',options=[dict(label='Project name',description='Keep the name visible while browsing more than one workspace and returning to earlier conversations.'),dict(label='Folder',description='Use a short path')]))
  print('custom', 'MyChoice' in str(rs))
  edit=dict(input='*** Begin Patch\n*** Update File: AGENTS.md\n@@\n-# Vivy workspace\n+# Vivy workspace Harbor\n*** End Patch')
  steps=[('read',dict(path='AGENTS.md',start=1,end=3)),('request_user_input',question)]
  done='<proposed_plan>\n# Harbor plan\nUse the chosen compact heading in AGENTS.md.\n</proposed_plan>'
  if 'Execute' in text: steps=[('apply_patch',edit)];done='Edited the title.'
  if 'Deny' in text: steps=[('apply_patch',edit)]
  chunks=[dict(role='assistant',reasoning_content='fixture')]
  if len(rs)<len(steps):
   tool,args=steps[len(rs)]
   chunks.append(dict(tool_calls=[dict(index=0,id='fixture_'+str(len(msgs)),type='function',function=dict(name=tool,arguments=json.dumps(args)))]));end='tool_calls'
  else:
   chunks.append(dict(content=done));end='stop'
  payload=(''.join('data: '+json.dumps(dict(choices=[dict(index=0,delta=v,finish_reason=None if v else end)]))+'\n\n' for v in chunks+[{}])+'data: [DONE]\n\n').encode()
  self.send_response(200);self.send_header('Content-Type','text/event-stream');self.send_header('Content-Length',str(len(payload)));self.end_headers();self.wfile.write(payload)
tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);tls.load_cert_chain(sys.argv[1]+'/cert',sys.argv[1]+'/key')
s=ThreadingHTTPServer(('127.0.0.1',38672),Api);s.socket=tls.wrap_socket(s.socket,server_side=True);s.serve_forever()
