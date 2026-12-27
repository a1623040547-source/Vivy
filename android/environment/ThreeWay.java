package app.vivy.android;

import java.util.*;
import org.json.*;

// Merge independent files and independent object fields. Arrays have order and
// scripts have semantics, so concurrent edits to either demand an explicit resolution.
final class ThreeWay {
  final JSONObject source = new JSONObject();
  final JSONArray conflicts = new JSONArray();
  private static final Object CONFLICT = new Object();

  ThreeWay(JSONObject base, JSONObject current, JSONObject branch) throws Exception {
    for (String path : keys(base, current, branch)) {
      Object b = base.opt(path), l = current.opt(path), r = branch.opt(path);
      Object value = choose(b, l, r);
      if (value == CONFLICT && (path.equals(".skill/skills.json") || path.endsWith("/.skill/skills.json"))) {
        // A missing binding file has no local pins. Independent Skill additions
        // and withdrawals operate on IDs, including explicit false (disabled).
        try {
          JSONObject before=bindings(b), ours=bindings(l), theirs=bindings(r);
          Object result=merge(before,ours,theirs,0);
          if (result instanceof JSONObject) {
            JSONObject pins=(JSONObject)result;
            if (pins.length()==0 && (l==null || r==null)) value=null;
            else if (pins.length()<=128) value=pins.toString()+"\n";
          }
        } catch (JSONException invalid) {
          // Never infer intent from malformed bindings.
        }
      } else if (value == CONFLICT
          && !path.startsWith("files/")
          && path.endsWith(".json")
          && b != null
          && l != null
          && r != null) {
        try {
          Object merged =
              merge(
                  new JSONObject((String) b),
                  new JSONObject((String) l),
                  new JSONObject((String) r),
                  0);
          if (merged instanceof JSONObject) value = ((JSONObject) merged).toString(2) + "\n";
        } catch (JSONException invalid) {
          /* The verifier will require an explicit edit. */
        }
      }
      if (value == CONFLICT) {
        conflicts.put(new JSONObject().put("path", path));
        value = l;
      }
      if (value != null) source.put(path, value);
    }
  }

  private static JSONObject bindings(Object source) throws JSONException {
    JSONObject pins=source==null ? new JSONObject() : new JSONObject((String) source);
    for (Iterator<String> keys=pins.keys();keys.hasNext();) {
      String id=keys.next();
      Object pin=pins.get(id);
      if (!id.matches("[a-z][a-z0-9_]{0,30}") || !(Boolean.FALSE.equals(pin)
          || pin instanceof String && !((String)pin).isEmpty() && ((String)pin).length()<=64))
        throw new JSONException("Invalid Skill binding");
    }
    return pins;
  }

  private static Set<String> keys(JSONObject... documents) {
    Set<String> all = new TreeSet<>();
    for (JSONObject doc : documents) doc.keys().forEachRemaining(all::add);
    return all;
  }

  private static boolean equal(Object a, Object b) {
    if (a == null || b == null) return a == b;
    return a.getClass() == b.getClass() && a.toString().equals(b.toString());
  }

  private static Object choose(Object base, Object left, Object right) {
    if (equal(left, right) || equal(base, right)) return left;
    if (equal(base, left)) return right;
    return CONFLICT;
  }

  private static Object merge(Object b, Object l, Object r, int depth) throws Exception {
    Object result = choose(b, l, r);
    if (result != CONFLICT
        || depth > 40
        || !(b instanceof JSONObject)
        || !(l instanceof JSONObject)
        || !(r instanceof JSONObject)) return result;
    JSONObject base = (JSONObject) b,
        left = (JSONObject) l,
        right = (JSONObject) r,
        merged = new JSONObject();
    for (String k : keys(base, left, right)) {
      Object item = merge(base.opt(k), left.opt(k), right.opt(k), depth + 1);
      if (item == CONFLICT) return item;
      if (item != null) merged.put(k, item);
    }
    return merged;
  }
}
