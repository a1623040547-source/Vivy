package app.vivy.android;

import java.io.IOException;
import org.json.JSONArray;
import org.json.JSONObject;

public final class NoteScopeTest {
  interface Check { void run() throws Exception; }
  static void reject(Check check) throws Exception {
    try { check.run(); } catch (IOException expected) { return; }
    throw new AssertionError("Unexpected note acceptance");
  }
  static JSONObject write(String path) throws Exception {
    return new JSONObject().put("op","write").put("path",path).put("body","draft");
  }
  public static void main(String[] args) throws Exception {
    JSONObject task = new JSONObject().put("taskId","job");
    if (NoteScope.applies(new JSONObject()) || NoteScope.applies(task)
        || NoteScope.applies(task.put("localReviewJob","other"))
        || !NoteScope.applies(task.put("localReviewJob","job"))) throw new AssertionError();
    String file="files/summary.md", old="files/old.txt", code="android/Main.kt";
    JSONObject before=new JSONObject().put(old,"old").put(code,"original");
    JSONArray one=new JSONArray().put(write(file));
    NoteScope.beforeWrite(before,one,"a","a");
    reject(() -> NoteScope.beforeWrite(before,one,"a","b"));
    reject(() -> NoteScope.beforeWrite(before,new JSONArray().put(write(old)),"a","a"));
    reject(() -> NoteScope.beforeWrite(before,new JSONArray().put(write(code)),"a","a"));
    reject(() -> NoteScope.beforeWrite(before,new JSONArray().put(write("android/New.kt")),"a","a"));
    reject(() -> NoteScope.beforeWrite(before,new JSONArray().put(write(file).put("op","remove")),"a","a"));
    reject(() -> NoteScope.beforeWrite(before,one.put(write(code)),"a","a"));
    JSONObject after=new JSONObject(before.toString()).put(file,"new");
    if (!file.equals(NoteScope.added(before,after))) throw new AssertionError();
    reject(() -> NoteScope.added(before,after.put(code,"changed")));
    after.put(code,"original").put("files/extra.txt","extra");
    reject(() -> NoteScope.added(before,after));
    after.remove(old);
    reject(() -> NoteScope.added(before,after));
    reject(() -> NoteScope.added(before,new JSONObject(before.toString()).put(old,"replacement")));
    reject(() -> NoteScope.added(before,new JSONObject(before.toString()).put(file,"   ")));
    System.out.println("PASS explicit note scope, original revision, single write and complete receipt diff");
  }
}
