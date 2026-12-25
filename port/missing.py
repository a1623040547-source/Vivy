exec(open('src/port/vendor.py').read().split('with concurrent')[0])
missing=[p for p in pkgs if p.get('checksum') and not (P('vendor')/(p['name']+'-'+p['version'])/'.cargo-checksum.json').exists()]
from collections import Counter
print(len(missing),Counter(p['name'][0] for p in missing))
if os.environ.get("FETCH"):
 with concurrent.futures.ThreadPoolExecutor(6) as ex:list(ex.map(fetch,reversed(missing)))
