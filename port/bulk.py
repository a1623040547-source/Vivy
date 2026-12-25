exec(open('src/port/vendor.py').read().split('with concurrent')[0])
missing=[p for p in pkgs if p.get('checksum') and not (P('vendor')/(p['name']+'-'+p['version'])/'.cargo-checksum.json').exists()]
print(len(missing),flush=True)
for i in range(0,len(missing),30):
 args=['curl','-Z','--parallel-max','4','--max-time','60','-fsSL']
 batch=missing[i:i+30]
 for p in batch:
  n=p['name']; name=n+'-'+p['version']+'.crate'
  args.extend([f'https://static.crates.io/crates/{n}/{name}','-o','archives/'+name+'.bulk'])
 subprocess.run(args)
 for p in batch:
  a=P('archives')/(p['name']+'-'+p['version']+'.crate.bulk')
  if a.exists() and hashlib.sha256(a.read_bytes()).hexdigest()==p['checksum'] and not (P('vendor')/a.name[:-11]/'.cargo-checksum.json').exists():
   a.replace(a.with_suffix(''));fetch(p)
 print(i,len(list(P('vendor').iterdir())),flush=True)
