package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
import java.util.*;
import org.json.*;

// A branch belongs to a task. A message bookmarks a frozen branch head. The
// selected chat's draft is only a working mount, never a publish entitlement.
final class WorkspaceLedger {
  private final Main a;

  WorkspaceLedger(Main a) {
    this.a = a;
  }

  private static String owner(JSONObject job) {
    return job.optString("originTaskId", job.optString("taskId"));
  }

  // Before changing APK or unmounting a legacy conversation, keep an unverified
  // job. Revalidation will run against the new host and the merged tree.
  static void preserve(Versions v, String thread) throws Exception {
    String raw = v.get("draft", "");
    if (raw.isEmpty()) return;
    JSONObject task = new JSONObject(v.get("task", "{}"));
    if (task.has("reviewOf")
        || task.optBoolean("manual")
        || task.optString("status")
            .matches("Activated|Awaiting evidence|Declined|Waiting|Answered|Completed|Closed")) return;
    long base = task.optLong("base");
    if (base <= 0 || !thread.equals(task.optString("thread")) || owner(task).isEmpty()) return;
    JSONObject source =
        raw.startsWith("rev:") ? v.store.read(raw.substring(4)) : new JSONObject(raw);
    if (!task.has("mergeHead") && EnvironmentStore.same(source, v.store.read(v.store.ref(base))))
      return;
    JSONObject cp = task.optJSONObject("checkpoint");
    if (cp == null) return;
    JSONObject job =
        new JSONObject()
            .put("base", base)
            .put("draft", source)
            .put("thread", thread)
            .put("checkpoint", cp)
            .put("taskId", owner(task))
            .put("contracts", task.optJSONArray("contracts"))
            .put("objective", task.optString("objective"))
            .put("branch", v.branch)
            .put("cancelled", "Cancelled".equals(task.optString("status")));
    inherit(job, task);
    v.db.delete("pending_work", "thread=? AND owner=?", new String[] {thread, owner(task)});
    pin(v, job);
    v.db.execSQL(
        "INSERT INTO pending_work VALUES(?,?,?,?)",
        new Object[] {thread, owner(task), base, job.toString()});
  }

  // Old releases saved a full draft per pending job. A reference now shares
  // blobs with the installed snapshot. Its pin is removed with the job.
  static void pin(Versions v, JSONObject job) throws Exception {
    JSONObject source = job.optJSONObject("draft");
    if (source == null) return;
    String id = job.getString("taskId"), thread = job.getString("thread");
    String rev =
        v.store.commit(source, v.store.ref(job.getLong("base")), job.optString("mergeHead"));
    v.db.execSQL("INSERT OR REPLACE INTO work_refs VALUES(?,?,?)", new Object[] {thread, id, rev});
    job.remove("draft");
    job.put("revision", rev);
  }

  static void hydrate(Versions v, JSONObject job) throws Exception {
    if (job.has("revision")) job.put("draft", v.store.read(job.getString("revision")));
  }

  static JSONObject rebase(Versions v, JSONObject job) throws Exception {
    hydrate(v, job);
    long base = job.getLong("base");
    if (base == v.id) return job;
    if (job.optBoolean("planning")) return job.put("base", v.id);
    if (job.has("merge"))
      throw new IOException("Finish or restart the prior merge from its original card");
    JSONObject origin = v.store.read(v.store.ref(base)), draft = job.getJSONObject("draft");
    String right = job.optString("revision");
    if (right.isEmpty()) {
      v.db.beginTransaction();
      try {
        right = v.store.commit(draft, v.store.ref(base), "");
        v.db.setTransactionSuccessful();
      } finally {
        v.db.endTransaction();
      }
    }
    JSONObject result=v.store.history.merge(origin,v.store.read(v.store.ref(v.id)),v.store.read(right));
    JSONArray pathsInConflict=result.getJSONArray("conflicts"), conflicts=new JSONArray();
    for (int i=0;i<pathsInConflict.length();i++)
      conflicts.put(new JSONObject().put("path",pathsInConflict.getString(i)));
    JSONArray inherited = job.optJSONArray("inheritedSuites");
    if (inherited == null) inherited = new JSONArray();
    try (Cursor c =
        v.db.rawQuery(
            "SELECT r.suite FROM releases r WHERE version>? AND version<=? ORDER BY version",
            new String[] {"" + base, "" + v.id})) {
      while (c.moveToNext()) {
        JSONObject suite = new JSONObject(c.getString(0));
        boolean relevant = false;
        JSONArray paths = suite.optJSONArray("paths");
        if (paths != null)
          for (int i = 0; i < paths.length(); i++) {
            String path = paths.getString(i);
            if (!Objects.equals(v.live.opt(path), origin.opt(path))) relevant = true;
          }
        if (relevant
            && (CandidateChecks.assertsResult(suite.getJSONArray("checks"))
                || suite.has("liveChecks")
                    && CandidateChecks.assertsResult(suite.getJSONArray("liveChecks"))))
          inherited.put(suite);
      }
    }
    // A superseded literal from an earlier release cannot coexist with its
    // replacement. Stateful scenarios and project tests remain independent.
    Set<String> latest = new HashSet<>();
    for (int i = inherited.length() - 1; i >= 0; i--) {
      JSONObject expected = literal(inherited.getJSONObject(i));
      if (expected != null && !latest.add(expected.getString("selector"))) inherited.remove(i);
    }
    if (inherited.length() > 16 || inherited.toString().length() > 96000)
      throw new IOException("Merge needs a smaller set of revisions");
    job.put("inheritedSuites", inherited)
        .put("draft", result.getJSONObject("source"))
        .put("base", v.id)
        .put("mergeHead", right)
        .put("mergeBase", base)
        .remove("previousChecks");
    if (conflicts.length() > 0)
      job.put("merge", new JSONObject().put("conflicts", conflicts));
    return job;
  }

  static void inherit(JSONObject task, JSONObject job) throws Exception {
    for (String key :
        new String[] {
          "merge",
          "mergeBase",
          "mergeHead",
          "inheritedSuites",
          "parentCard",
          "resolvedConflict",
          "replacedExpectations"
        }) {
      if (job.has(key)) task.put(key, job.get(key));
    }
  }

  Object readConflict(String path, String side) throws Exception {
    JSONObject merge = a.task.optJSONObject("merge");
    if (merge == null) throw new IOException("No pending conflict");
    JSONArray list = merge.getJSONArray("conflicts");
    for (int i = 0; i < list.length(); i++)
      if (list.getJSONObject(i).getString("path").equals(path)) {
        Versions v = a.versions;
        JSONObject src;
        switch (side) {
          case "base":
            src = v.store.read(v.store.ref(a.task.getLong("mergeBase")));
            break;
          case "branch":
            src = v.store.read(a.task.getString("mergeHead"));
            break;
          case "current":
            src = v.live;
            break;
          default:
            throw new IOException("Unknown side");
        }
        return src.has(path) ? src.get(path) : JSONObject.NULL;
      }
    throw new IOException("Not a conflicting path");
  }

  void resolved(JSONObject edits) throws Exception {
    JSONObject merge = a.task.optJSONObject("merge");
    if (merge == null) return;
    JSONArray list = merge.getJSONArray("conflicts");
    for (int i = list.length() - 1; i >= 0; i--)
      if (edits.has(list.getJSONObject(i).getString("path"))) list.remove(i);
    if (list.length() == 0) {
      a.task.remove("merge");
      a.task.put("resolvedConflict", true);
    }
    a.versions.put("task", a.task.toString());
  }

  // Only replace a past task's one literal expectation after an explicit
  // conflict edit and a new assertion for that same selector. The project
  // suites and independent baselines are never filtered here.
  private static JSONObject literal(JSONObject suite) throws Exception {
    JSONArray before = suite.getJSONArray("checks");
    if (before.length() != 1
        || suite.optJSONArray("liveChecks") != null
            && suite.getJSONArray("liveChecks").length() > 0) return null;
    JSONObject old = before.getJSONObject(0);
    return "expect".equals(old.optString("op")) && old.has("value") && !old.has("text")
        ? old
        : null;
  }

  void reconcile(JSONArray checks) throws Exception {
    a.task.remove("effectiveSuites");
    a.task.remove("replacedExpectations");
    JSONArray inherited = a.task.optJSONArray("inheritedSuites");
    if (inherited == null || !a.task.optBoolean("resolvedConflict")) return;
    JSONArray suites = new JSONArray(inherited.toString());
    a.task.put("effectiveSuites", suites);
    for (int n = suites.length() - 1; n >= 0; n--) {
      JSONObject old = literal(suites.getJSONObject(n));
      if (old == null) continue;
      for (int k = 0; k < checks.length(); k++) {
        JSONObject next = checks.getJSONObject(k);
        if ("expect".equals(next.optString("op"))
            && next.has("value")
            && !old.optString("value").equals(next.getString("value"))
            && old.getString("selector").equals(next.optString("selector"))) {
          suites.remove(n);
          String change =
              old.getString("selector")
                  + " · "
                  + old.getString("value")
                  + " → "
                  + next.getString("value");
          a.task.put(
              "replacedExpectations", a.task.optString("replacedExpectations") + "\n" + change);
          break;
        }
      }
    }
  }

  JSONArray suites() {
    JSONArray effective = a.task.optJSONArray("effectiveSuites");
    return effective == null ? a.task.optJSONArray("inheritedSuites") : effective;
  }

  private boolean zh() {
    return a.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("zh");
  }

  private String text(String en, String cn) {
    return zh() ? cn : en;
  }

  private SQLiteDatabase db() {
    return a.versions.db;
  }

  private String editingId() {
    String id = a.versions.get("editing", "");
    return id.isEmpty() ? null : id;
  }

  private void select(String id) {
    a.versions.put("editing", id);
    a.previews.refresh();
  }

  private String checking;
  private boolean confirming;
  private String repairCard;

  static final class Card {
    final String id, head, state, title, detail;
    final JSONObject job;
    final long base;

    Card(Cursor c) throws Exception {
      id = c.getString(0);
      head = c.getString(1);
      state = c.getString(2);
      title = c.getString(3);
      detail = c.getString(4);
      base = c.getLong(5);
      job = new JSONObject(c.getString(6));
    }

    boolean open() {
      return head != null && !state.matches("Expired|Discarded");
    }

    boolean writable() {
      return open() && !state.matches("Applied|Archived");
    }
  }

  private Card find(String id) throws Exception {
    try (Cursor c =
        db().rawQuery(
                "SELECT id,head,state,title,details,base,job FROM previews WHERE thread=? AND "
                    + "id=?",
                new String[] {a.thread, id})) {
      return c.moveToFirst() ? new Card(c) : null;
    }
  }

  JSONObject describe(Card row) throws Exception {
    if (row == null) return null;
    boolean stale = row.base != a.versions.id;
    String detail = row.detail;
    if (row.writable() && stale && !row.state.equals("Conflict"))
      detail = text("Base changed · merge and retest", "基础版本已更新 · 需要合并复测");
    return new JSONObject()
        .put("id", row.id)
        .put("title", row.title)
        .put("status", row.state)
        .put("detail", detail)
        .put("route", row.job.optString("previewRoute"))
        .put("preview", row.open() && !row.job.optBoolean("nativeBuild"))
        .put("apply", row.writable() && !row.state.matches("Conflict|Failed"))
        .put("continue", row.writable());
  }

  // Match the immutable row identity and its original answer in one query.
  Card linkedCard(String thread, int seq, String body) {
    try (Cursor c = db().rawQuery(
        "SELECT p.id,p.head,p.state,p.title,p.details,p.base,p.job FROM previews p"
        + " JOIN turns t ON t.thread=p.thread AND t.seq=p.seq"
        + " WHERE p.thread=? AND p.seq=? AND t.role='assistant' AND t.body=?",
        new String[] {thread, "" + seq, body})) {
      return c.moveToFirst() ? new Card(c) : null;
    } catch (Exception invalid) { return null; }
  }

  JSONObject editing() {
    try {
      String editing = editingId();
      Card c = editing == null ? null : find(editing);
      return c != null && c.writable() ? describe(c) : null;
    } catch (Exception invalid) {
      return null;
    }
  }

  void unselect() {
    select("");
  }

  void reset() {
    checking = null;
    confirming = false;
  }

  boolean busy() {
    return checking != null || confirming;
  }

  boolean reviewing() {
    return checking != null;
  }

  // Every card gets a new identity even when two tasks generate the same tree.
  String checkpoint(int seq, String title, String state) throws Exception {
    Versions v = a.versions;
    String id = UUID.randomUUID().toString();
    db().beginTransaction();
    try {
      if (a.task.optLong("base") != v.id || a.task.has("merge"))
        throw new IOException("Unresolved workspace");
      String head = v.store.commit(v.draft, v.store.ref(v.id), a.task.optString("mergeHead"));
      JSONObject saved = new JSONObject(a.task.toString());
      saved.put("branch", v.branch);
      if (saved.has("replacedExpectations"))
        title = text("Conflict resolved · ", "已解决冲突 · ") + title;
      saved.remove("activity");
      saved.remove("verification");
      saved.remove("reviewOf");
      saved.remove("effectiveSuites");
      saved.remove("liveChecks");
      saved.remove("lastCard");
      saved.remove("sentMedia");
      saved.put("nativeBuild", v.nativeChange());
      JSONObject route =
          v.draft.optString("application/preview.json").isEmpty()
              ? null
              : new JSONObject(v.draft.getString("application/preview.json"));
      if (route != null) saved.put("previewRoute", route.optString("route"));
      String detail =
          (v.nativeChange() ? text("Native update", "原生更新") : text("Runtime", "热更新"))
              + " · "
              + v.changes().length()
              + text(v.changes().length() == 1 ? " file" : " files", " 个文件")
              + " · "
              + head.substring(0, 7);
      if (!a.outcomes.notice().isEmpty()) detail += " · " + text("Checks pending", "待实测");
      db().execSQL(
              "INSERT INTO previews VALUES(?,?,?,?,?,?,?,?,?)",
              new Object[] {id, a.thread, seq, v.id, head, state, title, detail, saved.toString()});
      a.task.put("lastCard", id);
      v.put("task", a.task.toString());
      db().setTransactionSuccessful();
    } finally {
      db().endTransaction();
    }
    a.previews.refresh();
    return id;
  }

  void status(String id, String state, String detail) {
    if (id == null || id.isEmpty()) return;
    if (state.matches("Applied|Archived|Discarded|Expired") && id.equals(editingId())) unselect();
    db().execSQL(
            "UPDATE previews SET state=?,details=coalesce(?,details) WHERE thread=? AND id=?",
            new Object[] {state, detail, a.thread, id});
    a.previews.refresh();
  }

  private JSONObject job(Card c) throws Exception {
    JSONObject j = c.job;
    return rebase(
        a.versions,
        j.put("base", c.base)
            .put("revision", c.head)
            .put("parentCard", c.id)
            .put("planning", false));
  }

  JSONObject selected() throws Exception {
    String editing = editingId();
    if (editing == null) return null;
    Card c = find(editing);
    if (c == null || !c.writable()) {
      unselect();
      throw new IOException("Draft not available");
    }
    JSONObject chosen = job(c);
    // Editing an older card forks when the original owner has advanced.
    String owner = owner(c.job);
    chosen.put("taskId", tracks(owner, c.head) ? owner : UUID.randomUUID().toString());
    chosen.put("feedback", true);
    chosen.remove("previousChecks");
    return chosen;
  }

  void action(String id, String action) {
    if (a.isFinishing() || a.isDestroyed() || a.live == null) return;
    boolean open = "open".equals(action);
    if (!open && (a.running || a.busy || busy() || a.hasCandidate() || a.live.pending())) {
      a.message(text("The current step is still running.", "当前步骤还在运行，请稍后再试。"));
      return;
    }
    try {
      Card c = find(id);
      if (c == null || !c.open()) return;
      if (open) {
        if (!c.job.optBoolean("nativeBuild"))
          a.previews.open(describe(c), a.versions.store.read(c.head));
      } else if (c.writable()) {
        switch (action) {
          case "continue":
            select(id);
            break;
          case "discard":
            a.dialog(text("Discard this revision?", "放弃这个修订？"), c.title,
                text("Discard", "放弃"), () -> discard(c), () -> {});
            break;
          case "apply":
            if (!c.state.matches("Conflict|Failed")) review(c);
            break;
        }
      }
    } catch (Exception bad) {
      if (!open && checking != null) abort();
      a.message(text("Cannot load revision. ", "修订载入失败。") + bad.getMessage());
    }
  }

  private boolean tracks(String owner, String revision) {
    try (Cursor c =
        db().rawQuery(
                "SELECT 1 FROM work_refs WHERE thread=? AND owner=? AND head=?",
                new String[] {a.thread, owner, revision})) {
      return c.moveToFirst();
    }
  }

  private void retire(Card c) {
    if (tracks(owner(c.job), c.head))
      db().delete("pending_work", "thread=? AND owner=?", new String[] {a.thread, owner(c.job)});
  }

  private void discard(Card c) {
    if (a.busy || a.running || !a.thread.equals(c.job.optString("thread"))) return;
    Versions v = a.versions;
    db().beginTransaction();
    try {
      db().execSQL(
              "UPDATE previews SET state='Discarded',details='',head=NULL,job='{}' WHERE id=? AND"
                  + " thread=?",
              new Object[] {c.id, a.thread});
      if (c.id.equals(a.task.optString("lastCard"))) {
        a.tasks.finishTask("Declined");
        v.put("draft", v.live.toString());
        v.load();
      }
      retire(c);
      db().setTransactionSuccessful();
    } catch (Exception error) {
      a.message(text("Could not discard", "放弃失败"));
    } finally {
      db().endTransaction();
    }
    if (c.id.equals(editingId())) unselect();
    a.previews.refresh();
  }

  private void review(Card c) throws Exception {
    JSONObject j = job(c);
    if (j.has("merge")) {
      JSONArray conflicts = j.getJSONObject("merge").getJSONArray("conflicts");
      status(
          c.id,
          "Conflict",
          text("Continue to resolve ", "继续修改以处理冲突 · ")
              + conflicts.getJSONObject(0).getString("path"));
      select(c.id);
      a.previews.refresh();
      return;
    }
    Versions v = a.versions;
    JSONObject src = j.getJSONObject("draft");
    if (EnvironmentStore.same(src, v.live)) {
      retire(c);
      status(c.id, "Archived", text("Already present", "已包含在当前版本中"));
      return;
    }
    if (src.length() > Versions.MAX_FILES
        || src.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length
            > Versions.MAX_BYTES) throw new IOException("Merged source exceeds storage budget");
    j.remove("draft");
    j.remove("revision");
    repairCard =
        a.authorized
                && !j.optBoolean("manual")
                && c.base == v.id
                && c.id.equals(a.task.optString("lastCard"))
                && !a.task.has("reviewOf")
                && a.task.optString("taskId").equals(j.optString("taskId"))
            ? c.id
            : null;
    j.put("lastCard", c.id)
        .put("reviewOf", c.head)
        .put("status", "Running")
        .put("reviewOnly", true);
    // Do not replay a model call, external action or earlier authorization.
    j.remove("verification");
    j.remove("sentMedia");
    a.generation++;
    checking = c.id;
    unselect();
    String branch = v.get("branch", "");
    v.setDraft(src, branch);
    j.put("branch", branch);
    if (branch.isEmpty()) j.remove("localBranch");
    else j.put("localBranch", branch);
    j.put("branchDraft", !branch.isEmpty() && !EnvironmentStore.same(v.draft, v.live));
    a.task = j;
    reconcile(j.getJSONArray("checks"));
    a.steps = j.optInt("steps");
    a.title = c.title;
    if (a.task.has("replacedExpectations"))
      a.title +=
          text("\n\nChanged expectations", "\n\n已调整以下预期结果")
              + a.task.getString("replacedExpectations");
    a.running = true;

    a.live.event("resumed", true);
    final int g = a.generation;
    a.frame.postDelayed(
        () -> {
          if (g == a.generation && checking != null) abort();
        },
        120000);
    a.verification.start(
        j.optJSONArray("selectors") == null ? new JSONArray() : j.getJSONArray("selectors"),
        j.getJSONArray("checks"),
        j.optJSONArray("requestLiveChecks"));
  }

  boolean tested() throws Exception {
    if (checking == null) return false;
    String id = checking;
    checking = null;
    a.running = a.busy = false;
    a.task.remove("reviewOnly");
    a.live.event("cancel", true);
    if (!a.valid || !a.verification.coversPlan()) {
      JSONObject cp = a.task.optJSONObject("checkpoint");
      if (cp != null)
        cp.put(
            "results",
            new JSONArray().put(a.task.getJSONObject("verification").put("passed", false)));
      status(id, "Failed", a.evidence.substring(0, Math.min(220, a.evidence.length())));
      a.tasks.finishTask("Paused");
      a.clearCandidate();
      if (canRepair() && cp != null && a.task.optInt("reviewRetries") < 2) {
        a.task.put("reviewRetries", a.task.optInt("reviewRetries") + 1);
        detachForRepair();
        a.tasks.repair();
      }
      return true;
    }
    Card original = find(id);
    if (original == null) throw new IOException("Missing preview");
    a.tasks.finishTask("Review required");
    if (original.base != a.versions.id) {
      // A different tree deserves a separate preview and a fresh user decision.
      String summary =
          text("Merged with the active version. Review the new preview.", "已与当前版本合并，请审核新预览。");
      db().beginTransaction();
      try {
        checkpoint(a.sessions.count() + 1, text("Merged revision", "合并后的修订"), "Merged");
        if (tracks(owner(original.job), original.head)) {
          retire(original);
          a.task.remove("reviewOf");
          a.scheduler.finish("Review required");
        }
        status(id, "Archived", text("Merged into a new revision", "已生成合并修订"));
        a.live.event("status", summary);
        db().setTransactionSuccessful();
      } finally {
        db().endTransaction();
      }
      a.clearCandidate();
      return true;
    }
    confirming = true;
    a.frame.post(
        () -> {
          if (confirming && a.valid && !a.isDestroyed()) a.approve();
        });
    return true;
  }

  boolean canRepair() {
    return a.authorized
        && !a.task.optBoolean("manual")
        && (!a.task.has("reviewOf") || a.task.optString("lastCard").equals(repairCard))
        && a.steps < a.task.optInt("limit");
  }

  void detachForRepair() throws Exception {
    if (!a.task.has("reviewOf")) return;
    a.scheduler.closeReviewed();
    a.task.remove("reviewOf");
    a.task.put("parentCard", a.task.remove("lastCard"));
    a.task.remove("originTaskId");
    a.task.put("taskId", UUID.randomUUID().toString());
    repairCard = null;
  }

  void abort() {
    checking = null;
    confirming = false;
    if (a.running) a.tasks.finishTask("Paused");
    a.clearCandidate();
    a.busy = false;
    a.live.event("cancel", true);
  }

  String approvedHead() throws Exception {
    String id = a.task.optString("lastCard");
    Card c = find(id);
    if (c == null
        || !c.writable()
        || c.base != a.versions.id
        || !a.thread.equals(a.task.optString("thread"))
        || a.task.has("merge")) throw new IOException("Stale approval");
    return c.head;
  }

  void recordRelease(long version, String head, JSONArray paths) throws Exception {
    JSONObject suite =
        new JSONObject()
            .put("paths", paths)
            .put("checks", a.task.optJSONArray("checks"))
            .put("liveChecks", a.task.optJSONArray("requestLiveChecks"));
    db().execSQL(
            "INSERT OR REPLACE INTO releases VALUES(?,?,?)",
            new Object[] {version, head, suite.toString()});
  }

  void published(boolean ok, boolean pending) {
    String card = a.task.optString("lastCard");
    if (!ok) db().delete("releases", "version=?", new String[] {"" + a.versions.id});
    status(
        card,
        ok ? "Applied" : "Failed",
        ok
            ? (pending
                ? text("Applied · checks pending", "已应用 · 待实测")
                : text("Active checks passed", "已应用并通过前台检查"))
            : text("Rolled back", "已回滚"));
  }
}
