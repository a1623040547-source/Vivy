package app.vivy.android;

import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.JSONObject;

/** Synthetic SQLite only. No model, workspace, UI or account required. */
public final class ChatRelationsTest {
  static SQLiteDatabase db;
  static final String APP="org.example.demo", PATH="/shared/"+APP, TARGET="treeA/"+APP;
  static void sql(String s,Object... args){db.execSQL(s,args);}
  static void chat(String id,String project){
    sql("INSERT INTO chats VALUES(?,1)",id);
    sql("INSERT INTO turns VALUES(?,1,'user','request',?,?)",id,"job-"+id,SessionLog.id(project));
    sql("INSERT INTO turn_runs VALUES(?,1,?,'Completed','[]')",id,"job-"+id);
    if(!project.isEmpty())sql("INSERT INTO space_context VALUES(?,'treeA',?)",id,APP);
  }
  static void delegated(String owner,String id,String target,String path) throws Exception {
    String job="job-"+owner;
    sql("INSERT INTO room_orders VALUES(?,?,?,?,'request',?,?,'accepted')","chat/"+owner,job+"/"+id,
        new JSONObject().put("thread",owner).put("sourceUid",job).put("slot",id).toString(),
        new JSONObject().put("id",target).put("path",path).put("revision","1").toString(),id,"job-"+id);
  }
  static void repair(String parent,String id,String project){
    sql("INSERT INTO repair_link VALUES(?,1,?,?,?)",parent,"job-"+parent,id,SessionLog.id(project));
  }
  static void expect(String id,String... path){
    List<String> ids=Collections.singletonList(id);
    List<ChatRelations.Row> rows=ChatRelations.read(db,ids).flatten(ids,Collections.emptySet());
    if(rows.size()!=path.length)throw new AssertionError(id+" count "+rows.size());
    for(int i=0;i<path.length;i++){
      ChatRelations.Row row=rows.get(i);
      if(!path[i].equals(row.id)||row.depth!=i||!row.parent.equals(i==0?"":path[i-1]))throw new AssertionError(id);
    }
  }
  public static void main(String[] args)throws Exception{
    try(SQLiteDatabase database=SQLiteDatabase.create(null)){
      db=database;
      sql("CREATE TABLE chats(id TEXT PRIMARY KEY,updated INTEGER)");
      sql("CREATE TABLE space_context(thread TEXT PRIMARY KEY,scope TEXT,project TEXT)");
      sql("CREATE TABLE room_agents(scope TEXT,thread TEXT UNIQUE)");
      sql("CREATE TABLE room_orders(room TEXT,origin TEXT,source TEXT,target TEXT,goal TEXT,thread TEXT UNIQUE,job TEXT,state TEXT)");
      sql("CREATE TABLE chat_state(thread TEXT,k TEXT,v TEXT)");
      sql("CREATE TABLE kv(k TEXT PRIMARY KEY,v TEXT)");
      sql("CREATE TABLE repair_link(source TEXT,seq INTEGER,job TEXT,reader TEXT UNIQUE,project TEXT)");
      sql("CREATE TABLE turn_runs(thread TEXT,seq INTEGER,job TEXT,status TEXT,activity TEXT,UNIQUE(thread,job))");
      sql("CREATE TABLE turns(thread TEXT,seq INTEGER,role TEXT,body TEXT,startJob TEXT,startProject TEXT,PRIMARY KEY(thread,seq))");
      chat("source","");chat("child",TARGET);chat("fix","");
      delegated("source","child",TARGET,PATH);repair("child","fix",TARGET);
      expect("fix","source","child","fix");expect("native-agent");expect("source","source");
      List<String> roots=Arrays.asList("source","child","source");
      List<ChatRelations.Row> tree=ChatRelations.read(db,roots).flatten(roots,new HashSet<>(roots));
      if(tree.size()!=3 || !tree.get(1).path.equals(PATH) || tree.get(2).kind!=ChatRelations.Kind.REPAIR)throw new AssertionError();
      ChatRelations projection=ChatRelations.read(db,Collections.emptyList());
      List<String> firstPage=Collections.singletonList("source"), match=Collections.singletonList("fix");
      if(!"source".equals(projection.root("fix")) || !projection.hasChildren("source",0)
          || projection.hasChildren("fix",2) || projection.flatten(firstPage,Collections.emptySet()).size()!=1
          || projection.flatten(firstPage,Collections.singleton("source")).size()!=2
          || projection.flatten(firstPage,projection.disclosure(match,Collections.emptyMap())).size()!=3
          || projection.flatten(firstPage,projection.disclosure(match,Collections.singletonMap("child",false))).size()!=2
          || projection.flatten(match,Collections.emptySet()).size()!=3)throw new AssertionError("drawer state");
      sql("UPDATE space_context SET scope='treeB'");expect("child");expect("fix");
      sql("UPDATE space_context SET scope='treeA'");
      sql("UPDATE room_orders SET room='ophelia/hidden'");expect("child");expect("fix");
      sql("UPDATE room_orders SET room='chat/source',state='pending'");expect("child");
      sql("UPDATE room_orders SET state='accepted',origin='wrong'");expect("child");
      sql("UPDATE room_orders SET origin='job-source/child'");
      sql("INSERT INTO room_agents VALUES('private','source')");expect("source");expect("child");expect("fix");
      chat("a","");chat("b","");repair("a","b","");repair("b","a","");expect("a");expect("b");
      chat("start","");chat("new",TARGET);
      sql("UPDATE turn_runs SET status='Transferred',activity=? WHERE thread='start'",
          "[{\"destination\":\"new\",\"destinationPath\":\""+PATH+"\"}]");
      sql("INSERT INTO kv VALUES('context.id','new')");
      sql("INSERT INTO kv VALUES('workspace.link',?)",new JSONObject().put("from","start").put("task","job-start")
          .put("recipient","job-new").put("path","/vivy").put("progress",new JSONObject().put("session","new").put("path",PATH)).toString());
      expect("new","start","new");
      sql("INSERT INTO chat_state SELECT 'new',k,v FROM kv WHERE k='workspace.link'");
      sql("DELETE FROM kv");expect("new","start","new");
      sql("UPDATE turn_runs SET activity='[]' WHERE thread='start'");expect("new");
      String[] chain=new String[ChatRelations.MAX_DEPTH+1];
      for(int i=0;i<=chain.length;i++){
        chat("t"+i,"");
        if(i>0)repair("t"+(i-1),"t"+i,"");
        if(i<chain.length)chain[i]="t"+i;
      }
      expect("t"+(chain.length-1),chain);expect("t"+chain.length);
      ChatRelations deep=ChatRelations.read(db,Collections.emptyList());
      if(deep.root("a")!=null || deep.root("child")!=null || deep.root("t"+chain.length)!=null ||
          deep.flatten(Collections.singletonList("t0"),new HashSet<>(Arrays.asList(chain))).size()!=chain.length)
        throw new AssertionError("unsafe tree");
      System.out.println("PASS scoped delegation, repair, transfer, mounted switch, ancestors, privacy, cycle and depth");
    }
  }
}
