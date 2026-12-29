package app.vivy.android;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

final class Versions {
  final SQLiteDatabase db;
  final EnvironmentStore store;
  final String seed, seedId;
  final long code;
  long id;
  JSONObject live, data, trial;
  volatile JSONObject draft;
  private volatile JSONObject hashed;
  private volatile String digest;

  String draftDigest() throws Exception {
    JSONObject snapshot = draft;
    if (snapshot == hashed) return digest;
    // A restored workspace can enumerate the same paths in another order.
    return UpgradeJournal.digest(snapshot);
  }
  private String liveRevision;
  // Individual transport frames and edits remain bounded independently.
  static final int MAX_FILES = 512, MAX_BYTES = 4 * 1024 * 1024;

  private final String session;
  Versions(Context c) throws Exception { this(c,null); }

  Versions(Context c,String session) throws Exception {
    this.session=session;
    code = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
    try (InputStream in = c.getAssets().open("source.json")) {
      ByteArrayOutputStream b = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
      seed = b.toString("UTF-8");
    }
    seedId = code + "-" + Gateway.hash(seed.getBytes(StandardCharsets.UTF_8));
    db = c.openOrCreateDatabase("versions", 0, null);
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS versions(id INTEGER PRIMARY KEY,parent INTEGER,title"
            + " TEXT,source TEXT,data TEXT,evidence TEXT,created INTEGER)");
    db.execSQL("CREATE TABLE IF NOT EXISTS kv(k TEXT PRIMARY KEY,v TEXT)");
    store = new EnvironmentStore(db,new LocalHistory(c,"/vivy"));
    id = Long.parseLong(get("active", "0"));
    data = new JSONObject(id == 0 ? "{}" : field("data", id));
    if (!get("apk", "").equals(seedId)) {
      db.beginTransaction();
      try {
        // Retire obsolete indexes and grants without touching source history or conversations.
        db.execSQL("DROP TRIGGER IF EXISTS drop_upstream");
        db.execSQL("DROP TABLE IF EXISTS upstream_drafts");
        db.execSQL("DROP TABLE IF EXISTS upstream_bases");
        db.execSQL("DROP TABLE IF EXISTS acceptance_grants");
        db.execSQL("DELETE FROM kv WHERE k='pair.check'");
        WorkspaceLedger.preserve(this, get("context.id", "initial"));
        JSONObject incoming = new JSONObject(seed);
        UpgradeJournal.reconcileInstalled(c,this,incoming);
        boolean replacing = UpgradeJournal.matches(this, incoming);
        long oldBase = id;
        String priorBuild=get("apk","").split("-",2)[0];
        JSONObject carried = replacing ? null : recoveryOverlay(id, incoming);
        // An unrelated self-build on an empty official seed says nothing
        // about packages lost in an earlier external replacement.
        if(replacing && oldBase>0){
          JSONObject limits=new JSONObject(get("installed.withdrawals","{}"));
          InstalledModules.withdrawals(limits,store.read(store.ref(packagedBase(oldBase))),incoming,oldBase);
          put("installed.withdrawals",limits.toString());
        }
        save(incoming, data, "Native build " + code, "Packaged seed", true);
        if (carried != null)
          save(
              carried,
              data,
              "Restored local interface",
              "Compatible changes from previous build",
              false);
        if (hasTurns()) TurnStore.rebind(this);
        if (replacing) TurnStore.upgradePeers(this, oldBase);
        else if(oldBase>0 && hasTurns() && priorBuild.matches("[0-9]{1,18}") && Long.parseLong(priorBuild)<code)
          TurnStore.externalUpdate(this, oldBase, Long.parseLong(priorBuild));
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
    } else load();
  }

  private boolean hasTurns() {
    try(Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='turn_runs'",null)) {
      return c.moveToFirst();
    }
  }

  private long packagedBase(long target) {
    long activeBase = Long.parseLong(get("apk.base", "0"));
    if (activeBase > 0 && target >= activeBase) return activeBase;
    try (Cursor row = db.rawQuery(
        "SELECT id FROM versions WHERE id<=? AND evidence='Packaged seed' ORDER BY id DESC LIMIT 1",
        new String[] {Long.toString(target)})) {
      return row.moveToFirst() ? row.getLong(0) : 0;
    }
  }

  private static boolean portable(String path) {
    if (path.endsWith("/.skill/skills.json")) return false;
    return path.startsWith("application/presentation/")
        || path.equals(Behavior.PATH)
        || path.equals(QualityPlan.PREVIEW)
        || path.startsWith("application/tests/");
  }

  private JSONObject recoveryOverlay(long target, JSONObject installed)
      throws Exception {
    if (target == 0) return null;
    long baseId = packagedBase(target);
    if (baseId == 0 || baseId == target) return null;
    boolean sameBuild = seedId.equals(get("apk", ""))
        && Long.toString(baseId).equals(get("apk.base", ""));
    JSONObject base = sameBuild ? installed : store.read(store.ref(baseId));
    JSONObject selected = store.read(store.ref(target));
    Set<String> keys = new HashSet<>();
    base.keys().forEachRemaining(keys::add);
    selected.keys().forEachRemaining(keys::add);
    JSONObject merged = null;
    for (String path : keys) {
      if (path.equals(MavenGraph.PATH) || !path.startsWith("application/") || !editable(path)
          || (!sameBuild && !portable(path))) continue;
      if (Objects.equals(base.opt(path), selected.opt(path))
          || Objects.equals(installed.opt(path), selected.opt(path))) continue;
      if (!Objects.equals(base.opt(path), installed.opt(path))
          || (!selected.has(path) && REQUIRED.contains(path))) return null;
      if (merged == null) merged = new JSONObject(installed.toString());
      if (selected.has(path)) merged.put(path, selected.getString(path));
      else merged.remove(path);
    }
    if (merged == null || merged.length() > MAX_FILES
        || merged.toString().getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) return null;
    return merged;
  }

  private boolean local(String key) {
    return session!=null && Sessions.LOCAL.contains("'"+key+"'");
  }

  String get(String k, String fallback) {
    if(session!=null && "context.id".equals(k))return session;
    if(local(k))try(Cursor c=db.rawQuery("SELECT v FROM chat_state WHERE thread=? AND k=?",new String[]{session,k})){
      return c.moveToFirst()?c.getString(0):fallback;
    }
    try (Cursor c = db.rawQuery("SELECT v FROM kv WHERE k=?", new String[] {k})) {
      return c.moveToFirst() ? c.getString(0) : fallback;
    }
  }

  void put(String k, String v) {
    if (k.equals("draft") && !v.startsWith(EnvironmentStore.PREFIX)) {
      db.beginTransaction();
      try {
        JSONObject next = new JSONObject(v);
        String rev =
            live != null && EnvironmentStore.same(next, live)
                ? store.ref(id)
                : store.commit(next, store.ref(id), "");
        put("draft",EnvironmentStore.PREFIX + rev);
        db.setTransactionSuccessful();
      } catch (Exception ex) {
        throw new IllegalStateException("Cannot save workspace", ex);
      } finally {
        db.endTransaction();
      }
      return;
    }
    if(local(k)){
      db.execSQL("INSERT OR REPLACE INTO chat_state VALUES(?,?,?)",new Object[]{session,k,v});
      if(k.equals("task"))try {
        db.execSQL("INSERT OR REPLACE INTO chat_state VALUES(?,'chat.status',?)",
            new Object[]{session,new JSONObject(v).optString("status")});
      } catch(JSONException invalid){throw new IllegalArgumentException(invalid);}
      return;
    }
    db.execSQL("INSERT OR REPLACE INTO kv VALUES(?,?)", new Object[] {k, v});
  }

  String field(String name, long key) throws Exception {
    if (name.equals("source")) return store.read(store.ref(key)).toString();
    if (!name.equals("data")) throw new IOException("Invalid version field");
    try (Cursor c =
        db.rawQuery("SELECT " + name + " FROM versions WHERE id=?", new String[] {"" + key})) {
      if (!c.moveToFirst()) throw new IllegalArgumentException("Unknown snapshot");
      return c.getString(0);
    }
  }

  void load() throws Exception {
    load(false);
  }

  void resetDraftToLive() throws Exception {
    load(true);
  }

  private void load(boolean reset) throws Exception {
    long active;
    String revision;
    JSONObject source, working, state, preview;
    if (reset) db.beginTransaction();
    try {
      active = Long.parseLong(get("active", "0"));
      revision = store.ref(active);
      source = reset && active == id && revision.equals(liveRevision) ? live : store.read(revision);
      String ref = EnvironmentStore.PREFIX + revision;
      String saved = get("draft", "");
      if (reset || saved.isEmpty() || ref.equals(saved)) working = EnvironmentStore.copy(source);
      else if (saved.startsWith(EnvironmentStore.PREFIX))
        working = store.read(saved.substring(EnvironmentStore.PREFIX.length()));
      else working = new JSONObject(saved);
      String stored = field("data", active);
      state = new JSONObject(stored);
      preview = new JSONObject(stored);
      if (reset) {
        if (!ref.equals(saved)) put("draft", ref);
        db.setTransactionSuccessful();
      }
    } finally {
      if (reset) db.endTransaction();
    }
    id = active;
    liveRevision = revision;
    live = source;
    draft = working;
    data = state;
    trial = preview;
  }

  void save(JSONObject src, JSONObject state, String title, String evidence, boolean apk)
      throws Exception {
    save(src, state, title, evidence, apk, "");
  }

  void save(
      JSONObject src,
      JSONObject state,
      String title,
      String evidence,
      boolean apk,
      String candidate)
      throws Exception {
    save(src, state, title, evidence, apk, candidate, false);
  }

  void recoverInstalled() throws Exception {
    // Mount the installed runtime without activating the working draft or reverting data.
    save(new JSONObject(seed), data, "Recovered installed interface", "Kept data on build " + code,
        false, "", true);
  }

  private void save(JSONObject src, JSONObject state, String title, String evidence,
      boolean apk, String candidate, boolean preserveWork) throws Exception {
    // Detached conversations own their drafts, never the running application.
    if(session!=null)throw new IOException("Activation requires the owning workspace");
    db.beginTransaction();
    try {
      if (!get("active", "0").equals(Long.toString(id)))
        throw new IOException("Active version changed");
      String revision = candidate.isEmpty() ? store.commit(src, store.ref(id), "") : candidate;
      if (!candidate.isEmpty() && !EnvironmentStore.same(src, store.read(candidate)))
        throw new IOException("Candidate mismatch");
      db.execSQL(
          "INSERT INTO versions(parent,title,source,data,evidence,created) VALUES(?,?,?,?,?,?)",
          new Object[] {
            id,
            title,
            EnvironmentStore.PREFIX + revision,
            state.toString(),
            evidence,
            System.currentTimeMillis()
          });
      String version = Long.toString(
          android.database.DatabaseUtils.longForQuery(db, "SELECT last_insert_rowid()", null));
      put("active", version);
      if (!preserveWork) {
        db.execSQL("DELETE FROM kv WHERE k IN ('draft','unfinished')");
      } else if (get("draft", "").equals(EnvironmentStore.PREFIX + liveRevision)) {
        // An unmodified checkout should follow the new base.
        put("draft", EnvironmentStore.PREFIX + revision);
      }
      if (apk) {
        put("apk", seedId);
        put("apk.base", version);
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    load();
  }

  void restore(long target) throws Exception {
    JSONObject installed = new JSONObject(seed);
    JSONObject overlay = recoveryOverlay(target, installed);
    save(
        overlay == null ? installed : overlay,
        new JSONObject(target == 0 ? "{}" : field("data", target)),
        "Restored #" + target,
        (overlay == null ? "Installed code and recovered data" : "Compatible runtime edits and data")
            + " on build " + code,
        false);
  }

  JSONArray history() throws Exception {
    JSONArray rows = new JSONArray();
    try (Cursor c =
        db.rawQuery(
            "SELECT id,parent,title,evidence,created FROM versions ORDER BY id DESC LIMIT 40",
            null)) {
      while (c.moveToNext())
        rows.put(
            new JSONObject()
                .put("id", c.getLong(0))
                .put("parent", c.getLong(1))
                .put("title", c.getString(2))
                .put("test", c.getString(3))
                .put("time", c.getLong(4)));
    }
    return rows;
  }

  static boolean editable(String k) { return SourceTree.editable(k); }

  static final Set<String> REQUIRED =
      new HashSet<>(
          Arrays.asList(
              "application/presentation/screen.json",
              "application/tests/conversation.json",
              "application/worker.json",
              "application/intelligence/runtime.js",
              "application/core/bridge.js",
              "application/intelligence/agent.js",
              DialogStyle.PATH,
              "android/app/ScreenSpec.kt",
              "android/app/ChatScreen.kt",
              "android/app/Behavior.kt",
              "android/app/CompositionCompiler.java",
              "android/app/res/drawable/vivy.xml",
              "android/features/Features.java",
              "android/features/ConversationUI.kt",
              "android/features/ComponentLibrary.kt",
              "android/features/ModelAdapter.java",
              "android/features/Images.java",
              "android/bridge/Capability.java"));

  // Validate the complete transaction before changing either SQLite or the in-memory draft.
  void apply(JSONObject edits) throws Exception {
    apply(edits, () -> true);
  }

  void apply(JSONObject edits, java.util.function.BooleanSupplier current) throws Exception {
    if (edits.length() == 0 || edits.length() > 64) throw new IOException("Invalid change set");
    JSONObject next = EnvironmentStore.copy(draft);
    for (String k : (Iterable<String>) edits::keys) {
      if (!editable(k)) throw new IOException("Protected path");
      Object value = edits.get(k);
      if (value == JSONObject.NULL) {
        if (REQUIRED.contains(k) || !next.has(k)) throw new IOException("Cannot remove path");
        next.remove(k);
      } else {
        if (!(value instanceof String)
            || ((String) value).length() > 96000
            || ((String) value).trim().isEmpty()) throw new IOException("Invalid source");
        next.put(k, value);
      }
    }
    byte[] encoded = next.toString().getBytes(StandardCharsets.UTF_8);
    if (next.length() > MAX_FILES || encoded.length > MAX_BYTES)
      throw new IOException("Workspace limit reached");
    String hash = UpgradeJournal.digest(next);
    db.beginTransactionNonExclusive();
    try {
      if (!current.getAsBoolean()) throw new IOException("Cancelled edit");
      String base = store.ref(id);
      String prior = get("draft", "");
      String parent = prior.startsWith(EnvironmentStore.PREFIX)
          ? prior.substring(EnvironmentStore.PREFIX.length()) : store.commit(draft,base,"");
      String revision = EnvironmentStore.same(next,live) ? base : store.commit(next,parent,"");
      if (!Objects.equals(next.opt(SkillScope.FILE), draft.opt(SkillScope.FILE))) {
        put("binding.before",parent);
        put("binding.after",revision);
      }
      put("draft",EnvironmentStore.PREFIX + revision);
      if (!current.getAsBoolean()) throw new IOException("Cancelled edit");
      db.setTransactionSuccessful();
    } finally { db.endTransaction(); }
    digest = hash;
    hashed = next;
    draft = next;
  }

  void store(JSONObject state, boolean candidate) throws Exception {
    String s = state.toString();
    if (s.length() > 128000) throw new IOException("Data limit reached");
    if (candidate) trial = state;
    else {
      db.execSQL("UPDATE versions SET data=? WHERE id=?", new Object[] {s, id});
      data = state;
    }
  }

  boolean nativePath(String path) {
    if (path.equals(MavenGraph.PATH) || path.startsWith("android/") || SkillAssembly.nativePath(path)) return true;
    if (SkillAssembly.appId(path) == null) return false;
    try {
      JSONObject from = new JSONObject(live.optString(path, "{}"));
      JSONObject to = new JSONObject(draft.optString(path, "{}"));
      if (!"compiled".equals(from.optString("runtime")) &&
          !"compiled".equals(to.optString("runtime"))) return false;
      for (String key : new String[]{"runtime","id","nativeEntry","actions","services","hostApi"})
        if (!from.optString(key).equals(to.optString(key))) return true;
      return false;
    } catch (Exception invalid) {
      return true;
    }
  }

  boolean nativeChange() {
    JSONArray paths = changes();
    for (int i = 0; i < paths.length(); i++)
      if (nativePath(paths.optString(i))) return true;
    return false;
  }

  JSONArray changes() {
    JSONArray a = new JSONArray();
    Set<String> paths = new TreeSet<>();
    draft.keys().forEachRemaining(paths::add);
    live.keys().forEachRemaining(paths::add);
    for (String k : paths) if (!Objects.equals(draft.opt(k), live.opt(k))) a.put(k);
    return a;
  }
}
