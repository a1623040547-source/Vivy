"""Offline model tape for a disposable test-only copy with the public development identity."""
from pathlib import Path
if Path.cwd().name != 'fixture' or (Path.cwd()/'.git').exists() or Path(__file__).resolve().parent.parent == Path.cwd():
 raise SystemExit('Requires an isolated fixture copy')
if Path('development/public-dev.p12').read_bytes() != (Path(__file__).resolve().parents[1]/'development/public-dev.p12').read_bytes():
 raise SystemExit('Unexpected test identity')
p=Path('android/kernel/Gateway.java')
s=p.read_text().replace('return context.getSharedPreferences("vault", 0).getString("model", "");','return "fixture";').replace('JSONObject config() throws Exception {','''JSONObject config() throws Exception {
    if (modelRevision().equals("fixture")) return new JSONObject("{url:'https://api.deepseek.com/chat/completions',model:'deepseek-chat',token:'ONLY_SYNTHETIC'}");''')
start=s.index('    HttpsURLConnection h =',s.index('private byte[] exchange('))
end=s.index('  PromptCache promptCache()',start)
s=s[:start]+'''    try(java.net.Socket socket=new java.net.Socket("127.0.0.1",38468)){
      socket.setSoTimeout(125000);
      java.io.DataOutputStream out=new java.io.DataOutputStream(socket.getOutputStream());
      byte[] content=obj.toString().getBytes("UTF-8");
      out.writeInt(content.length);out.write(content);out.flush();
      java.io.DataInputStream in=new java.io.DataInputStream(socket.getInputStream());
      int n=in.readInt();if(n<0||n>512000)throw new IOException();
      byte[] b=new byte[n];in.readFully(b);return b;
    }
  }

'''+s[end:]
p.write_text(s)
p=Path('android/kernel/NativeCodex.java')
p.write_text(p.read_text().replace('return reply;', 'android.util.Log.i("Lab68","core "+step+" "+reply.action.getString("op")); return reply;'))
