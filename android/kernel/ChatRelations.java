package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONArray;

/** On-demand navigation projection. Call off the UI thread, once per directory snapshot.
 * Only durable Vivy chats can be targets. Agent paths and scheduler IDs are not chat IDs. */
final class ChatRelations {
  enum Kind { ROOT, DELEGATION, HANDOFF, REPAIR }
  static final int MAX_DEPTH = 32;
  private static final int BATCH = 128;
  static final class Row {
    final String id, parent, path;
    final Kind kind;
    final int depth;
    Row(Node n,int depth) {
      this.id=n.id; this.parent=n.parent; this.path=n.path; this.kind=n.kind; this.depth=depth;
    }
  }
  private static final class Node {
    final String id, path, target, project;
    String parent="";
    Kind kind=Kind.ROOT;
    Node(String id,String scope,String stored) throws java.io.IOException {
      this.id=id;
      WorkspacePath p=WorkspacePath.resolve(stored);
      path=p.path;
      project=p.host()?"":SessionLog.id(scope+"/"+p.project);
      target=p.host()?path:scope+"/"+p.project+path.substring(p.mount.length());
      if(!p.host() && scope.isEmpty())throw new java.io.IOException("Unbound project");
    }
  }
  private final Map<String,Node> nodes=new LinkedHashMap<>();
  private final Set<String> invalid=new HashSet<>();
  private final Map<String,List<Node>> children=new HashMap<>();
  private ChatRelations(){}

  // The mounted conversation lives in kv, not chat_state. Read both in one statement.
  // Private orders are marked excluded without retrieving their goals or identities.
  private static final String LINKS =
      "WITH links(id,kind,a,b,d,e) AS ("
      +"SELECT thread,'handoff',v,'','','' FROM chat_state WHERE k='workspace.link' "
      +"UNION ALL SELECT coalesce((SELECT v FROM kv WHERE k='context.id'),'initial'),'handoff',v,'','','' FROM kv WHERE k='workspace.link' "
      +"UNION ALL SELECT reader,'repair',source,job,project,cast(seq AS TEXT) FROM repair_link "
      +"UNION ALL SELECT o.thread,CASE WHEN o.state='accepted' AND substr(o.room,1,5)='chat/' AND EXISTS("
      +"SELECT 1 FROM turns u JOIN turn_runs r ON r.thread=u.thread AND r.seq=u.seq AND r.job=o.job "
      +"WHERE u.thread=o.thread AND u.seq=1 AND u.role='user' AND u.body=o.goal AND u.startJob=o.job) "
      +"THEN 'order' ELSE 'exclude' END,o.room,o.origin,o.source,o.target FROM room_orders o WHERE o.thread IS NOT NULL) "
      +"SELECT c.id,coalesce(s.scope,''),coalesce(s.project,''),l.kind,"
      +"CASE WHEN l.kind<>'exclude' THEN l.a END,CASE WHEN l.kind<>'exclude' THEN l.b END,"
      +"CASE WHEN l.kind<>'exclude' THEN l.d END,CASE WHEN l.kind<>'exclude' THEN l.e END,t.startProject,t.startJob "
      +"FROM links l JOIN chats c ON c.id=l.id LEFT JOIN space_context s ON s.thread=c.id "
      +"LEFT JOIN turns t ON t.thread=c.id AND t.seq=1 AND t.role='user' "
      +"WHERE NOT EXISTS(SELECT 1 FROM room_agents WHERE thread=c.id) "
      +"ORDER BY c.updated DESC,c.rowid DESC";

  // Never infer a public orphan from a missing private parent. Room identities
  // and the scope of forgotten orders survive deletion of the chat itself.
  private static final String PRIVATE =
      "WITH RECURSIVE hidden(id) AS (SELECT thread FROM room_agents "
      +"UNION SELECT thread FROM room_orders WHERE thread IS NOT NULL AND substr(room,1,5) IS NOT 'chat/' "
      +"UNION SELECT o.thread FROM room_orders o JOIN hidden h ON o.room='chat/'||h.id WHERE o.thread IS NOT NULL) "
      +"SELECT id FROM hidden";

  private static final String SOURCES =
      " SELECT c.id,coalesce(s.scope,''),coalesce(s.project,''),u.startProject,r.status,cast(r.seq AS TEXT),"
      +"CASE WHEN r.status='Transferred' THEN r.activity END,w.pos "
      +"FROM wanted w LEFT JOIN chats c ON c.id=w.id LEFT JOIN space_context s ON s.thread=c.id "
      +"LEFT JOIN turn_runs r ON r.thread=c.id AND r.job=w.job "
      +"LEFT JOIN turns u ON u.thread=r.thread AND u.seq=r.seq AND u.role='user' AND u.startJob=r.job "
      +"ORDER BY w.pos";

  private static final class Link {
    final Node child;
    final String parent,job,path,project,seq;
    Link(Node child,String parent,String job,String path,String project,String seq){
      this.child=child;this.parent=parent;this.job=job;this.path=path;this.project=project;this.seq=seq;
    }
  }

  private static Node node(Cursor c) throws java.io.IOException {
    return new Node(c.getString(0),c.getString(1),c.getString(2));
  }
  private static Link link(Cursor c,Node child) throws JSONException,java.io.IOException {
    for(int i=4;i<=7;i++)if(c.isNull(i))return null;
    String parent,job,path=null;
    switch(c.getString(3)){
      case "order": {
        JSONObject src=new JSONObject(c.getString(6)), dest=new JSONObject(c.getString(7));
        parent=src.getString("thread"); job=src.getString("sourceUid");
        String slot=src.getString("slot");
        if(slot.isBlank() || !("chat/"+parent).equals(c.getString(4)) || !(job+"/"+slot).equals(c.getString(5))
            || !child.target.equals(dest.getString("id")) || !child.path.equals(dest.getString("path"))
            || c.isNull(8) || !child.project.equals(c.getString(8)))return null;
        child.kind=Kind.DELEGATION;
        break;
      }
      case "handoff": {
        JSONObject link=new JSONObject(c.getString(4)), progress=link.getJSONObject("progress");
        parent=link.getString("from"); job=link.getString("task"); path=link.getString("path");
        if(!child.id.equals(progress.getString("session")) || !child.path.equals(progress.getString("path"))
            || (!c.isNull(8) && !child.project.equals(c.getString(8)))
            || (link.has("recipient") && (c.isNull(9) || !link.getString("recipient").equals(c.getString(9)))))return null;
        child.kind=Kind.HANDOFF;
        break;
      }
      case "repair":
        parent=c.getString(4); job=c.getString(5);
        if(!WorkspacePath.HOST.equals(child.path))return null;
        child.kind=Kind.REPAIR;
        break;
      default:return null;
    }
    if(parent==null || parent.isBlank() || job==null || job.isBlank() || parent.equals(child.id))return null;
    return new Link(child,parent,job,path,child.kind==Kind.REPAIR?c.getString(6):null,
        child.kind==Kind.REPAIR?c.getString(7):null);
  }

  private boolean bind(Link link,Cursor r) throws JSONException,java.io.IOException {
      Node child=link.child;
      String parent=link.parent;
      if(invalid.contains(parent))return false;
      if(r.isNull(0)){
        // Deleting a public parent does not delete the child's own history.
        // The child binding above is valid; only the navigation edge is gone.
        child.kind=Kind.ROOT;
        return true;
      }
      Node owner=node(r);
      if(r.isNull(3) || !owner.project.equals(r.getString(3)))return false;
      if(child.kind==Kind.HANDOFF){
        if(!owner.path.equals(link.path) || !"Transferred".equals(r.getString(4)) || r.isNull(6))return false;
        JSONArray events=new JSONArray(r.getString(6));
        JSONObject end=events.getJSONObject(events.length()-1);
        if(!child.id.equals(end.optString("destination")) || !child.path.equals(end.optString("destinationPath")))return false;
      }
      if(child.kind==Kind.REPAIR && (!owner.project.equals(link.project) || !r.getString(5).equals(link.seq)))return false;
      nodes.putIfAbsent(parent,owner);
      child.parent=parent;
      return true;
  }

  // Verify source jobs in chunks. The ordinal preserves the order of siblings
  // across batches without an unbounded IN list or a query per child.
  private void resolve(SQLiteDatabase db,List<Link> pending) {
    if(pending.isEmpty())return;
    StringJoiner values=new StringJoiner(",");
    String[] args=new String[pending.size()*2];
    for(int i=0;i<pending.size();i++){
      values.add("("+i+",?,?)");
      args[i*2]=pending.get(i).parent;args[i*2+1]=pending.get(i).job;
    }
    try(Cursor r=db.rawQuery("WITH wanted(pos,id,job) AS (VALUES "+values+")"+SOURCES,args)){
      while(r.moveToNext()){
        Link link=pending.get(r.getInt(7));
        Node n=link.child;
        try{
          if(n==null){
            if(!r.isNull(0) && !invalid.contains(link.parent))nodes.putIfAbsent(link.parent,node(r));
          }else if(bind(link,r)){
            nodes.put(n.id,n);
            if(!n.parent.isEmpty())children.computeIfAbsent(n.parent,k->new ArrayList<>()).add(n);
          }else invalid.add(n.id);
        }catch(JSONException | java.io.IOException malformed){invalid.add(n==null?link.parent:n.id);}
      }
    }
    pending.clear();
  }

  static ChatRelations read(SQLiteDatabase db,Collection<String> anchors) {
    ChatRelations result=new ChatRelations();
    Set<String> linked=new HashSet<>();
    List<Link> pending=new ArrayList<>(BATCH);
    try(Cursor hidden=db.rawQuery(PRIVATE,new String[0])){
      while(hidden.moveToNext())result.invalid.add(hidden.getString(0));
    }
    try(Cursor c=db.rawQuery(LINKS,new String[0])){
      while(c.moveToNext()){
        String id=c.getString(0);
        if(result.invalid.contains(id))continue;
        if("exclude".equals(c.getString(3)) || !linked.add(id)){result.invalid.add(id);continue;}
        try {
          Link l=link(c,node(c));
          if(l==null){result.invalid.add(id);continue;}
          pending.add(l);
          if(pending.size()==BATCH)result.resolve(db,pending);
        } catch(JSONException | java.io.IOException malformed){result.invalid.add(id);}
      }
    }
    result.resolve(db,pending);
    for(String id:anchors)if(id!=null && !id.isBlank() && !result.nodes.containsKey(id) && !result.invalid.contains(id)){
      pending.add(new Link(null,id,"",null,null,null));
      if(pending.size()==BATCH)result.resolve(db,pending);
    }
    result.resolve(db,pending);
    return result;
  }

  // Plain headers have already passed the directory visibility filter. Only a
  // verified relation can introduce a header from outside the selected page.
  String root(String id) {
    if(invalid.contains(id))return null;
    if(!nodes.containsKey(id))return id;
    Node n=nodes.get(id);
    for(int depth=0;depth<=MAX_DEPTH && n!=null && !invalid.contains(n.id);depth++){
      if(n.parent.isEmpty())return n.id;
      n=nodes.get(n.parent);
    }
    return null;
  }

  boolean hasChildren(String id,int depth) {
    if(depth>=MAX_DEPTH)return false;
    for(Node child:children.getOrDefault(id,Collections.emptyList()))
      if(!invalid.contains(child.id))return true;
    return false;
  }

  Set<String> disclosure(Collection<String> reveal,Map<String,Boolean> overrides) {
    Set<String> expanded=new HashSet<>();
    for(Map.Entry<String,Boolean> entry:overrides.entrySet())
      if(entry.getValue())expanded.add(entry.getKey());
    for(Row row:flatten(reveal,Collections.emptySet()))
      if(!row.parent.isEmpty() && !Boolean.FALSE.equals(overrides.get(row.parent)))expanded.add(row.parent);
    return expanded;
  }

  /** Preserve the ancestor chain even when the search or directory page omitted it. */
  List<Row> flatten(Collection<String> anchors,Set<String> expanded){
    Set<String> roots=new LinkedHashSet<>(), required=new HashSet<>();
    for(String id:anchors){
      Set<String> chain=new HashSet<>();
      Node n=nodes.get(id);
      while(n!=null && !invalid.contains(n.id) && chain.size()<=MAX_DEPTH && chain.add(n.id)){
        if(n.parent.isEmpty()){roots.add(n.id);required.addAll(chain);break;}
        n=nodes.get(n.parent);
      }
    }
    List<Row> rows=new ArrayList<>();
    for(String root:roots)append(nodes.get(root),0,required,expanded,rows);
    return rows;
  }

  private void append(Node n,int depth,Set<String> required,Set<String> expanded,List<Row> rows){
    if(depth>MAX_DEPTH || invalid.contains(n.id))return;
    rows.add(new Row(n,depth));
    for(Node child:children.getOrDefault(n.id,Collections.emptyList()))
      if(required.contains(child.id) || expanded.contains(n.id))append(child,depth+1,required,expanded,rows);
  }
}
