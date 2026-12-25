package app.vivy.android;

import java.util.*;
import org.json.*;

/** A follow-up audit can add evidence only to the current conversation's running revision. */
final class TrialReview {
  private final JSONObject previous, coverage;
  private final String receipt;

  TrialReview(Main host) throws Exception {
    receipt = host.versions.get("last.activation", "{}");
    previous = new JSONObject(receipt);
    coverage = previous.optJSONObject("coverage");
    if (coverage == null
        || previous.optLong("version") != host.versions.id
        || previous.optLong("build", host.versions.code) != host.versions.code
        || coverage.optLong("hostBuild", host.versions.code) != host.versions.code
        || !host.thread.equals(previous.optString("thread"))
        || !previous.optBoolean("foregroundChecked")
        || !"awaitingEvidence".equals(previous.optString("stage"))
        || host.versions.changes().length() != 0)
      throw new IllegalArgumentException("No pending trial for this conversation and version");
    if (!Outcomes.incomplete(coverage))
      throw new IllegalArgumentException("The remaining effects require a real user action");
  }

  JSONArray criteria() {
    return rows(coverage, "criteria");
  }

  private static JSONArray rows(JSONObject obj, String key) {
    JSONArray list = obj.optJSONArray(key);
    return list == null ? new JSONArray() : list;
  }

  private static boolean passed(JSONObject row) {
    return "passed".equals(row.optString("status"));
  }

  private static boolean sameTest(JSONObject before, JSONObject after) {
    return !before.optString("id").isEmpty()
        && before.optString("id").equals(after.optString("id"))
        && before.optString("expected").equals(after.optString("expected"))
        && before.optString("scope").equals(after.optString("scope"))
        && before.optInt("criterion") == after.optInt("criterion");
  }

  // A selector may be shared by many fixtures. Resolve only the exact cases
  // that were missing. A successful call with easier input is not a retry.
  private boolean observed(String key, JSONArray probes) throws Exception {
    JSONArray old = rows(coverage, "probes");
    boolean found = false;
    for (int i = 0; i < old.length(); i++) {
      JSONObject need = old.getJSONObject(i);
      if (passed(need) || !key.equals(need.optString("op") + " " + need.optString("selector")))
        continue;
      boolean retried = false;
      for (int j = 0; j < probes.length(); j++) {
        JSONObject sample = probes.getJSONObject(j);
        if (passed(sample) && sameTest(need, sample)) {
          retried = true;
          break;
        }
      }
      if (!retried) return false;
      found = true;
    }
    return found;
  }

  private static JSONArray samples(JSONArray prior, JSONArray audit, Set<String> credited)
      throws Exception {
    LinkedHashMap<String, JSONObject> merged = new LinkedHashMap<>();
    for (JSONArray list : Arrays.asList(prior, audit))
      for (int i = 0; i < list.length(); i++) {
        JSONObject sample = list.getJSONObject(i);
        String key =
            sample.optString("id", "legacy-" + i)
                + "/"
                + sample.optInt("criterion")
                + "/"
                + sample.optString("expected");
        if (list == prior
            || passed(sample)
                && (merged.containsKey(key) || credited.contains(sample.optString("id"))))
          merged.put(key, sample);
      }
    return new JSONArray(merged.values());
  }

  private JSONObject merge(JSONObject now) throws Exception {
    if (!criteria().toString().equals(rows(now, "criteria").toString()))
      throw new IllegalArgumentException("Review the original criteria without changing the plan");
    JSONArray old = rows(coverage, "witnesses"), fresh = rows(now, "witnesses");
    // Earlier builds saved only the ordinals. Without a mapping to immutable
    // observations we cannot safely combine their passing numbers with new ones.
    if (!coverage.has("witnesses") && rows(now, "gaps").length() != 0)
      throw new IllegalArgumentException("Legacy trial needs one complete recheck of all criteria");

    Map<String, JSONObject> bound = new LinkedHashMap<>();
    Set<Integer> locked = new HashSet<>();
    for (int i = 0; i < old.length(); i++) {
      JSONObject row = old.getJSONObject(i);
      bound.put(row.getString("id"), row);
      locked.add(row.getInt("criterion"));
    }
    Set<Integer> unavailable = new HashSet<>();
    for (int i = 0; i < fresh.length(); i++) {
      JSONObject row = fresh.getJSONObject(i);
      if (!passed(row)) unavailable.add(row.getInt("criterion"));
    }
    for (int i = 0; i < fresh.length(); i++) {
      JSONObject row = fresh.getJSONObject(i);
      String id = row.getString("id");
      JSONObject existing = bound.get(id);
      if (existing != null && !sameTest(existing, row))
        throw new IllegalArgumentException(
            "Keep the original criterion, expected output and scope");
      if (existing == null && locked.contains(row.getInt("criterion")))
        throw new IllegalArgumentException(
            "Do not replace a bound test. Check the open goals only");
      if (passed(row) && (existing != null || !unavailable.contains(row.getInt("criterion"))))
        bound.put(id, row);
    }
    Set<Integer> proven = new HashSet<>(), incomplete = new HashSet<>();
    for (JSONObject row : bound.values())
      (passed(row) ? proven : incomplete).add(row.getInt("criterion"));
    proven.removeAll(incomplete);
    JSONArray gaps = new JSONArray();
    for (int n = 1; n <= criteria().length(); n++) if (!proven.contains(n)) gaps.put(n);

    JSONArray probes = samples(rows(coverage, "probes"), rows(now, "probes"), bound.keySet());
    Set<String> missing = new LinkedHashSet<>();
    JSONArray open = rows(coverage, "unobserved"), current = rows(now, "unobserved");
    for (int i = 0; i < open.length(); i++) {
      String item = open.getString(i);
      if (item.equals("No result assertion")
          || (item.equals("Script checks unavailable") && "passed".equals(now.optString("syntax")))
          || observed(item, probes)) continue;
      missing.add(item);
    }
    for (int i = 0; i < current.length(); i++) {
      String item = current.getString(i);
      // A missing environment for a newly suggested check must not lock
      // the open goal to that suggestion or discard progress on other goals.
      if (!missing.contains(item) && !item.equals("No result assertion")) {
        if (gaps.length() == 0) return coverage;
        continue;
      }
      missing.add(item);
    }
    return new JSONObject(coverage.toString())
        .put("syntax", now.optString("syntax"))
        .put("witnesses", new JSONArray(bound.values()))
        .put("gaps", gaps)
        .put("unobserved", new JSONArray(missing))
        .put("probes", probes);
  }

  private static int confirmed(JSONObject source) throws JSONException {
    JSONArray witnesses = rows(source, "witnesses");
    int count = 0;
    for (int i = 0; i < witnesses.length(); i++) if (passed(witnesses.getJSONObject(i))) count++;
    return count;
  }

  void finish(Main a, JSONObject result) throws Exception {
    Versions v = a.versions;
    if (!receipt.equals(v.get("last.activation", ""))
        || !a.thread.equals(previous.optString("thread"))
        || v.id != previous.optLong("version")
        || v.changes().length() != 0)
      throw new IllegalStateException("Trial changed during review");
    result.put("trialResolved", false).put("trialProgress", false);
    if (!result.optBoolean("passed") || !result.optBoolean("foregroundChecked")) return;
    JSONObject merged;
    try {
      JSONObject current = result.getJSONObject("coverage");
      result.put("trialUnobserved", rows(current, "unobserved"));
      merged = merge(current);
    } catch (IllegalArgumentException invalid) {
      result.put("passed", false).put("coverage", coverage).put("evidence", invalid.getMessage());
      return;
    }
    if (rows(merged, "gaps").length() >= rows(coverage, "gaps").length()
        && rows(merged, "unobserved").length() >= rows(coverage, "unobserved").length()
        && confirmed(merged) <= confirmed(coverage)) {
      result.put("coverage", coverage);
      return;
    }
    result.put("coverage", merged);

    boolean done = rows(previous, "pending").length() == 0 && !Outcomes.incomplete(merged);
    previous
        .put("passed", done)
        .put("coverage", merged)
        .put("evidence", result.getString("evidence"))
        .put("stage", done ? "observed" : "awaitingEvidence");
    v.db.beginTransaction();
    try {
      v.put("last.activation", previous.toString());
      if (previous.has("build")) {
        JSONObject update = new JSONObject(v.get("upgrade", "{}"));
        if (update.optLong("version") == v.code
            && "awaitingEvidence".equals(update.optString("state")))
          v.put(
              "upgrade",
              update
                  .put("verification", previous)
                  .put("state", done ? "verified" : "awaitingEvidence")
                  .toString());
      }
      v.db.setTransactionSuccessful();
    } finally {
      v.db.endTransaction();
    }
    AcceptanceLedger.update(a, previous);
    result.put("trialResolved", done).put("trialProgress", true);
  }
}
