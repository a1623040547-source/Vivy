import tomllib,pathlib,subprocess,concurrent.futures,tarfile
P=pathlib.Path
pkgs=tomllib.loads(P("upstream/codex-rs/Cargo.lock").read_text())["package"]
def fetch(url):
 repo=url.split('github.com/')[1].split('?')[0].removesuffix('.git')
 rev=url.split('#')[1]
 a=P('archives')/(rev+'.tar.gz')
 d=P('gitdeps')/rev
 if (d/'ok').exists():return
 try:
  subprocess.run(['curl','-fsSL','--retry','1','--max-time','180',f'https://codeload.github.com/{repo}/tar.gz/{rev}','-o',a],check=True)
  d.mkdir(parents=True,exist_ok=True)
  with tarfile.open(a) as t:t.extractall(d,filter='data')
  (d/'ok').touch()
  print(repo,'ok',flush=True)
 except Exception as e:print(repo,e,flush=True)
with concurrent.futures.ThreadPoolExecutor(5) as ex:list(ex.map(fetch,set(p["source"] for p in pkgs if p.get("source","").startswith("git+"))))
