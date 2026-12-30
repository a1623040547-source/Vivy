package app.vivy.android;

class PeerDraftTest {
  public static void main(String[] args) throws Exception {
    var note=PeerDraft.create("Review the layout / 复核布局");
    String wire=note.wire();
    assert PeerDraft.parse(wire).equals(note);
    assert wire.equals("Vivy draft 1 / "+note.id()+"\n"+note.text());
    for(String invalid:new String[]{"","plain",wire+"\nrun",wire+"\u202e",wire+"\0",wire+"\ud800",
        wire.replace(note.id(),"remote"),wire.replace("draft 1","draft 2"),wire+"x".repeat(401)})
      assert PeerDraft.parse(invalid)==null;
    assert PeerDraft.valid("a".repeat(400));
    System.out.println("PASS single untrusted plain-text envelope; no implicit target or instructions");
    for(int n=0;n<10;n++){
      Fixture f=new Fixture();
      switch(n){
        case 0 -> f.thread="B";
        case 1 -> f.path="/local/app";
        case 2 -> f.store.put("context.id","B");
        case 3 -> f.draft="mine";
        case 4 -> f.store.put("composer","mine");
        case 5 -> f.attached=true;
        case 6 -> f.rows=2;
        case 7 -> f.running=true;
        case 8 -> f.visible=false;
        case 9 -> f.trial=true;
      }
      var before=java.util.Map.copyOf(f.store);
      String draft=f.draft;
      assert f.importPeerDraft("A","/vivy",0,note).equals("blocked");
      assert before.equals(f.store)&&draft.equals(f.draft);
    }
    System.out.println("PASS ten stale, occupied and non-foreground cases preserve original content");
    Fixture f=new Fixture();f.failed=true;
    try { f.importPeerDraft("A","/vivy",0,note);throw new AssertionError(); }
    catch(IllegalStateException expected){assert f.store.size()==1 && f.draft.isEmpty();}
    f.failed=false;
    f.queueInput();
    assert f.importPeerDraft("A","/vivy",0,note).equals("saved");
    f.pending.run();
    assert f.draft.equals(note.text())&&f.store.get("composer").equals(note.text());
    String key="peer.accepted:"+note.id();
    assert f.store.get(key).equals("A");
    Fixture restarted=new Fixture();restarted.store=f.store;restarted.store.remove("composer");
    restarted.thread="B";restarted.store.put("context.id","B");
    assert restarted.importPeerDraft("B","/vivy",0,new PeerDraft.Note(note.id(),"changed")).equals("duplicate");
    assert restarted.draft.isEmpty()&&restarted.store.get(key).equals("A");
    System.out.println("PASS atomic failure, older empty save, local ownership, restart and duplicate across chats");
  }
}
