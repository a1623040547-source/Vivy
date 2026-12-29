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
  private static final int MAX_LINKS = 2048;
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
  final boolean overflow;
  private ChatRelations(boolean overflow){this.overflow=overflow;}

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
      +"ORDER BY c.updated DESC,c.rowid DESC LIMIT "+(MAX_LINKS+1);

  private static final String SOURCE =
      "SELECT c.id,coalesce(s.scope,''),coalesce(s.project,''),u.startProject,r.status,cast(r.seq AS TEXT),"
      +"CASE WHEN r.status='Transferred' THEN r.activity END "
      +"FROM chats c LEFT JOIN space_context s ON s.thread=c.id "
      +"LEFT JOIN turn_runs r ON r.thread=c.id AND r.job=? "
      +"LEFT JOIN turns u ON u.thread=r.thread AND u.seq=r.seq AND u.role='user' AND u.startJob=r.job "
      +"WHERE c.id=? AND NOT EXISTS(SELECT 1 FROM room_agents WHERE thread=c.id) ";

  private static Node node(Cursor c) throws java.io.IOException {
    return new Node(c.getString(0),c.getString(1),c.getString(2));
  }
  private boolean bind(SQLiteDatabase db,Cursor c,Node child) throws JSONException,java.io.IOException {
    for(int i=4;i<=7;i++)if(c.isNull(i))return false;
    String parent,job,path=null;
    switch(c.getString(3)){
      case "order": {
        JSONObject src=new JSONObject(c.getString(6)), dest=new JSONObject(c.getString(7));
        parent=src.getString("thread"); job=src.getString("sourceUid");
        String slot=src.getString("slot");
        if(slot.isBlank() || !("chat/"+parent).equals(c.getString(4)) || !(job+"/"+slot).equals(c.getString(5))
            || !child.target.equals(dest.getString("id")) || !child.path.equals(dest.getString("path"))
            || c.isNull(8) || !child.project.equals(c.getString(8)))return false;
        child.kind=Kind.DELEGATION;
        break;
      }
      case "handoff": {
        JSONObject link=new JSONObject(c.getString(4)), progress=link.getJSONObject("progress");
        parent=link.getString("from"); job=link.getString("task"); path=link.getString("path");
        if(!child.id.equals(progress.getString("session")) || !child.path.equals(progress.getString("path"))
            || (!c.isNull(8) && !child.project.equals(c.getString(8)))
            || (link.has("recipient") && (c.isNull(9) || !link.getString("recipient").equals(c.getString(9)))))return false;
        child.kind=Kind.HANDOFF;
        break;
      }
      case "repair":
        parent=c.getString(4); job=c.getString(5);
        if(!WorkspacePath.HOST.equals(child.path))return false;
        child.kind=Kind.REPAIR;
        break;
      default:return false;
    }
    if(parent==null || parent.isBlank() || job==null || job.isBlank() || parent.equals(child.id))return false;
    try(Cursor r=db.rawQuery(SOURCE,new String[]{job,parent})){
      if(!r.moveToFirst())return false;
      Node owner=node(r);
      if(r.isNull(3) || !owner.project.equals(r.getString(3)))return false;
      if(child.kind==Kind.HANDOFF){
        if(!owner.path.equals(path) || !"Transferred".equals(r.getString(4)) || r.isNull(6))return false;
        JSONArray events=new JSONArray(r.getString(6));
        JSONObject end=events.getJSONObject(events.length()-1);
        if(!child.id.equals(end.optString("destination")) || !child.path.equals(end.optString("destinationPath")))return false;
      }
      if(child.kind==Kind.REPAIR && (!owner.project.equals(c.getString(6)) || !r.getString(5).equals(c.getString(7))))return false;
      nodes.putIfAbsent(parent,owner);
      child.parent=parent;
      return true;
    }
  }

  /** Page/search anchors identify ordinary roots too. Invalid ancestry never becomes a new root. */
  static ChatRelations read(SQLiteDatabase db,Collection<String> anchors) {
    ChatRelations result=new ChatRelations(false);
    Set<String> linked=new HashSet<>();
    try(Cursor c=db.rawQuery(LINKS,new String[0])){
      int count=0;
      while(c.moveToNext()){
        if(++count>MAX_LINKS) {
          // Never flatten unverified orders (including room work) into public roots.
          ChatRelations fallback=new ChatRelations(true);
          try(Cursor links=db.rawQuery("SELECT thread FROM room_orders UNION ALL SELECT reader FROM repair_link "
              +"UNION ALL SELECT thread FROM chat_state WHERE k='workspace.link' "
              +"UNION ALL SELECT coalesce((SELECT v FROM kv WHERE k='context.id'),'initial') FROM kv WHERE k='workspace.link'",new String[0])){
            while(links.moveToNext())if(!links.isNull(0))fallback.invalid.add(links.getString(0));
          }
          return fallback;
        }
        String id=c.getString(0);
        if("exclude".equals(c.getString(3))){result.invalid.add(id);continue;}
        try {
          Node n=node(c);
          if(!linked.add(id) || !result.bind(db,c,n)){result.invalid.add(id);continue;}
          result.nodes.put(id,n);
          result.children.computeIfAbsent(n.parent,k->new ArrayList<>()).add(n);
        } catch(JSONException | java.io.IOException malformed){result.invalid.add(id);}
      }
    }
    for(String id:anchors)if(id!=null && !id.isBlank() && !result.nodes.containsKey(id) && !result.invalid.contains(id)){
      try(Cursor r=db.rawQuery(SOURCE,new String[]{"",id})){
        if(r.moveToFirst())result.nodes.put(id,node(r));
      } catch(java.io.IOException malformed){result.invalid.add(id);}
    }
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
