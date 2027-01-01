package app.vivy.android;

import java.io.IOException;
import org.json.*;

final class WorkspaceTransferTest {
  interface Attempt { void run() throws Exception; }
  static void rejected(Attempt action)throws Exception {
    try { action.run(); throw new AssertionError("unexpected handoff"); }
    catch(IOException expected) {}
  }
  static void check(boolean ok){if(!ok)throw new AssertionError();}
  static JSONObject project(String pkg)throws Exception{
    return new JSONObject().put("name","Notebook").put("packageId",pkg);
  }
  public static void main(String[] args)throws Exception {
    JSONObject source=new JSONObject().put("thread","A").put("taskId","request").put("status","Running")
        .put("base",7).put("targetId","/vivy");
    JSONObject mount=new JSONObject().put("session","A").put("path","/vivy").put("id","/vivy");
    // Serialized parked state still owns the request, regardless of which chat is visible.
    JSONObject planning=new JSONObject(source.toString()).put("planMode",true);
    WorkspaceTransfer.requireOwner(planning,"A","request",7,mount,"/vivy",true,true,WorkspaceTransfer.Operation.READ_SOURCE);
    rejected(()->WorkspaceTransfer.requireOwner(planning,"A","request",7,mount,"/vivy",true,true,WorkspaceTransfer.Operation.CREATE_PROJECT));
    rejected(()->WorkspaceTransfer.requireOwner(planning,"A","request",7,mount,"/vivy",true,false,WorkspaceTransfer.Operation.READ_SOURCE));
    rejected(()->WorkspaceTransfer.requireOwner(planning,"B","request",7,mount,"/vivy",true,true,WorkspaceTransfer.Operation.READ_SOURCE));
    WorkspaceTransfer.requireOwner(new JSONObject(source.toString()),"A","request",7,mount,"/vivy",true,true,WorkspaceTransfer.Operation.CREATE_PROJECT);
    rejected(()->WorkspaceTransfer.requireOwner(source,"B","request",7,mount,"/vivy",true,true,WorkspaceTransfer.Operation.CREATE_PROJECT));
    rejected(()->WorkspaceTransfer.requireOwner(source,"A","replacement",7,mount,"/vivy",true,true,WorkspaceTransfer.Operation.CREATE_PROJECT));
    rejected(()->WorkspaceTransfer.requireOwner(source,"A","request",8,mount,"/vivy",true,true,WorkspaceTransfer.Operation.CREATE_PROJECT));
    rejected(()->WorkspaceTransfer.requireOwner(source,"A","request",7,mount,"/local/changed",true,true,WorkspaceTransfer.Operation.CREATE_PROJECT));
    rejected(()->WorkspaceTransfer.requireOwner(source,"A","request",7,mount,"/vivy",false,true,WorkspaceTransfer.Operation.CREATE_PROJECT));
    rejected(()->WorkspaceTransfer.requireOwner(source,"A","request",7,mount,"/vivy",true,false,WorkspaceTransfer.Operation.CREATE_PROJECT));
    JSONObject first=WorkspaceTransfer.creation("A","request",project("org.example.notes"),null);
    rejected(()->WorkspaceTransfer.brief(new JSONObject(),"that one","A",3,"request","/vivy"));
    JSONObject args1=new JSONObject().put("summary","that  one");
    rejected(()->WorkspaceTransfer.brief(args1,"that one","A",3,"request","/vivy"));
    args1.put("summary","Retain approved dimensions. Compare the revised chart against figures.csv.");
    JSONObject brief=WorkspaceTransfer.brief(args1,"that one","A",3,"request","/vivy");
    check(brief.getString("turnId").equals("A/3"));
    JSONObject read=new JSONObject().put("ref","hash/3/1").put("sha256","a".repeat(64));
    brief.put("imports",new JSONArray().put(read));
    JSONObject state=new JSONObject(WorkspaceTransfer.continuation("A\nB",new JSONObject().put("path","/project")
        .put("brief",brief).put("progress",new JSONObject().put("created",new JSONArray("[1]")))).split("\n")[0]);
    check(state.getString("user_request").equals("A\nB") && state.getJSONObject("workspace_receipt").getJSONArray("created").getInt(0)==1);
    check(state.getJSONObject("workspace_receipt").getString("opened").equals("/project"));
    JSONObject file=new JSONObject().put("text","only file data").put("next",50);
    WorkspaceTransfer.markSource(file,new JSONObject().put("offset",7));
    check(file.getString("text").equals("only file data") && !file.toString().contains("A\\nB"));
    check(file.getJSONObject("source").getLong("offset")==7 && file.getJSONObject("source").getBoolean("hasMore"));
    JSONObject missing=new JSONObject().put("error","not_attached");
    WorkspaceTransfer.markSource(missing,read);
    check(!missing.has("source"));
    check(state.getJSONObject("available_inputs").getJSONArray("attachment_read").getJSONObject(0).similar(read));
    check(WorkspaceTransfer.resolveImport(brief,read,"B").thread().equals("A"));
    check(WorkspaceTransfer.resolveImport(brief,new JSONObject(read.toString()).put("ref","hash/2/1"),"B").thread().equals("B"));
    check(WorkspaceTransfer.resolveImport(brief,new JSONObject(read.toString()).put("sha256","b".repeat(64)),"B").thread().equals("B"));
    JSONObject digest=new JSONObject().put("sha256","a".repeat(64)).put("mode","text");
    var inferred=WorkspaceTransfer.resolveImport(brief,digest,"B");
    check(inferred.thread().equals("A") && inferred.args().getString("ref").equals("hash/3/1"));
    check(!digest.has("ref") && inferred.args().getString("mode").equals("text"));
    check(WorkspaceTransfer.resolveImport(null,digest,"B").thread().equals("B"));
    JSONObject aliases=new JSONObject(brief.toString());
    aliases.getJSONArray("imports").put(new JSONObject(read.toString()).put("ref","hash/3/2"));
    var ambiguous=WorkspaceTransfer.resolveImport(aliases,digest,"B");
    check(ambiguous.problem().getString("error").equals("ambiguous_attachment"));
    check(ambiguous.problem().getJSONArray("choices").length()==2);
    check(WorkspaceTransfer.resolveImport(aliases,read,"B").thread().equals("A"));
    check(WorkspaceTransfer.resolveImport(brief,new JSONObject(digest.toString()).put("ref",""),"B").thread().equals("B"));
    JSONObject moved=WorkspaceTransfer.advance(null,"request","/vivy",first);
    String path=first.getString("path"),chat=first.getString("session");
    JSONObject link=new JSONObject().put("recipient","child").put("progress",moved);
    link.put("from","A").put("path","/vivy").put("task","request").put("brief",brief);
    check(WorkspaceTransfer.accepted(new JSONObject(link.toString()),chat,"child",path).getString("summary").equals(args1.getString("summary")));
    check(WorkspaceTransfer.accepted(link,chat,"unrelated",path)==null);
    rejected(()->WorkspaceTransfer.accepted(link,chat,"child","/foreign"));
    rejected(()->WorkspaceTransfer.accepted(new JSONObject(link.toString()).put("from","foreign"),chat,"child",path));
    JSONObject active=WorkspaceTransfer.active(new JSONObject(link.toString()),chat,"child",path);
    check("request".equals(active.getString("rootTask")));
    check(WorkspaceTransfer.createdPackage(active,"org.example.notes")!=null);
    check(WorkspaceTransfer.createdPackage(active,"org.example.different")==null);
    check(WorkspaceTransfer.createdPackage(null,"org.example.notes")==null);
    check("org.example.notes".equals(WorkspaceTransfer.completed(active,"").getString("packageId")));
    rejected(()->WorkspaceTransfer.creation(chat,"child",project("org.example.changed"),active));
    rejected(()->WorkspaceTransfer.advance(null,"foreign","/vivy",first));
    rejected(()->WorkspaceTransfer.active(link,"foreign","child",path));
    rejected(()->WorkspaceTransfer.active(link,chat,"child","/local/org.changed"));
    rejected(()->WorkspaceTransfer.advance(active,"child",path,new JSONObject(first.toString()).put("sourceTask","child")));
    // A user can request a fresh chat at the same path, but replay cannot open a third.
    JSONObject open=new JSONObject().put("path",path).put("session","second").put("sourceTask","new");
    JSONObject samePath=WorkspaceTransfer.advance(null,"new",path,open);
    rejected(()->WorkspaceTransfer.advance(samePath,"new",path,open));
    // Same display name and chat, genuinely new request.
    JSONObject fresh=WorkspaceTransfer.active(link,chat,"next",path);
    check(fresh==null);
    check(WorkspaceTransfer.creation(chat,"next",project("org.example.other"),fresh).has("created"));
    // Opening a subfolder inherits the receipt. Another requested deliverable can be created there.
    JSONObject hop=new JSONObject().put("sourceTask","child").put("path",path+"/src").put("session","C");
    JSONObject nested=WorkspaceTransfer.advance(active,"child",path,hop);
    check(WorkspaceTransfer.completed(nested,"")!=null);
    JSONObject next=WorkspaceTransfer.creation("C","nested",project("org.example.reader").put("additional","reader"),nested);
    JSONObject both=WorkspaceTransfer.advance(nested,"nested",path+"/src",next);
    check(both.getJSONArray("created").length()==2 && active.getJSONArray("created").length()==1);
    rejected(()->WorkspaceTransfer.creation("D","child2",project("org.example.reader2").put("additional","reader"),both));
    NativeTools tools=new NativeTools(true,true,false,new JSONArray());
    for(int i=0;i<tools.definitions.length();i++){
      JSONObject tool=tools.definitions.getJSONObject(i);
      if(!tool.getString("name").matches("workspace_open|workspace_create_android"))continue;
      JSONObject properties=tool.getJSONObject("inputSchema").getJSONObject("properties");
      check(properties.getJSONObject("summary").getInt("maxLength")==2400);
      check(properties.getJSONObject("imports").getJSONObject("items").getString("type").equals("string"));
    }
    tools.workspace=new JSONObject().put("path",path).put("progress",active);
    tools.workspace.put("brief",brief);
    NativeTools limited=new NativeTools(false,true,false,new JSONArray());
    limited.workspace=tools.workspace;
    JSONObject redacted=new JSONObject().put("tools",new JSONArray(limited.definitions.toString()));
    limited.scope(redacted);
    check(!redacted.getString("instructions").contains("figures.csv") && !redacted.getString("instructions").contains("hash/3/1"));
    JSONObject request=new JSONObject().put("tools",new JSONArray(tools.definitions.toString()));
    tools.scope(request);
    String notes=request.getString("instructions");
    check(notes.contains("figures.csv"));
    check(notes.contains("org.example.notes") && notes.contains("remaining work") && !notes.contains("For a new independent app"));
    System.out.println("Workspace creation receipts, replay, stale ownership, nested and fresh tasks passed");
  }
}
