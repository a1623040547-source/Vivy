"""Paired desktop CLI evaluation against isolated, read-only evidence. Run from repo root."""
from pathlib import Path
import json, os, re, sys, subprocess as sp, time, tempfile
MODEL="gpt-5.6-sol"
out=Path(sys.argv[1]).resolve()
docs={d["id"]:d for d in (json.loads(p.read_text()) for p in Path("application/skills").glob("*/skill.json"))}
tasks=["你好，能简短解释一下什么是像素吗？","为什么刚才更新后没有接着跑？","这次工作区改了哪些界面入口，这些改动通过构建检查了吗？"]
events=json.loads((out/'facts.json').read_text())
actions={k:{'description':v['description'],'guide':v.get('agentGuide',''),'capabilities':v.get('hostTools',v.get('actions',[])),'evidence':events.get(k,[])} for k,v in docs.items()}
for k in docs: actions[k]['children']=docs[k].get('members',[])
roots=[k for k in docs if not any(k in a['children'] for a in actions.values())]
for n,task in enumerate(tasks):
 for policy in (['flat','tree'] if n%2==0 else ['tree','flat']):
  name=policy+str(n)
  if (out/(name+'.json')).exists(): continue
  with tempfile.TemporaryDirectory() as folder:
   for key,val in actions.items():
    (Path(folder)/(key+'.json')).write_text(json.dumps(val,ensure_ascii=False))
   visible=roots if policy=='tree' else list(actions)
   index={k:actions[k]['description'] for k in sorted(visible)}
   prompt='在独立的 Vivy 评测快照中回答用户。技能索引 '+json.dumps(index,ensure_ascii=False)+'。仅按需要通过 cat <id>.json 读取索引或 children 中的条目，可连续访问多个。只能在当前目录用 cat，不执行其他命令。以其中 evidence 为准，说明证据边界，引用事件号。用户：'+task
   args=['codex','exec','--ephemeral','--ignore-user-config','--skip-git-repo-check','--sandbox','read-only','-m',MODEL,'-c','model_reasoning_effort="low"','--json','-']
   start=time.monotonic(); reads=[]; reply='';usage={};errors=0
   p=sp.Popen(args,stdin=-1,cwd=folder,stdout=-1,stderr=sp.DEVNULL,env={k:os.environ[k] for k in ('PATH','HOME','TMPDIR','USER','LANG') if k in os.environ},start_new_session=True)
   p.stdin.write(prompt.encode());p.stdin.close()
   import selectors,signal
   sel=selectors.DefaultSelector();sel.register(p.stdout,selectors.EVENT_READ)
   buf=b''
   while time.monotonic()-start<100 and errors<3:
    if not sel.select(1):continue
    data=os.read(p.stdout.fileno(),65536)
    if not data:break
    buf+=data
    while b'\n' in buf:
     raw,buf=buf.split(b'\n',1)
     try:r=json.loads(raw)
     except ValueError:continue
     if r.get('type')=='error':errors+=1
     if r.get('type')=='turn.completed':usage=r.get('usage',{})
     if r.get('type')!='item.completed':continue
     item=r['item']
     if item['type']=='command_execution' and item.get('exit_code')==0:
      for key in re.findall(r'(\w+)\.json',item['command']):
       if key in actions:reads.append([key,round(time.monotonic()-start,2),len(json.dumps(actions[key],ensure_ascii=False).encode())])
     if item['type']=='agent_message':reply=item['text']
   if p.poll() is None: os.killpg(p.pid,signal.SIGTERM)
   p.wait()
   result=dict(model=MODEL,task=task,policy=policy,promptBytes=len(prompt.encode()),reads=reads,usage=usage,answer=reply,errors=errors)
   (out/(name+'.json')).write_text(json.dumps(result,ensure_ascii=False))
   print(name,reads,usage,len(reply),errors,flush=True)
   if not reply:sys.exit(2)
