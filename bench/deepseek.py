"""Local synthetic Chat Completions contract fixture. Never capture inputs or headers."""
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import ssl,sys,json,re,time
class Api(BaseHTTPRequestHandler):
 def log_message(self,*args):pass
 def do_POST(self):
  req=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
  ms=req['messages']
  past=[m for m in ms if m['role']=='assistant']
  results=[m for m in ms if m['role']=='tool']
  names={t['function']['name'] for t in req['tools']}
  index=len(past)
  meta=ms[0]['content']
  ok=all(m.get('reasoning_content')=='synthetic-private-'+str(i) for i,m in enumerate(past))
  ids=[c['id'] for m in past for c in m.get('tool_calls',[])]
  matched=ids==[r['tool_call_id'] for r in results]
  print('history',index,'results',len(results),'matched',matched,'opaque',ok,'identity',req['model'] in meta and 'based on GPT-5' not in meta,'evidence','HTTP 400' in meta,'diagnostics','session_log' in names,flush=True)
  if not ok or not matched or (index==3 and not 'HTTP 400' in meta):
   reason='Missing reasoning_content in assistant message' if not ok else 'Invalid tool_calls format'
   data=json.dumps(dict(error=dict(type='invalid_request_error',code='invalid_request_error',message=reason+' Bearer synthetic-private-credential'))).encode()
   self.send_response(400);self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.write(data);return
  chunks=[dict(role='assistant',reasoning_content='synthetic-'),dict(reasoning_content='private-'+str(index))]
  if index in [1,2,3,4]:
   name='session_log' if index>=3 else 'exec_command'
   args={'kind':'model','limit':5} if index==3 else {'cmd':'rg --version' if index==1 else 'find android -name Gateway.java; grep -n "class Gateway" android/kernel/Gateway.java | sed -n 1p'}
   if index==4:
    cursor=re.search(r'"next"\s*:\s*(\d+)',results[-1]['content'])
    assert cursor
    args={'kind':'model','limit':5,'after':int(cursor[1])}
   assert name in names
   raw=json.dumps(args)
   chunks.extend([dict(content=('Inspecting source. '+('Android module. '*12)+'End first.') if index==1 else 'Checking fallback.' if index==2 else None,tool_calls=[dict(index=0,id='test_'+str(index),type='function',function=dict(name=name,arguments=raw[:5]))]),dict(tool_calls=[dict(index=0,function=dict(arguments=raw[5:]))])])
   end='tool_calls'
  else:
   if index==5:
    assert '400' in results[-1]['content'] and 'invalid_request_error' in results[-1]['content']
    print('paged log receipt verified',flush=True)
   chunks.append(dict(content='Contract fixture '+str(index)));end='stop'
  payload=(''.join('data: '+json.dumps(dict(choices=[dict(index=0,delta=v,finish_reason=None if v else end)]))+'\n\n' for v in chunks+[{}])+'data: [DONE]\n\n').encode()
  self.send_response(200);self.send_header('Content-Type','text/event-stream');self.send_header('Content-Length',str(len(payload)));self.end_headers();self.wfile.write(payload)
tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);tls.load_cert_chain(sys.argv[1]+'/cert',sys.argv[1]+'/key')
s=ThreadingHTTPServer(('127.0.0.1',38496),Api);s.socket=tls.wrap_socket(s.socket,server_side=True);s.serve_forever()
