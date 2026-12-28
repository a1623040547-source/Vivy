package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Immutable, scoped snapshots. A node only retires its own parents, never another writer's tip. */
final class SpaceHistory {
  private final SQLiteDatabase db;
  final String scope;

  static void prepare(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS space_nodes(scope TEXT, rev TEXT, item TEXT, parent TEXT,"
            + " merged TEXT, title TEXT, at INTEGER, data TEXT, sent INTEGER, PRIMARY"
            + " KEY(scope,rev))");
    db.execSQL("CREATE INDEX IF NOT EXISTS space_items ON space_nodes(scope,item,at)");
    db.execSQL("CREATE INDEX IF NOT EXISTS space_parent ON space_nodes(scope,parent)");
    db.execSQL("CREATE INDEX IF NOT EXISTS space_merge ON space_nodes(scope,merged)");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS space_context(thread TEXT PRIMARY KEY,scope TEXT,project"
            + " TEXT)");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS space_chats(scope TEXT,thread TEXT,item TEXT,rev TEXT,PRIMARY"
            + " KEY(scope,thread))");
  }

  SpaceHistory(SQLiteDatabase db, String scope) {
    if (scope.isEmpty()) throw new IllegalArgumentException();
    this.db = db;
    this.scope = scope;
  }

  static final class Entry {
    final String rev, item, parent, merged, title;
    final long at;
    final boolean sent;

    Entry(Cursor c) {
      rev = c.getString(0);
      item = c.getString(1);
      parent = c.getString(2);
      merged = c.getString(3);
      title = c.getString(4);
      at = c.getLong(5);
      sent = c.getInt(6) != 0;
    }
  }

  private static final String SELECT =
      "SELECT rev,item,parent,merged,title,at,sent FROM space_nodes n WHERE scope=? ";
  private static final String HEADS =
      " AND NOT EXISTS(SELECT 1 FROM space_nodes k WHERE k.scope=n.scope AND k.parent=n.rev)"
          + " AND NOT EXISTS(SELECT 1 FROM space_nodes k WHERE k.scope=n.scope AND k.merged=n.rev) ";

  // All known mounts, including disconnected shared folders and unresolved heads.
  // Never fetch media, chat bodies or the contents of retired revisions.
  static void affectedProjects(SQLiteDatabase db, Map<String,String> changes, Set<String> titles)
      throws JSONException {
    try (Cursor rows=db.rawQuery("SELECT title,data FROM space_nodes n WHERE item LIKE 'app/%'"
        + HEADS + " AND instr(data,'skills.json')>0 ORDER BY title",null)) {
      while (rows.moveToNext()) {
        if (SkillScope.affected(new JSONObject(rows.getString(1)),changes))
          titles.add(rows.getString(0));
      }
    }
  }

  // Keep both ancestry probes indexable. The drawer only needs the name of the
  // newest head for a referenced mount, never a list of unrelated nodes or data.
  String projectTitle(String id) {
    try (Cursor row = db.rawQuery("SELECT title FROM space_nodes n WHERE scope=? AND item=?"
        + HEADS + " ORDER BY at DESC,rev DESC LIMIT 1",new String[]{scope,"app/"+id})) {
      return row.moveToFirst() ? row.getString(0) : null;
    }
  }

  List<Entry> list(String item, boolean history) {
    List<Entry> out = new ArrayList<>();
    try (Cursor c =
        db.rawQuery(
            SELECT
                + (item == null ? "" : " AND item=? ")
                + (history ? "" : HEADS)
                + " ORDER BY at DESC,rev DESC",
            item == null ? new String[] {scope} : new String[] {scope, item})) {
      while (c.moveToNext()) out.add(new Entry(c));
    }
    return out;
  }

  Entry one(String item) throws Exception {
    List<Entry> rows = list(item, false);
    if (rows.size() != 1)
      throw new IOException(
          rows.isEmpty()
              ? "Project unavailable"
              : "Select a conflicting version in Workspace first.");
    return rows.get(0);
  }

  private Entry find(String id) {
    try (Cursor c = db.rawQuery(SELECT + " AND rev=?", new String[] {scope, id})) {
      return c.moveToFirst() ? new Entry(c) : null;
    }
  }

  JSONObject data(Entry entry) throws Exception {
    try (Cursor c =
        db.rawQuery(
            "SELECT data FROM space_nodes WHERE scope=? AND rev=?",
            new String[] {scope, entry.rev})) {
      if (!c.moveToFirst() || !entry.item.equals(find(entry.rev).item))
        throw new IOException("Revision unavailable");
      return new JSONObject(c.getString(0));
    }
  }

  private JSONObject encode(
      String item, String name, String parent, String merged, long time, JSONObject data)
      throws Exception {
    return new JSONObject()
        .put("schema", 1)
        .put("workspace", scope)
        .put("item", item)
        .put("title", name)
        .put("parent", parent)
        .put("merged", merged)
        .put("at", time)
        .put("data", data);
  }

  private static String line(JSONObject r, String k, int max) throws Exception {
    Object o = r.get(k);
    if (!(o instanceof String)
        || ((String) o).length() > max
        || ((String) o).matches("(?s).*\\p{Cntrl}.*")) throw new IOException("Invalid metadata");
    return (String) o;
  }

  private static void validate(String item, JSONObject data) throws Exception {
    if (item.startsWith("app/") && ProjectBuild.validId(item.substring(4))) {
      ProjectFiles.validate(data);
    } else if (item.equals("vivy")) {
      if (!data.has("application/worker.json") || data.length() > Versions.MAX_FILES)
        throw new IOException();
      for (String path : (Iterable<String>) data::keys)
        if (!ProjectFiles.safe(path) || !(data.get(path) instanceof String))
          throw new IOException();
    } else if (item.matches("chat/[0-9a-f-]{36}")) {
      JSONArray messages = data.getJSONArray("turns");
      WorkspacePath target = WorkspacePath.resolve(line(data, "project", 450));
      if (target.local()
          || messages.length() == 0
          || messages.length() > 10000) throw new IOException();
      for (int i = 0; i < messages.length(); i++) {
        JSONObject row = messages.getJSONObject(i);
        if (!row.getString("role").matches("user|assistant")
            || !(row.get("text") instanceof String)
            || row.getString("text").length() > 128000) throw new IOException();
      }
    } else if (item.matches("file/[0-9a-f-]{36}")) {
      if (!data.getString("bytes").matches("[a-zA-Z0-9+/]*={0,2}")) throw new IOException();
    } else throw new IOException("Unsupported workspace item");
  }

  private static String id(JSONObject r) throws Exception {
    return EnvironmentStore.hash(r.toString());
  }

  private boolean ready(String item, String parent) throws Exception {
    if (parent.isEmpty()) return true;
    Entry e = find(parent);
    if (e != null && !e.item.equals(item)) throw new IOException("Wrong parent");
    return e != null;
  }

  private Entry insert(JSONObject r, boolean sent) throws Exception {
    if (r.getInt("schema") != 1 || !scope.equals(r.getString("workspace"))) throw new IOException();
    String item = line(r, "item", 180),
        title = line(r, "title", 160),
        parent = line(r, "parent", 64),
        merged = line(r, "merged", 64);
    JSONObject body = r.getJSONObject("data");
    long at = r.getLong("at");
    if (title.trim().isEmpty()
        || at <= 0
        || (!merged.isEmpty() && (parent.isEmpty() || parent.equals(merged))))
      throw new IOException();
    if (item.startsWith(SpaceAcceptance.PREFIX) && !parent.isEmpty())
      throw new IOException("Acceptance snapshots are immutable");
    if (!ready(item, parent) || !ready(item, merged)) return null;
    String hash = id(encode(item, title, parent, merged, at, body));
    Entry previous = find(hash);
    if (previous != null) return previous;
    String data = body.toString();
    if (data.getBytes(StandardCharsets.UTF_8).length > 1800000)
      throw new IOException("Item exceeds workspace limit.");
    if (item.startsWith(SpaceAcceptance.PREFIX)) SpaceAcceptance.validate(item, title, body);
    else validate(item, body);
    db.execSQL(
        "INSERT INTO space_nodes VALUES(?,?,?,?,?,?,?,?,?)",
        new Object[] {scope, hash, item, parent, merged, title, at, data, sent ? 1 : 0});
    return find(hash);
  }

  Entry save(String item, String title, JSONObject data, String parent, String merged)
      throws Exception {
    if (!parent.isEmpty() && merged.isEmpty()) {
      Entry prior = find(parent);
      if (prior != null
          && item.equals(prior.item)
          && title.equals(prior.title)
          && data(prior).toString().equals(data.toString())) return prior;
    }
    Entry added =
        insert(encode(item, title, parent, merged, System.currentTimeMillis(), data), false);
    if (added == null) throw new IOException("Missing parent");
    return added;
  }

  private Map<String, Integer> ancestors(Entry start) {
    Map<String, Integer> dist = new HashMap<>();
    ArrayDeque<Entry> queue = new ArrayDeque<>();
    queue.add(start);
    dist.put(start.rev, 0);
    while (!queue.isEmpty()) {
      Entry current = queue.remove();
      for (String p : new String[] {current.parent, current.merged}) {
        if (!p.isEmpty() && !dist.containsKey(p)) {
          dist.put(p, dist.get(current.rev) + 1);
          queue.add(find(p));
        }
      }
    }
    return dist;
  }

  private void reconcile(String item) throws Exception {
    List<Entry> tips = list(item, false);
    if (tips.size() != 2) return;
    tips.sort(Comparator.comparing(e -> e.rev));
    Entry l = tips.get(0), r = tips.get(1);
    if (!l.title.equals(r.title)) return;
    Map<String, Integer> left = ancestors(l), right = ancestors(r);
    String common =
        left.keySet().stream()
            .filter(right::containsKey)
            .min(
                Comparator.<String>comparingInt(k -> left.get(k) + right.get(k))
                    .thenComparing(k -> k))
            .orElse(null);
    if (common == null) return;
    ThreeWay merge = new ThreeWay(data(find(common)), data(l), data(r));
    if (merge.conflicts.length() != 0) return;
    try {
      insert(encode(item, l.title, l.rev, r.rev, Math.max(l.at, r.at), merge.source), false);
    } catch (IOException tooLarge) {
      /* keep both tips for explicit resolution */
    }
  }

  Entry choose(Entry winner) throws Exception {
    db.beginTransaction();
    try {
      List<Entry> heads = list(winner.item, false);
      if (heads.stream().noneMatch(e -> e.rev.equals(winner.rev)))
        throw new IOException("Selection is stale");
      Entry result = winner;
      for (Entry e : heads)
        if (!e.rev.equals(winner.rev))
          result = save(winner.item, winner.title, data(winner), result.rev, e.rev);
      db.setTransactionSuccessful();
      return result;
    } finally {
      db.endTransaction();
    }
  }

  int sync(WorkspaceTree tree) throws Exception {
    if (!scope.equals(tree.id)) throw new IOException("Different workspace");
    List<JSONObject> incoming = tree.records();
    int skipped = tree.skipped();
    db.beginTransaction();
    try {
      Set<String> projects = new HashSet<>(), received = new HashSet<>();
      int prior;
      do {
        prior = incoming.size();
        for (Iterator<JSONObject> it = incoming.iterator(); it.hasNext(); ) {
          JSONObject r = it.next();
          try {
            Entry node = insert(r, true);
            if (node == null) continue;
            received.add(node.rev);
            if (node.item.startsWith("app/")) projects.add(node.item);
          } catch (JSONException | IOException | IllegalArgumentException ignored) {
            skipped++;
          }
          it.remove();
        }
      } while (!incoming.isEmpty() && incoming.size() < prior);
      skipped += incoming.size();
      try (Cursor cached =
          db.rawQuery(
              "SELECT rev FROM space_nodes WHERE scope=? AND sent=1", new String[] {scope})) {
        while (cached.moveToNext()) if (!received.contains(cached.getString(0))) skipped++;
      }
      for (String item : projects) reconcile(item);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    ArrayList<Entry> pending = new ArrayList<>();
    try (Cursor c = db.rawQuery(SELECT + " AND sent=0 ORDER BY rowid", new String[] {scope})) {
      while (c.moveToNext()) pending.add(new Entry(c));
    }
    for (Entry e : pending) {
      tree.append(encode(e.item, e.title, e.parent, e.merged, e.at, data(e)));
      db.execSQL(
          "UPDATE space_nodes SET sent=1 WHERE scope=? AND rev=?", new Object[] {scope, e.rev});
    }
    return skipped;
  }
}
