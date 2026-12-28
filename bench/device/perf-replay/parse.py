import json,re,sys,pathlib,math,csv
w=csv.writer(sys.stdout)
w.writerow("run step visibleMs cpuMs minorFault majorFault pssKiB frames p95ms maxFrameMs over50ms".split())
for name in sys.argv[1:]:
 for l in pathlib.Path(name).read_text().splitlines():
  m=re.search(r"obs=(\w+) visibleMs=(\d+) pssKiB=(\d+)(?: cpuMs_minor_major=(\[[^\]]*\]) framesMs=(\[[^\]]*\]))?",l)
  if not m:continue
  step,lat,pss,cpu,fs=m.groups()
  frames=json.loads(fs or "[]")
  w.writerow([name,step,lat,*(json.loads(cpu or '["","",""]')),pss,len(frames),frames[math.ceil(.95*len(frames))-1] if frames else '',max(frames or [0]),sum(v>50 for v in frames)])
