"""Run with a disposable APK and two empty AVDs: apk clientSerial clientAVD receiverSerial receiverAVD."""
import sys,subprocess as sp,time,re,hashlib,queue,threading
from pathlib import Path
if not __debug__ or len(sys.argv)!=6: raise SystemExit(__doc__)
_,file,C,client_name,S,server_name=sys.argv
assert C!=S and all(re.fullmatch(r'emulator-[0-9]+',s) for s in (C,S))
app='dev.vivy.peerfixture'
apk=Path(file)
dst='tcp:41100'
start=time.monotonic()
def log(*args):print('%.2f'%(time.monotonic()-start),*args,flush=True)
def adb(w,*args):
 assert w in [C,S]
 p=sp.run(['adb','-s',w,*args],capture_output=True,timeout=40)
 if p.returncode: raise RuntimeError(w,args[0],p.returncode)
 return p.stdout.decode().strip()
def instr(mode,**kwargs):
 fields=['shell','am','instrument','-w','-r','-e','mode',mode]
 for k,v in kwargs.items():
  assert re.fullmatch('[a-zA-Z0-9_.-]+',v)
  fields+=['-e',k,v]
 return fields+[app+'/app.vivy.android.PeerReplay']
def result(out):
 m=re.search('INSTRUMENTATION_RESULT: result=([^\\r\\n]+)',out)
 if not m:
  log('parse error',re.findall(r'error=([A-Za-z0-9.]+)',out))
  raise ValueError()
 return m[1].strip()
def run(w,mode,expect=None,**args):
 r=result(adb(w,*instr(mode,**args)))
 log(w,mode,'public ID received' if mode=='id' else r)
 if expect is not None:assert r==expect,(expect,r)
 return r
def counts(n):
 run(S,'count',str(n));run(C,'count','0')
def swap(label,rx,tx,n,mode='receive',task='Iris1100-A',project='Iris',**extra):
 log(label)
 proc=sp.Popen(['adb','-s',S,*instr(mode)],stdout=sp.PIPE,stderr=sp.STDOUT,text=True)
 q=queue.Queue()
 def read():
  for line in proc.stdout:q.put(line)
  q.put(None)
 threading.Thread(target=read,daemon=True).start()
 lines=[]
 while True:
  line=q.get(timeout=14)
  if line is None: raise RuntimeError('no listener')
  lines.append(line)
  if 'phase=listening' in line:break
 got=run(C,'send',task=task,project=project,**extra)
 proc.wait(timeout=25)
 while True:
  line=q.get(timeout=2)
  if line is None:break
  lines.append(line)
 received=result(''.join(lines));log(S,mode,received)
 assert (received,got)==(rx,tx), (label,received,got,rx,tx)
 counts(n)
def suite():
 client=run(C,'id');server=run(S,'id');assert client!=server
 counts(0)
 run(C,'send','denied',task='Iris1100-A',project='Iris')
 run(C,'approve','approved',peer=server)
 swap('receiver not paired','denied','unconfirmed',0)
 run(S,'approve','approved',peer=client)
 a='Iris:Iris1100-A:1'
 swap('receiver commits; return lost','dropped:'+a,'unconfirmed',1,mode='drop')
 for w in C,S:
  adb(w,'shell','am','force-stop',app)
  assert not adb(w,'shell','pidof '+app+' || true')
 log('stopped both fixture processes')
 assert run(S,'id')==server and run(C,'id')==client
 swap('replay same id',a,a,1)
 swap('changed project','scope_changed','scope_changed',1,project='IrisNext')
 swap('wrong recipient','wrong_target','wrong_target',1,task='Iris1100-B',target=client)
 swap('unsupported capability','unsupported','unsupported',1,task='Iris1100-B',capability='fixture.unknown')
 b='Iris:Iris1100-B:2'
 swap('different task',b,b,2,task='Iris1100-B')
 run(S,'revoke','revoked')
 swap('server revoked fresh task','denied','unconfirmed',2,task='Iris1100-C')
 swap('server revoked prior task','denied','unconfirmed',2)
 run(C,'revoke','revoked')
 run(C,'send','denied',task='Iris1100-C',project='Iris')
 counts(2)
 log('PASS')
hashval=hashlib.sha256(apk.read_bytes()).hexdigest()
for w,name in [(C,client_name),(S,server_name)]:
 assert adb(w,'emu','avd','name').splitlines()[0].strip()==name
 assert adb(w,'shell',"dumpsys account | grep 'Accounts:' | head -1")=='Accounts: 0'
 assert not adb(w,'shell','pm list packages '+app)
 log(w,name,'no accounts/fixture')
assert dst not in adb(C,'reverse','--list')
assert not any(line.startswith(S+' ') and dst in line for line in adb(S,'forward','--list').splitlines())
for w in [C,S]:
 assert 'Success' in adb(w,'install','--no-incremental',str(apk))
 base=adb(w,'shell','pm','path',app).split(':',1)[1]
 assert adb(w,'shell','sha256sum',base).split()[0]==hashval
 log(w,'APK',hashval)
port=adb(S,'forward','--no-rebind','tcp:0',dst)
assert port.isdigit()
mapped='tcp:'+port
try:
 lines=sp.check_output(['lsof','-nPiTCP:'+port,'-sTCP:LISTEN'],text=True).splitlines()[1:]
 assert lines and all('127.0.0.1:'+port+' (LISTEN)' in line for line in lines)
 log('temporary mac loopback only',port)
 adb(C,'reverse','--no-rebind',dst,mapped)
 try:suite()
 finally:
  if any(line.split()[-2:]==[dst,mapped] for line in adb(C,'reverse','--list').splitlines()): adb(C,'reverse','--remove',dst)
  log('client clear',dst not in adb(C,'reverse','--list'))
finally:
 if any(line.split()==[S,mapped,dst] for line in adb(S,'forward','--list').splitlines()):adb(S,'forward','--remove',mapped)
 log('server clear',mapped not in adb(S,'forward','--list'))
