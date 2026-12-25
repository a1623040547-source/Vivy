import tomllib,pathlib,hashlib,subprocess,json,concurrent.futures,tarfile,os
P=pathlib.Path
pkgs=tomllib.loads(P("upstream/codex-rs/Cargo.lock").read_text())["package"]
P("vendor").mkdir(exist_ok=True)
P("archives").mkdir(exist_ok=True)
def fetch(p):
 n,v=p["name"],p["version"]
 name=f'{n}-{v}'
 dest=P('vendor')/name
 if (dest/'.cargo-checksum.json').exists():return
 a=P('archives')/(name+'.crate')
 try:
  if not a.exists() or hashlib.sha256(a.read_bytes()).hexdigest()!=p["checksum"]:
   subprocess.run(['curl','-fsSL','--retry','1','--max-time','60',f'https://static.crates.io/crates/{n}/{name}.crate','-o',a],check=True,stderr=None)
  assert hashlib.sha256(a.read_bytes()).hexdigest()==p['checksum']
  with tarfile.open(a) as t:t.extractall('vendor',filter='data')
  (dest/'.cargo-checksum.json').write_text(json.dumps(dict(package=p["checksum"],files={})))
 except Exception as e:print(name,str(e)[:65],flush=True)
with concurrent.futures.ThreadPoolExecutor(6) as ex:list(ex.map(fetch,[p for p in pkgs if p.get("checksum")]))
