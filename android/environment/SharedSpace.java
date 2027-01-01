package app.vivy.android;

import android.app.Activity;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import androidx.compose.runtime.MutableState;
import androidx.compose.runtime.SnapshotStateKt;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

final class SharedSpace {
  private static final int FOLDER = 45, IMPORT = 46, EXPORT = 47;
  private static final int ACCESS =
      Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
  private final Main a;
  private final MutableState<Integer> tick =
      SnapshotStateKt.mutableStateOf(0, SnapshotStateKt.structuralEqualityPolicy());
  private SharedPreferences prefs;
  private SQLiteDatabase db;
  private Uri uri;
  private SpaceHistory history;
  private SpaceHistory.Entry output;
  private JSONObject cachedInfo;
  private String operationScope = "";
  String name = "";
  private int statusId, skippedCount;

  String getStatus() {
    if (statusId == 0) return "";
    return statusId == R.string.vi_workspace_skipped
        ? a.getString(R.string.vi_workspace_skipped, skippedCount) : a.getString(statusId);
  }
  boolean syncing;
  private boolean again, closed;
  private final Runnable publish = () -> sync(false);

  SharedSpace(Main main) {
    a = main;
  }

  private void changed() {
    tick.setValue(tick.getValue() + 1);
  }

  int observe() {
    return tick.getValue();
  }

  boolean connected() {
    return history != null;
  }

  private boolean granted(Uri u) {
    for (UriPermission p : a.getContentResolver().getPersistedUriPermissions())
      if (p.getUri().equals(u) && p.isReadPermission() && p.isWritePermission()) return true;
    return false;
  }

  void open() {
    db = a.versions.db;
    SpaceHistory.prepare(db);
    db.execSQL("CREATE TABLE IF NOT EXISTS device_routines(name TEXT PRIMARY KEY,body TEXT NOT NULL)");
    prefs = a.getSharedPreferences("shared.space", 0);
    String id = prefs.getString("id", "");
    if (!id.isEmpty()) {
      uri = Uri.parse(prefs.getString("tree", ""));
      if (granted(uri)) {
        history = new SpaceHistory(db, id);
        name = prefs.getString("name", "Vivy");
      } else statusId = R.string.vi_workspace_expired;
    }
  }

  void close() {
    closed = true;
    a.frame.removeCallbacks(publish);
  }

  private JSONObject mountedSource;
  private SkillMounts mounts;
  private synchronized SkillMounts skillMounts() {
    JSONObject source=a.versions.live;
    if (mounts==null || mountedSource!=source) {
      mounts=new SkillMounts(source);
      mountedSource=source;
    }
    return mounts;
  }

  String chatPath(String thread,String stored) {
    if (!stored.startsWith(SkillMounts.PREFIX) || a.versions.live==null) return stored;
    return skillMounts().resolve(stored,Objects.equals(thread,a.thread) ? a.versions.draft : null);
  }

  String previousPath(String path) {
    return path.startsWith(SkillMounts.PREFIX) ? skillMounts().previous(path) : path;
  }

  String project(String thread) { return chatPath(thread,storedProject(thread)); }

  private String storedProject(String thread) {
    if (db == null || thread == null) return "";
    try (Cursor c =
        db.rawQuery("SELECT project FROM space_context WHERE thread=?", new String[] {thread})) {
      return c.moveToFirst() ? c.getString(0) : "";
    }
  }

  // Bindings are inserted once per conversation. Cache only its path, never a
  // grant, connection, files or the current revision. Don't cache rollback state.
  private String owner, boundPath;
  String currentProject() {
    if (db == null || a.thread == null || db.inTransaction()) return project(a.thread);
    if (!a.thread.equals(owner)) {
      boundPath = storedProject(a.thread);
      owner = a.thread;
    }
    return chatPath(a.thread,boundPath);
  }

  private String bound() {
    try (Cursor c =
        db.rawQuery("SELECT scope FROM space_context WHERE thread=?", new String[] {a.thread})) {
      return c.moveToFirst() ? c.getString(0) : "";
    }
  }

  private WorkspacePath cwd() throws IOException {
    return WorkspacePath.resolve(currentProject());
  }

  private SpaceHistory local() { return new SpaceHistory(db, WorkspacePath.DEVICE); }

  private SpaceHistory historyFor(WorkspacePath path) throws IOException {
    return path.local() ? local() : active();
  }

  private JSONObject filesAt(WorkspacePath path) throws Exception {
    if (path.host()) return a.versions.live;
    SpaceHistory h = historyFor(path);
    return h.data(h.one("app/" + path.project));
  }

  // Explicit selection only. Never derive a destination from the mounted chat.
  JSONObject resolveRoomTarget(String raw) throws Exception {
    if (raw.isBlank()) return null;
    WorkspacePath path=WorkspacePath.resolve(raw);
    if (!path.path.equals(raw)) return null;
    if (!path.root.isEmpty()) path.snapshot(filesAt(path));
    String suffix=path.root.isEmpty()?"":"/"+path.root.substring(0,path.root.length()-1);
    JSONObject result=new JSONObject().put("path",path.path);
    if (path.host()) return result.put("id",path.path).put("revision",Long.toString(a.versions.id));
    SpaceHistory h=historyFor(path);
    SpaceHistory.Entry e=h.one("app/"+path.project);
    return result.put("id",h.scope+"/"+path.project+suffix).put("revision",e.rev);
  }

  JSONObject documents(JSONObject target) throws Exception {
    WorkspacePath path=WorkspacePath.resolve(target.getString("path"));
    SpaceHistory h=historyFor(path);
    SpaceHistory.Entry entry=h.one("app/"+path.project);
    String suffix=path.root.isEmpty()?"":"/"+path.root.substring(0,path.root.length()-1);
    if(!(h.scope+"/"+path.project+suffix).equals(target.getString("id"))
        || !entry.rev.equals(target.getString("revision")))throw new IOException("Project changed");
    return h.data(entry);
  }

  final class ExportScope {
    private final String id = prefs == null ? "" : prefs.getString("id", "");
    private final Uri grant = uri;
    private final String path = currentProject();
    private final String binding = bound();

    String workspaceId() { return id.isEmpty() ? WorkspacePath.DEVICE : id; }

    boolean routineCurrent() {
      if (!id.isEmpty()) return current();
      return grant == null && WorkspacePath.DEVICE.equals(routineScope()) &&
          path.equals(currentProject()) && binding.equals(bound());
    }

    boolean current() {
      return !closed && grant != null && !id.isEmpty() && grant.equals(uri) &&
          id.equals(prefs.getString("id", "")) && grant.toString().equals(prefs.getString("tree", "")) &&
          path.equals(currentProject()) && binding.equals(bound()) && granted(grant);
    }

    JSONObject exchange(String action, JSONObject input,
        java.util.function.BooleanSupplier live) throws Exception {
      WorkspacePath project = WorkspacePath.resolve(path);
      if (project.local()) return new JSONObject().put("status","unavailable").put("reason","local_project");
      if (id.isEmpty() || !connected() || grant == null || !granted(grant))
        return new JSONObject().put("status","unavailable").put("reason","choose_writable_workspace");
      if (!current() || !id.equals(active().scope) || (!project.host() && !id.equals(binding)))
        throw new SecurityException();
      if (!project.host()) active().one("app/" + project.project);
      WorkspaceTree tree = routineTree();
      if (!id.equals(tree.id)) throw new SecurityException();
      return tree.exchange(project.path, action, input, () -> live.getAsBoolean() && current());
    }
  }

  ExportScope exportScope() { return new ExportScope(); }

  WorkspaceTree routineTree() throws Exception {
    String scope=active().scope;
    WorkspaceTree tree=WorkspaceTree.open(a,uri,false);
    if (!scope.equals(tree.id) || !tree.location().equals(
        a.getSharedPreferences("space.roots",0).getString(scope,""))) throw new IOException("Workspace changed");
    return tree;
  }

  // A missing grant on a configured root must not silently redirect a write.
  String routineScope() {
    if (closed || prefs == null) return "";
    if (uri == null && prefs.getString("id","").isEmpty() && prefs.getString("tree","").isEmpty())
      return WorkspacePath.DEVICE;
    return sharedScope();
  }

  private RoutineFiles deviceRoutines() throws Exception {
    RoutineFiles files=new RoutineFiles("root",WorkspacePath.DEVICE);
    try (Cursor rows=db.rawQuery("SELECT name,body FROM device_routines ORDER BY name",null)) {
      while (rows.moveToNext()) {
        String body=rows.getString(1);
        files.add(rows.getString(0)+".json",()->body);
      }
    }
    return files;
  }

  JSONObject saveRoutine(String owner,JSONObject request,String scope,java.util.function.BooleanSupplier live) throws Exception {
    if (scope.isEmpty() || !scope.equals(routineScope())) throw new SecurityException();
    if (!WorkspacePath.DEVICE.equals(scope)) {
      WorkspaceTree tree=routineTree();
      if (!scope.equals(tree.id)) throw new SecurityException();
      return tree.saveRoutine(owner,request,live);
    }
    if (!owner.equals("root")) throw new SecurityException();
    String body=RoutineFiles.candidate(request), name=request.getString("name");
    db.beginTransactionNonExclusive();
    try {
      deviceRoutines().expect(name,request.getString("digest"));
      if (!live.getAsBoolean() || !scope.equals(routineScope())) throw new SecurityException();
      db.execSQL("INSERT OR REPLACE INTO device_routines VALUES(?,?)",new Object[]{name,body});
      JSONObject result=deviceRoutines().inspect(new JSONObject().put("name",name));
      if (!live.getAsBoolean() || !scope.equals(routineScope())) throw new SecurityException();
      db.setTransactionSuccessful();
      return result;
    } finally { db.endTransaction(); }
  }

  RoutineFiles routines(String owner) throws Exception {
    if (owner.equals("root") && WorkspacePath.DEVICE.equals(routineScope())) return deviceRoutines();
    if (owner.equals("root") || owner.startsWith("skill/")) return routineTree().routines(owner);
    WorkspacePath path=WorkspacePath.resolve(owner);
    if (path.host() || !owner.equals(path.mount)) throw new IllegalArgumentException();
    SpaceHistory h=historyFor(path);
    if (owner.equals(cwd().mount) && !h.scope.equals(bound())) throw new IOException("Reconnect original workspace.");
    JSONObject source=h.data(h.one("app/"+path.project));
    RoutineFiles files=new RoutineFiles(owner,h.scope);
    for (Iterator<String> it=source.keys(); it.hasNext();) {
      String key=it.next();
      if (key.startsWith(".routine/")) files.add(key.substring(9),()->source.getString(key));
    }
    return files;
  }

  JSONObject reference(JSONObject request) throws Exception {
    String mount=request.getString("path");
    WorkspacePath path=WorkspacePath.resolve(mount);
    if(!mount.equals(path.mount))throw new WorkspaceTransfer.Refused("Use workspace_list.mount for path, with a project-relative file. A folder is not a project root.");
    if(path.host()){
      JSONObject live=a.versions.live;
      String revision=String.valueOf(a.versions.id);
      if(live!=a.versions.live)throw new IOException("Source changed");
      return SourceReference.read(request,live,revision);
    }
    SpaceHistory history=historyFor(path);
    SpaceHistory.Entry entry=history.one("app/"+path.project);
    String revision=EnvironmentStore.hash(history.scope+"/"+entry.rev);
    return SourceReference.read(request,history.data(entry),revision);
  }

  JSONObject directory(String directory) throws Exception {
    if(!directory.startsWith("/"))throw new IOException("Use an absolute workspace path");
    WorkspacePath path=WorkspacePath.resolve(directory);
    JSONObject files=filesAt(path);
    if(!path.root.isEmpty())path.snapshot(files);
    JSONArray mounts=new JSONArray().put(WorkspacePath.HOST);
    JSONObject names=new JSONObject().put(WorkspacePath.HOST,"Vivy");
    for(SpaceHistory.Entry e:localProjects())if(e.item.startsWith("app/")){
      String mount="/local/"+e.item.substring(4);
      mounts.put(mount);
      names.put(mount,e.title);
    }
    if(!sharedScope().isEmpty())for(SpaceHistory.Entry e:rows(null,false))if(e.item.startsWith("app/")){
      String mount="/shared/"+e.item.substring(4);
      mounts.put(mount);
      names.put(mount,e.title);
    }
    String scope=path.host()?WorkspacePath.HOST:historyFor(path).scope;
    return new JSONObject().put("path",path.path).put("mount",path.mount).put("scope",scope)
        .put("projects",mounts).put("projectNames",names).put("folders",new JSONArray(path.folders(files)));
  }

  List<String> folders(String directory) throws Exception {
    WorkspacePath path = WorkspacePath.resolve(directory);
    return path.folders(filesAt(path));
  }

  String inheritProject() throws Exception {
    WorkspacePath path = cwd();
    if (!path.host() && !historyFor(path).scope.equals(bound()))
      throw new IOException("Reconnect original workspace.");
    return path.stored();
  }

  void bind(String thread, String project) throws Exception {
    WorkspacePath path = WorkspacePath.resolve(project);
    if (path.stored().isEmpty()) return;
    String scope = path.host() ? WorkspacePath.HOST : historyFor(path).scope;
    path.snapshot(filesAt(path));
    owner = null;
    db.execSQL("INSERT INTO space_context VALUES(?,?,?)", new Object[] {thread, scope, path.stored()});
  }

  String sharedScope() {
    return connected() && granted(uri) ? history.scope : "";
  }

  JSONObject target() throws Exception {
    WorkspacePath path = cwd();
    JSONObject app = projectInfo();
    String repo = path.host() ? WorkspacePath.HOST : app.getString("id");
    String label = path.host() ? "Vivy" : app.optString("name",path.project);
    JSONObject target = new JSONObject().put("path",path.path).put("root",path.root)
        .put("id",repo + (path.root.isEmpty() ? "" : "/" + path.root.substring(0,path.root.length()-1)))
        .put("projectName",label).put("name",path.root.isEmpty() ? label : path.leaf())
        .put("revision",path.host() ? Long.toString(a.versions.id) : app.optString("revision"));
    if (app.optBoolean("unavailable")) return target.put("unavailable",true).put("deleted",app.optBoolean("deleted"));
    if (!path.root.isEmpty()) {
      boolean found = false;
      if (path.host()) {
        for (Iterator<String> it = a.versions.live.keys(); it.hasNext();)
          if (it.next().startsWith(path.root)) { found = true; break; }
      } else {
        JSONArray all = app.getJSONArray("files");
        for (int i=0; i<all.length(); i++) if (all.getString(i).startsWith(path.root)) { found = true; break; }
      }
      if (!found) target.put("unavailable",true);
    }
    return target;
  }

  JSONObject snapshot() throws Exception {
    WorkspacePath path = cwd();
    return path.snapshot(path.host() ? a.versions.live : projectSnapshot());
  }

  void checkEdits(JSONObject edits) throws Exception {
    WorkspacePath path = cwd();
    for (Iterator<String> it=edits.keys(); it.hasNext();) path.check(it.next());
  }

  private SpaceHistory active() throws IOException {
    if (history == null || !granted(uri)) throw new IOException("Reconnect the workspace.");
    return history;
  }

  JSONObject projectInfo() throws Exception {
    WorkspacePath path = cwd();
    if (path.host()) return new JSONObject();
    String pkg = path.project;
    String scope = bound(), id = scope + "/" + pkg;
    try {
      SpaceHistory h = historyFor(path);
      if (!h.scope.equals(scope)) throw new IOException();
      SpaceHistory.Entry entry = h.one("app/" + pkg);
      if (cachedInfo == null
          || !id.equals(cachedInfo.optString("id"))
          || !entry.rev.equals(cachedInfo.optString("revision")))
        cachedInfo = ProjectFiles.info(pkg, entry, h.data(entry)).put("id", id);
      return new JSONObject(cachedInfo.toString());
    } catch (Exception detached) {
      return new JSONObject().put("id", id).put("packageId", pkg).put("unavailable", true)
          .put("deleted",scope.startsWith("deleted:"));
    }
  }

  JSONObject projectSnapshot() throws Exception {
    WorkspacePath path = cwd();
    SpaceHistory h = historyFor(path);
    String pkg = path.project;
    if (pkg.isEmpty() || !h.scope.equals(bound())) throw new IOException("Wrong project.");
    JSONObject files = h.data(h.one("app/" + pkg));
    ProjectFiles.validate(files);
    return files;
  }

  JSONObject projectTool(JSONObject q) throws Exception { return projectTransaction(q,cwd(),null,-1,null); }

  // The attached worker has its own executor. Never exchange the foreground
  // chat's task or cached paths with a queued transaction.
  Object projectCommand(JSONObject q) throws Exception {
    WorkspacePath path = cwd();
    if ("list".equals(q.optString("action"))) return projectInfo();
    long epoch = a.access.automatic() ? a.access.epoch() : -1;
    if (!path.local() || !a.readyForRoom() || !a.task.has("roomOwner"))
      return projectTransaction(q,path,a.task,epoch,null);
    int generation = a.generation;
    JSONObject task = new JSONObject(a.task,new String[]{"thread","taskId","historyEnd","roomOwner",
        "roomOrigin","roomEpoch","projectId","targetId","localReviewJob","readOnly","reviewPath"});
    String thread = task.getString("thread"), job = task.getString("taskId");
    if (epoch < 0 || task.optLong("roomEpoch",-1)!=epoch || !thread.equals(a.thread))
      throw new IOException("Assignment expired.");
    java.util.function.BooleanSupplier active = () -> a.running && generation==a.generation
        && a.access.full() && epoch==a.access.epoch();
    return (AgentWorker.Work) () -> {
      JSONObject result;
      try {
        result = projectTransaction(q,path,task,epoch,active);
      } catch (IOException rejected) {
        String reason = rejected.getMessage();
        result = new JSONObject().put("error",reason==null ? "Project operation rejected" :
            reason.substring(0,Math.min(240,reason.length())));
      }
      JSONObject ready = result;
      return () -> {
        if (!active.getAsBoolean() || !thread.equals(a.thread) || !job.equals(a.task.optString("taskId")))
          throw new IOException("Assignment expired.");
        if (ready.optBoolean("saved")) changed();
        return ready;
      };
    };
  }

  private JSONObject projectTransaction(JSONObject q, WorkspacePath path, JSONObject task, long epoch,
      java.util.function.BooleanSupplier active) throws Exception {
    boolean command = task != null;
    SpaceHistory h = historyFor(path);
    String pkg = path.project;
    if (pkg.isEmpty() || active==null && !h.scope.equals(bound())) throw new IOException("Wrong project.");
    if ("list".equals(q.optString("action"))) return projectInfo();
    if ("edit".equals(q.optString("action"))) {
      JSONArray edits = q.getJSONArray("changes");
      for (int i=0;i<edits.length();i++) path.check(edits.getJSONObject(i).getString("path"));
    }
    if (active==null) db.beginTransaction();
    else db.beginTransactionNonExclusive();
    JSONObject reply;
    try {
      if (active!=null) {
        try (Cursor row=db.rawQuery("SELECT 1 FROM room_orders o JOIN turn_runs r ON r.thread=o.thread AND r.job=o.job"
            +" JOIN space_context c ON c.thread=o.thread WHERE o.thread=? AND o.job=? AND o.room=? AND o.origin=?"
            +" AND o.state='accepted' AND r.status='Running' AND c.scope=? AND c.project=?"
            +" AND NOT EXISTS(SELECT 1 FROM room_revisions WHERE previous=o.job)",
            new String[]{task.getString("thread"),task.getString("taskId"),task.getString("roomOwner"),
                task.getString("roomOrigin"),h.scope,path.stored()})) {
          if (!active.getAsBoolean() || !row.moveToFirst()) throw new IOException("Assignment expired.");
        }
      }
      SpaceHistory.Entry prior=h.one("app/" + pkg);
      if(command && task.has("reviewPath")){
        RoomOrders orders=new RoomOrders(db);
        RoomOrders.Order child=orders.byJob(task.getString("taskId"));
        if(child==null || !"accepted".equals(child.state) || !child.thread.equals(task.getString("thread"))
            || !RoomReview.eligible(orders,child) || !"read".equals(q.optString("action"))
            || !new JSONObject(child.source).getString("reviewPath").equals(q.opt("path"))
            || q.has("paths") || q.optInt("offset")!=0 || !new JSONObject(child.target).getString("revision").equals(prior.rev))
          throw new IOException("Review target unavailable.");
      }
      if (command && "edit".equals(q.optString("action")) && NoteScope.applies(task)) {
        RoomOrders.Order order = new RoomOrders(db).byJob(task.getString("taskId"));
        if (order == null || !"accepted".equals(order.state) || !task.getString("thread").equals(order.thread)
            || !path.local() || !path.root.isEmpty() || !new JSONObject(order.source).optBoolean("note"))
          throw new IOException("Note assignment unavailable.");
        JSONObject target = new JSONObject(order.target);
        if (!(h.scope + "/" + pkg).equals(target.getString("id")))
          throw new IOException("Note project changed.");
        NoteScope.beforeWrite(h.data(prior), q.getJSONArray("changes"), target.getString("revision"), prior.rev);
      }
      boolean research=command && "read".equals(q.optString("action")) && task.optBoolean("readOnly") && task.has("roomOwner");
      boolean group=research && q.has("paths");
      if(command && "search".equals(q.optString("action")) && task.optBoolean("readOnly") && task.has("roomOwner")){
        reply=ProjectInspection.roomSearch(prior.rev,h.data(prior),q,path.root);
      }else reply = group ? ProjectInspection.group(prior.rev,h.data(prior),q,path.root) : ProjectFiles.run(h, prior, q);
      if(research){
        if(task.has("reviewPath"))ProjectInspection.requireWholeReview(reply);
        JSONArray rows=group ? reply.getJSONArray("files") : new JSONArray().put(reply);
        RoomOrders orders=new RoomOrders(db);
        String suffix=path.root.isEmpty()?"":"/"+path.root.substring(0,path.root.length()-1);
        for(int i=0;i<rows.length();i++){
          String file=rows.getJSONObject(i).getString("path");
          if(file.startsWith(path.root))
            orders.recordRead(task.optString("taskId"),task.getString("thread"),h.scope+"/"+pkg+suffix,path.path,prior.rev,file);
        }
      }
      if(command && !research && "read".equals(q.opt("action")) && q.optInt("offset")==0
          && prior.rev.equals(reply.opt("revision")) && reply.has("body") && !reply.has("error"))
        RoomReceipts.inspected(db,task,epoch,h,path,prior.rev);
      if(command && reply.optBoolean("saved"))
        RoomReceipts.saved(db,task,epoch,h,path,prior.rev,reply.getString("revision"));
      if (active!=null && !active.getAsBoolean()) throw new IOException("Assignment expired.");
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    if (active==null && reply.optBoolean("saved")) {
      changed();
      if (!path.local()) {
        a.frame.removeCallbacks(publish);
        a.frame.postDelayed(publish, 900);
      }
    }
    return reply;
  }

  // A parked request may continue to edit its own project on return.
  private boolean inUse(String project) {
    if (history == null) return false;
    try (Cursor c = db.rawQuery(
        "SELECT thread,project FROM space_context WHERE scope=?", new String[] {history.scope})) {
      while (c.moveToNext()) {
        String id = c.getString(0), key = c.getString(1);
        if (!project.isEmpty() && !key.equals(project) && !key.startsWith("/shared/"+project+"/")) continue;
        if ((id.equals(a.thread) && (a.running || a.busy)) || a.requests.state(id) != null) {
          a.message(a.getString(R.string.vi_workspace_in_use));
          return true;
        }
      }
    }
    return false;
  }

  void disconnect() {
    if (syncing || inUse("")) return;
    a.frame.removeCallbacks(publish);
    int owned=prefs.getInt("workspaceGrantFlags",ACCESS);
    prefs.edit().clear().commit();
    FolderGrants.release(a,uri,owned);
    uri = null;
    history = null;
    name = "";
    statusId = 0;
    changed();
  }

  List<SpaceHistory.Entry> rows(String item, boolean past) {
    return connected() && granted(uri) ? history.list(item, past) : Collections.emptyList();
  }

  void sync(boolean notify) {
    if (!connected() || closed) return;
    if (syncing) {
      again = true;
      return;
    }
    syncWith(uri, false, notify,0);
  }

  private void syncWith(Uri next, boolean attach, boolean notify,int added) {
    if (syncing || closed) return;
    syncing = true;
    changed();
    String scope = attach ? "" : history.scope;
    a.io.execute(
        () -> {
          try {
            if (!granted(next)) throw new SecurityException();
            WorkspaceTree tree = WorkspaceTree.open(a, next, attach);
            if (!attach && !tree.id.equals(scope)) throw new IOException("Workspace changed");
            SharedPreferences known = a.getSharedPreferences("space.roots", 0);
            String location = tree.location();
            if (!known.getString(tree.id, location).equals(location))
              throw new IOException("Duplicate workspace identity");
            if (!known.contains(tree.id) && !known.edit().putString(tree.id, location).commit())
              throw new IOException();
            SpaceHistory log = new SpaceHistory(db, tree.id);
            int skipped = log.sync(tree);
            a.runOnUiThread(
                () -> {
                  if (closed) { if(attach)FolderGrants.finish(a,next,added); return; }
                  if (attach) {
                    Uri previous=uri;
                    int owned=prefs.getInt("workspaceGrantFlags",ACCESS);
                    uri = next;
                    history = log;
                    name = tree.name;
                    prefs
                        .edit()
                        .putString("id", tree.id)
                        .putString("name", name)
                        .putInt("workspaceGrantFlags",next.equals(previous)?owned|added:added)
                        .putString("tree", next.toString())
                        .apply();
                    FolderGrants.finish(a,next,0);
                    if(!next.equals(previous))FolderGrants.release(a,previous,owned);
                  }
                  skippedCount = skipped;
                  statusId = skipped == 0 ? R.string.vi_workspace_synced : R.string.vi_workspace_skipped;
                  done(notify);
                });
          } catch (Exception error) {
            a.runOnUiThread(
                () -> {
                  if (attach)FolderGrants.finish(a,next,added);
                  if (closed) return;
                  statusId = R.string.vi_workspace_sync_failed;
                  if (!attach && !granted(next)) history = null;
                  done(true);
                });
          }
        });
  }

  private void done(boolean notify) {
    syncing = false;
    changed();
    if (notify) a.message(getStatus());
    if (again) {
      again = false;
      sync(false);
    }
  }

  boolean handles(int code) {
    return code == FOLDER || code == IMPORT || code == EXPORT;
  }

  void pick(boolean folder) {
    if (syncing || closed) return;
    operationScope = history == null ? "" : history.scope;
    Intent i =
        folder
            ? new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(
                    ACCESS
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
            : new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
    try {
      a.startActivityForResult(i, folder ? FOLDER : IMPORT);
    } catch (Exception error) {
      a.message(a.getString(R.string.vi_workspace_picker));
    }
  }

  void exportLocal(SpaceHistory.Entry e) { export(e, true); }

  void export(SpaceHistory.Entry e) { export(e, false); }

  private void export(SpaceHistory.Entry e, boolean device) {
    if ((!device && (!connected() || !granted(uri))) || syncing) {
      a.message(a.getString(R.string.vi_workspace_wait_sync));
      return;
    }
    output = e;
    operationScope = device ? WorkspacePath.DEVICE : history.scope;
    boolean file = e.item.startsWith("file/");
    Intent intent =
        new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(file ? "application/octet-stream" : "application/zip")
            .putExtra(
                Intent.EXTRA_TITLE, e.title.replaceAll("[/\\\\]", "_") + (file ? "" : ".zip"));
    try {
      a.startActivityForResult(intent, EXPORT);
    } catch (Exception failed) {
      output = null;
      a.message(a.getString(R.string.vi_workspace_picker));
    }
  }

  void result(int request, int code, Intent data) {
    SpaceHistory.Entry selected = output;
    output = null;
    Uri u = data == null ? null : data.getData();
    if (code != Activity.RESULT_OK || u == null || !"content".equals(u.getScheme())) return;
    try {
      if (request == FOLDER) {
        if (syncing || closed) throw new IOException();
        int added=FolderGrants.begin(a,u);
        try { syncWith(u,true,true,added); }
        catch(RuntimeException error) { FolderGrants.finish(a,u,added); throw error; }
        return;
      }
      SpaceHistory h = request == EXPORT && WorkspacePath.DEVICE.equals(operationScope) ? local() : active();
      if (!h.scope.equals(operationScope) || syncing || request == EXPORT && selected == null)
        throw new IOException();
      syncing = true;
      changed();
      a.io.execute(
          () -> {
            try {
              if (request == IMPORT) SpaceFiles.add(a, h, u);
              else SpaceFiles.write(a, h, selected, u);
              a.runOnUiThread(
                  () -> {
                    if (closed) return;
                    statusId = R.string.vi_workspace_saved;
                    if (request == IMPORT) again = true;
                    done(true);
                  });
            } catch (Exception failed) {
              a.runOnUiThread(
                  () -> {
                    if (!closed) {
                      statusId = R.string.vi_workspace_file_error;
                      done(true);
                    }
                  });
            }
          });
    } catch (Exception denied) {
      a.message(a.getString(R.string.vi_workspace_denied));
    }
  }

  List<SpaceHistory.Entry> localProjects() { return local().list(null,false); }

  record ProjectChat(String id, String title, String folder, long updated) {}

  // A folder can be the project root or any descendant. Match literal paths, not SQL LIKE.
  List<ProjectChat> projectChats(String mount) {
    List<ProjectChat> rows = new ArrayList<>();
    String scope = mount.equals(WorkspacePath.HOST) ? WorkspacePath.HOST : WorkspacePath.DEVICE;
    try (Cursor c = db.rawQuery("SELECT c.id,c.title,coalesce(s.project,''),c.updated FROM chats c "
        + "LEFT JOIN space_context s ON s.thread=c.id WHERE coalesce(s.scope,?)=? "
        + "AND (coalesce(nullif(s.project,''),?)=? OR substr(s.project,1,length(?)+1)=?||'/') "
        + "ORDER BY c.updated DESC,c.rowid DESC",new String[]{WorkspacePath.HOST,scope,WorkspacePath.HOST,mount,mount,mount})) {
      while (c.moveToNext()) {
        String path = c.getString(2);
        if (path.isEmpty()) path = WorkspacePath.HOST;
        if (path.equals(mount) || path.startsWith(mount+"/"))
          rows.add(new ProjectChat(c.getString(0),c.getString(1),
              path.equals(mount) ? "" : path.substring(mount.length()+1), c.getLong(3)));
      }
    }
    return rows;
  }

  void editLocal(SpaceHistory.Entry expected, String name, int expectedChats) throws Exception {
    if (!expected.item.startsWith("app/")) throw new IOException();
    String pkg = expected.item.substring(4), mount = "/local/" + pkg;
    if (!ProjectBuild.validId(pkg) || name != null && (name.trim().isEmpty() || name.length()>48))
      throw new IOException();
    SpaceHistory h = local();
    db.beginTransaction();
    try {
      SpaceHistory.Entry head = h.one(expected.item);
      if (!head.rev.equals(expected.rev)) throw new IOException();
      List<ProjectChat> chats = projectChats(mount);
      if (name == null && chats.size()!=expectedChats) throw new IOException();
      if (a.projectBuild.using(pkg) || output!=null && expected.rev.equals(output.rev)
          || chats.stream().anyMatch(chat -> a.requests.state(chat.id())!=null ||
              chat.id().equals(a.thread) && (a.running || a.busy || a.pending!=null || a.attachments.hasPending())))
        throw new IllegalStateException();
      if (name!=null) {
        h.save(head.item,name.trim(),h.data(head),head.rev,"");
      } else {
        // Keep transcripts, but retire the mount generation even if this package is created again.
        db.execSQL("UPDATE space_context SET scope=? WHERE scope=? AND "
            + "(project=? OR instr(project,?)=1)",new Object[]{"deleted:"+head.rev,h.scope,mount,mount+"/"});
        Schedules.INSTANCE.retire(db,"deleted:"+head.rev);
        db.delete("space_nodes","scope=? AND item=?",new String[]{h.scope,head.item});
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    if (name==null) {
      Schedules.INSTANCE.prune(a);
      a.projectBuild.forgetLocalExport(pkg);
    }
    a.runOnUiThread(this::changed);
  }

  void deliverCurrent(JSONObject target, boolean install, java.util.function.Consumer<JSONObject> done) throws Exception {
    WorkspacePath path=cwd();
    if(path.host() || !path.path.equals(target.getString("path")) || !a.access.automatic())
      throw new IOException("Project or access changed");
    SpaceHistory h=historyFor(path);
    JSONObject files=documents(target);
    String revision=target.getString("revision");
    if(install)a.projectBuild.install(h.scope,path.project,revision,done);
    else a.projectBuild.start(h.scope,path.project,revision,files,done);
  }

  void buildLocal(SpaceHistory.Entry e) throws Exception { build(local(),e); }

  void createLocal(String title,String pkg) throws Exception { create(local(),title,pkg); }

  void create(String title, String pkg) throws Exception { create(active(),title,pkg); }

  private void create(SpaceHistory h,String title,String pkg) throws Exception {
    if (title.trim().isEmpty()
        || title.length() > 48
        || !ProjectBuild.validId(pkg)
        || !h.list("app/" + pkg, false).isEmpty())
      throw new IOException("Invalid or duplicate project.");
    h.save("app/" + pkg, title.trim(), ProjectBuild.starter(pkg, title), "", "");
    a.runOnUiThread(this::changed);
    if (h == history) sync(false);
  }

  boolean choose(SpaceHistory.Entry e) throws Exception {
    if (inUse(e.item.substring(4))) return false;
    active().choose(e);
    changed();
    sync(false);
    return true;
  }

  boolean restore(SpaceHistory.Entry e) throws Exception {
    if (inUse(e.item.substring(4))) return false;
    SpaceHistory h = active();
    SpaceHistory.Entry tip = h.one(e.item);
    h.save(e.item, e.title, h.data(e), tip.rev, "");
    changed();
    sync(true);
    return true;
  }

  void build(SpaceHistory.Entry e) throws Exception { build(active(),e); }

  private void build(SpaceHistory h, SpaceHistory.Entry e) throws Exception {
    if (!e.item.startsWith("app/") || !h.one(e.item).rev.equals(e.rev)) throw new IOException();
    a.projectBuild.start(h.scope, e.item.substring(4), e.rev, h.data(e), null);
  }

  void shareApp() throws Exception {
    SpaceHistory h = active();
    String key = "space.vivy." + h.scope;
    String last = a.versions.get(key, "");
    SpaceHistory.Entry e = h.save("vivy", "Vivy", a.versions.live, last, "");
    a.versions.put(key, e.rev);
    changed();
    sync(true);
  }

  void shareChat() throws Exception {
    SpaceHistory h = active();
    if (!cwd().host() && !bound().equals(h.scope)) throw new IOException();
    SpaceChats.publish(a, h);
    changed();
    sync(true);
  }

  List<JSONObject> localAcceptance() throws Exception {
    String scope = connected() && granted(uri) ? history.scope : "";
    JSONArray local = AcceptanceLedger.list(a, 20);
    List<JSONObject> summaries = new ArrayList<>();
    for (int i = 0; i < local.length(); i++)
      summaries.add(SpaceAcceptance.snapshot(local.getJSONObject(i)).put("workspace", scope)
          .put("recordedAt",local.getJSONObject(i).optLong("recordedAt"))
          .put("conversation",local.getJSONObject(i).optString("conversation")));
    return summaries;
  }

  void shareAcceptance(JSONObject receipt) throws Exception {
    SpaceHistory h = active();
    if (syncing || !h.scope.equals(receipt.optString("workspace")))
      throw new IOException("Workspace changed");
    for (JSONObject latest : localAcceptance()) {
      if (latest.toString().equals(receipt.toString())) {
        SpaceAcceptance.publish(h, latest);
        changed();
        sync(true);
        return;
      }
    }
    throw new IOException("Acceptance record changed");
  }

  JSONObject sharedAcceptance(SpaceHistory.Entry entry) throws Exception {
    return SpaceAcceptance.read(active(), entry);
  }

  boolean chat(SpaceHistory.Entry e) throws Exception {
    if (!a.sessions.available()) return false;
    SpaceChats.open(a, active(), e);
    return true;
  }
}
