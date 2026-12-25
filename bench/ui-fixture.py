"""Offline model tape for a disposable test-only copy with a separate development pin."""
from pathlib import Path
if Path.cwd().name != 'fixture' or (Path.cwd()/'.git').exists() or Path(__file__).resolve().parent.parent == Path.cwd():
 raise SystemExit('Requires an isolated fixture copy')
if '97ac564e55a34697a3604a27c9e9d9e1a2505c79a0e2426e1989c7d60a9220ab' not in Path('android/compiler/DeviceSigner.java').read_text():
 raise SystemExit('Unexpected test identity')
p=Path("android/kernel/Gateway.java")
s=p.read_text().replace('return context.getSharedPreferences("vault", 0).getString("model", "");','return "fixture";').replace('JSONObject config() throws Exception {','''JSONObject config() throws Exception {
    if (modelRevision().equals("fixture")) return new JSONObject("{url:'https://example.invalid',model:'mock'}");''')
s=s.replace('  Reply decide(','''  static int index = 0;
  Reply decide(''').replace('return complete(cfg, modelId(cfg), prompt, cache, image, false);','''String[] rows={
      "{op:'read',paths:['missing/not-found.java'],start:1,end:2}",
      "{op:'read',paths:['application/presentation/screen.json'],start:1,end:12}",
      "{op:'plan',steps:['Read configuration','Change placeholder','Verify preview'],acceptance:['Message Lab appears in the empty composer']} ",
      "{op:'read',path:'application/presentation/screen.json'}",
      "{op:'patch',path:'application/presentation/screen.json',find:'Message Vivy',replace:'Message Lab',checks:[{op:'expect',selector:'requirement',text:'Message Lab',criterion:1}],liveChecks:[{op:'expect',selector:'requirement',text:'Message Lab',criterion:1}],finish:true,summary:'Updated placeholder.'}",
      "{op:'finish',summary:'Updated placeholder.'}",
      "{op:'answer',text:'Read complete.'}"};
    String state=prompt.toString();
    android.util.Log.i("VivyTest","model step="+index+" missing="+state.contains("No file")+" read="+state.contains("Message Vivy")+" patched="+state.contains("Message Lab"));
    if (index==1 && !state.contains("No file") || index==2 && !state.contains("Message Vivy")) throw new ModelFailure("protocol");
    return new Reply(new JSONObject(rows[Math.min(index++,6)]),new JSONObject());''')
p.write_text(s)
p=Path("android/kernel/NativeCodex.java")
p.write_text(p.read_text().replace('if (invoking) throw error;', 'android.util.Log.i("VivyTest","failure "+error.getClass().getSimpleName()+" "+java.util.Arrays.toString(error.getStackTrace())); if (invoking) throw error;').replace('return reply;', 'android.util.Log.i("VivyTest","approved "+step+" "+reply.action.getString("op")); return reply;'))

p=next(Path('android').rglob("Versions.java"))
p.write_text(p.read_text().replace("    draft = next;",'    draft = next; android.util.Log.i("VivyTest","persisted="+store.read(get("draft","").substring(EnvironmentStore.PREFIX.length())).getString("application/presentation/screen.json").contains("Message Lab"));'))
