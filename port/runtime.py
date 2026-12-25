from pathlib import Path
import os,subprocess,re,collections
dest=Path(os.environ['VIVY_CODEX_INPUTS'])
elf=dest/'jniLibs/arm64-v8a/libvivycore.so'
elf.parent.mkdir(parents=True,exist_ok=True)
subprocess.run([os.environ['N']+'/llvm-strip','-o',elf,os.environ['REL']+'/vivy-core'],check=True)
assets=dest/'assets'
assets.mkdir(exist_ok=True)
groups=collections.defaultdict(list)
for name,version in sorted(set(re.findall(r'^([\w-]+) v([^ ]+)',Path('mobile.tree').read_text().replace('\n',' \n'),re.M))):
 d=Path('vendor')/(name+'-'+version)
 if not d.exists():continue
 for f in sorted(d.iterdir()):
  if f.is_file() and f.name.upper().startswith(('LICENCE','LICENSE','NOTICE','COPYING','COPYRIGHT','AUTHORS')):
   groups[f.read_text(errors='replace').strip()].append(d.name)
with (assets/'CODEX-NOTICES.txt').open('w') as out:
 print('OpenAI Codex f8cc658d4616a071489aa0d2d67a04b57cb20412 — Android adaptation by Vivy. See port/ for build and modifications.',file=out)
 for f in ['LICENSE','NOTICE']:print(Path('upstream',f).read_text(),file=out)
 for text,names in groups.items():print('\n',', '.join(names),'\n',text,file=out)
