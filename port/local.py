from pathlib import Path as P
import re,shutil,tomllib
root=P.cwd()
c=root/'local'/'codex-rs'
if not c.exists():shutil.copytree('upstream','local',symlinks=True,ignore=shutil.ignore_patterns('target'))
deps={}
for f in P('gitdeps').rglob('Cargo.toml'):
 try:n=tomllib.loads(f.read_text())['package']['name']
 except:continue
 if n in ['crossterm','nucleo','h3','h3-quinn','v8','runfiles','mxc-sdk','rmcp','tokio-tungstenite','tungstenite']:deps[n]=f.parent.resolve()
for f in [c/'Cargo.toml',c/'tcp-tunnel'/'Cargo.toml']:
 f.write_text(re.sub(r'(?m)^([\w-]+) = \{ git = "[^"]+", rev = "[^"]+"',lambda m:m[1]+' = { path = "'+str(deps[m[1]])+'"',f.read_text()))
f=deps['tokio-tungstenite']/'Cargo.toml'
f.write_text(re.sub('git = ".*"\nrev = ".*"','path = "'+str(deps['tungstenite'])+'"',f.read_text()))
f=c/'Cargo.lock'
f.write_text(re.sub('source = "git[^"]+"\n','',f.read_text()))
(c/'.cargo/config.toml').write_text((root/'upstream/codex-rs/.cargo/config.toml').read_text()+'\n[source.crates-io]\nreplace-with="vend"\n[source.vend]\ndirectory="'+str(root/'vendor')+'"\n')
