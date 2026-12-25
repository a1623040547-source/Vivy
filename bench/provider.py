# Disposable AVD offline provider. Receives only synthetic fixture traffic.
import socketserver,struct,json,pathlib,uuid,re
import os
root=pathlib.Path(os.environ["VIVY_FIXTURE_DIR"]).resolve()
if root.name!="fixture" or not (root/"mode").is_file():
 raise SystemExit("Use a disposable fixture directory with a mode file")
def dump(o):return json.dumps(o,ensure_ascii=False)
def sse(delta,reason=None):return 'data: '+dump({'choices':[{'index':0,'delta':delta,'finish_reason':reason}]})+'\n\n'
def chat(message,reason='stop'):return dump({'choices':[{'message':message,'finish_reason':reason}]})
def tool(action):
 raw=dump({'action':dump(action)})
 call='call_'+uuid.uuid4().hex[:10]
 return sse({'role':'assistant','reasoning_content':'synthetic'})+sse({'content':None})+sse({'tool_calls':[{'index':0,'id':call,'type':'function','function':{'name':'vivy_action','arguments':raw[:9]}}]})+sse({'tool_calls':[{'index':0,'function':{'arguments':raw[9:]}}]})+sse({},'tool_calls')+'data: {"choices":[],"usage":{"total_tokens":20}}\n\ndata: [DONE]\n\n'
class Handler(socketserver.StreamRequestHandler):
 def handle(self):
  self.request.settimeout(10)
  n=struct.unpack('>I',self.rfile.read(4))[0]
  if n>=1000000:return
  req=json.loads(self.rfile.read(n)); mode=(root/'mode').read_text().strip()
  messages=req['messages'];ctx=dump(messages); user=[x['content'] for x in messages if x['role']=='user']
  pairs=[x for x in messages if x['role']=='tool']
  count=len(pairs)
  for i,x in enumerate(messages):
   if x['role']=='tool':
    a=messages[i-1];assert a['role']=='assistant' and a['tool_calls'][0]['id']==x['tool_call_id'] and a['reasoning_content']=='synthetic'
  key=(root/'mode').stat().st_mtime_ns
  if getattr(self.server,'key',None)!=key:self.server.key=key;self.server.index=0
  idx=self.server.index;self.server.index+=1
  print(mode,idx,'tools',bool(req.get('tools')),'pairs',count,'goal',('placeholder' in ' '.join(user) and 'Message Lab' in ' '.join(user)),'error','No file' in ctx,flush=True)
  if mode=='empty' or mode=='recover' and idx==0:r=chat({'content':None,'reasoning_content':'synthetic'})
  elif mode=='recover' and idx==1:r=sse({'content':''})+sse({},'stop')+'data: [DONE]\n\n'
  elif mode in ['edit','resume','second','baseline','tool']:
   path='application/presentation/screen.json'
   hint='Note Lab' if mode=='second' else 'Message Lab'
   if mode=='baseline':r=tool({'op':'read','path':path})
   elif mode=='tool':r=tool({'op':'inspect','area':'state'}) if not count else chat({'content':'Inspection finished.'})
   elif not count and idx<2:r=tool({'op':'read','paths':['missing/not-found.java'],'start':1,'end':2})
   elif 'No file' in ctx and not any("screen.json" in x['content'] for x in pairs):r=tool({'op':'read','paths':[path],'start':1,'end':12})
   elif count<=2:r=tool({'op':'plan','steps':['Inspect','Edit','Verify'],'acceptance':[hint+' appears in the empty composer']})
   elif count==3:r=tool({'op':'read','path':path})
   elif count==4:
    checks=[{'op':'expect','selector':'requirement','text':hint,'criterion':1}]
    r=tool({'op':'patch','path':path,'find':'Message Vivy','replace':hint,'checks':checks,'liveChecks':checks,'finish':True,'summary':'Updated placeholder.'})
   else:r=tool({'op':'finish','summary':'Checked preview.'})
  elif mode=='dynamic':
   target=re.search(r"Change welcome to (Lab[0-9]+)",' '.join(user)).group(1)
   path="application/presentation/screen.json"
   receipt=" ".join(x["content"] for x in pairs).replace(chr(92),"")
   found=re.search(r'"welcome"\s*:\s*"([^"]+)"',receipt)
   if count>4:r=chat({"content":"Unable to verify the requested change."})
   elif "activeConversation" in ctx and "welcome failed" in ctx:
    print("select fresh and active checks separately from runtime diagnostic",flush=True)
    r=tool({"op":"execute","checks":[{"op":"expect","selector":"welcome","text":target,"criterion":1}],"liveChecks":[{"op":"absent","selector":"welcome","criterion":1}],"finish":True,"summary":"Verified "+target})
   elif "saved" in receipt:r=tool({"op":"finish","summary":"Preview checked."})
   elif not found:r=tool({"op":"read","path":path})
   else:
    checks=[{"op":"expect","selector":"welcome","text":target,"criterion":1}]
    print('derived patch from observed file',flush=True)
    r=tool({"op":"patch","path":path,"find":found.group(1),"replace":target,"acceptance":["Header shows "+target],"checks":checks,"liveChecks":checks,"summary":"Verified "+target,"finish":True})
  elif mode=='question':r=chat({'content':dump({'op':'goal','goal':'Explain capabilities'})}) if idx==0 else chat({'content':dump({'op':'answer','text':'I can inspect a project and verify edits.'})})
  elif mode=='filter':r=chat({'content':None},'content_filter')
  elif mode=='cut' and not idx:r=sse({'content':'{"op":"patch"}'},'length')
  elif mode=='hello':r=chat({'content':dump({'op':'answer','text':'Welcome.'})})
  else:r=sse({'content':''})+sse({'reasoning_content':'synthetic'})+sse({'content':'Plain '})+sse({'content':'response.'},'stop')+'data: [DONE]\n\n'
  data=r.encode();self.wfile.write(struct.pack('>I',len(data))+data)
socketserver.TCPServer.allow_reuse_address=True
socketserver.TCPServer(('127.0.0.1',38468),Handler).serve_forever()
