"""Summarize host-validated test receipts. No access to sessions, model bodies or keys."""
from pathlib import Path
import json, hashlib, csv, sys
read=lambda p:json.loads(p.read_text())
writer=csv.writer(sys.stdout)
writer.writerow('binary sha256 page apk elf installedCode residualData runs calls initMedian threadMedian turnMedian rssMedianKB peakMedianKB'.split())
for package in ['codex-app-server','port-lite']:
    root=Path('optimized')/package
    apk=root/'lab.apk'
    digest=hashlib.sha256(apk.read_bytes()).hexdigest()
    for serial in ['emulator-5584','emulator-5586']:
        d=root/serial
        m=read(d/'summary.json')
        perf=read(d/'idle.json')
        size=m['size']
        assert size['apk']==apk.stat().st_size and size['page']==(4096 if serial=='emulator-5584' else 16384)
        assert (m['count'],m['calls'])==(39,146)
        assert m['stats']['base']['passed']==12 and m['stats']['candidate']['passed']==14
        assert perf['samples']==11
        assert (d/'install.log').read_text().count('PASS=true')==1
        writer.writerow([package,digest,*[size[k] for k in ('page','apk','elf','appBytes','dataBytes')],
                         m['count'],m['calls'],*[perf[k]['median'] for k in ('initMs','threadMs','elapsed','rss','peak')]])
