package app.vivy.android;

import android.util.Base64;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.Xml;
import java.io.*;
import java.util.*;
import org.json.*;
import org.xmlpull.v1.XmlPullParser;

/**
 * Structural preflight of the exact draft. "passed" is scoped to this stage: it does not imply that
 * a control was usable, or that a build was installed. A native candidate is deliberately NOT
 * parsed by the current UI grammar.
 */
final class ProjectVerifier {
  private static final String WORKER = "application/worker.json";
  private static final String BEHAVIOR = "application/behavior/update.js";
  private final JSONArray checks = new JSONArray(), pending = new JSONArray();
  private final JSONArray errors = new JSONArray(), warnings = new JSONArray();
  private final JSONObject report = new JSONObject();
  private final Set<String> modules = new LinkedHashSet<>();
  private final Set<String> invalidJson = new HashSet<>();

  private void issue(JSONArray list, String path, String message, String fix) throws JSONException {
    if (list.length() >= 8) return;
    list.put(new JSONObject().put("path", path).put("issue", message).put("fix", fix));
  }

  private JSONObject result() throws JSONException {
    return report
        .put("passed", errors.length() == 0)
        .put("checks", checks)
        .put("errors", errors)
        .put("warnings", warnings)
        .put("pending", pending);
  }

  static JSONObject inspect(Main a) throws Exception {
    return inspect(a, null);
  }

  static JSONObject inspect(Main a, Verification run) throws Exception {
    ProjectVerifier verifier = new ProjectVerifier();
    Versions v = a.versions;
    JSONObject src = v.draft;
    boolean nativeChange = a.buildsApk();
    verifier.report.put("route", nativeChange ? "native" : "runtime").put("files", src.length());
    verifier.snapshot(v, src);
    try {
      ProductContract.verifyHost(a.getPackageName());
      ProductContract.verifyRelease(AppIdentity.VIVY, assembly(src).manifest);
      verifier.checks.put("skillAssembly");
      verifier.checks.put("applicationId").put("compilerManifest");
    } catch (Exception invalid) {
      verifier.issue(verifier.errors, "android/app/AndroidManifest.xml",
          String.valueOf(invalid.getMessage()), "Check the Vivy application ID and private compiler declaration.");
    }
    if (!verifier.invalidJson.contains(WORKER)) verifier.worker(src);
    if (verifier.errors.length() == 0) {
      JSONObject baseline = v.live;
      if ("Checking update".equals(a.task.optString("status")) && a.task.has("qualityBase"))
        baseline = new JSONObject(v.field("source", a.task.getLong("qualityBase")));
      try {
        QualityPlan plan = QualityPlan.compile(src, baseline, verifier.modules);
        verifier.report.put("quality", plan.summary());
        verifier.checks.put("qualityContracts");
        if (plan.needsProbe()) verifier.pending.put("toolContracts");
        for (String path : plan.warnings)
          verifier.issue(
              verifier.warnings,
              path,
              "Removed tool or unlinked prompt",
              "Check consumers and dynamic imports before cleanup.");
        if (run != null) run.plan = plan;
      } catch (IllegalArgumentException invalid) {
        String hint = invalid.getMessage();
        verifier.issue(
            verifier.errors,
            "application/quality/",
            hint.substring(0, Math.min(320, hint.length())),
            "Check the candidate and installed contracts together.");
      }
    }
    verifier.pending.put("scriptSyntax");
    if (nativeChange) {
      verifier.pending.put("nativeBuild").put("targetComponentsAndBindings").put("installedTarget");
    } else {
      if (!verifier.invalidJson.contains(ScreenSpec.PATH)
          && !verifier.invalidJson.contains(DialogStyle.PATH)) verifier.view(src, v.live);
      verifier.pending.put("runtimePreview").put("liveVerification");
    }
    return verifier.result();
  }

  // A staged upgrade pins protected files to the exact verified release, even offline.
  private static final Map<Versions, JSONObject> seeds = new WeakHashMap<>();

  private static synchronized JSONObject seed(Versions v) throws JSONException {
    JSONObject snapshot = seeds.get(v);
    if (snapshot == null) {
      snapshot = new JSONObject(v.seed);
      seeds.put(v, snapshot);
    }
    return snapshot;
  }

  static SkillAssembly assembly(JSONObject src) throws Exception {
    Map<String, String> entries = new TreeMap<>(), files = new HashMap<>();
    Map<String,java.util.List<String>> graph=new HashMap<>();
    for (Iterator<String> it = src.keys(); it.hasNext(); ) {
      String path = it.next();
      files.put(path,src.getString(path));
      String id = SkillAssembly.appId(path);
      if (id == null) continue;
      JSONObject app = new JSONObject(src.getString(path));
      if (graph.containsKey(id) || !id.equals(app.optString("id"))) throw new IOException("Skill identity mismatch " + path);
      java.util.List<String> members=new java.util.ArrayList<>();
      if(app.has("members")){
        if(app.optInt("schema")!=2||app.optInt("hostApi")!=1)throw new IOException("Invalid member schema "+id);
        org.json.JSONArray children=app.getJSONArray("members");
        for(int i=0;i<children.length();i++)members.add(children.getString(i));
      }
      graph.put(id,members);
      if ("compiled".equals(app.optString("runtime"))) {
        if (app.optInt("schema") != 2 || app.optInt("hostApi") != 1)
          throw new IOException("Unsupported skill API " + path);
        entries.put(id,app.getString("nativeEntry"));
      }
    }
    SkillAssembly.checkMembers(graph);
    return new SkillAssembly(files, entries);
  }

  static List<String> architecture(JSONObject src) {
    Map<String, String> source = new HashMap<>();
    for (Iterator<String> it = src.keys(); it.hasNext(); ) {
      String path = it.next();
      source.put(path, src.optString(path));
    }
    Map<String,List<String>> access = new HashMap<>();
    for (String path : source.keySet()) {
      String id = SkillAssembly.appId(path);
      if (id == null) continue;
      try {
        JSONObject rules = new JSONObject(source.get(path)).optJSONObject("nativeAccess");
        if (rules == null) continue;
        for (Iterator<String> it = rules.keys(); it.hasNext(); ) {
          String name = it.next();
          JSONArray approved = rules.getJSONArray(name);
          List<String> owners = new ArrayList<>();
          for (int i = 0; i < approved.length(); i++) owners.add(approved.getString(i));
          access.put(id + "/" + name,owners);
        }
      } catch (Exception invalid) {
        return Collections.singletonList(path + ":1 [app-access] Invalid nativeAccess. Fix: Check the allowed file names.");
      }
    }
    return ArchitectureContract.check(source,access);
  }

  private void snapshot(Versions v, JSONObject src) throws Exception {
    JSONObject pinned = seed(v);
    Set<String> seen = new HashSet<>();
    TreeSet<String> paths = new TreeSet<>();
    pinned.keys().forEachRemaining(paths::add);
    src.keys().forEachRemaining(paths::add);
    paths.addAll(Versions.REQUIRED);
    if (src.length() > Versions.MAX_FILES)
      issue(
          errors,
          WORKER,
          "Workspace exceeds " + Versions.MAX_FILES + " files",
          "Remove unused files.");
    for (String path : paths) {
      Object value = src.opt(path);
      if (!Versions.editable(path)
          && (!pinned.has(path) || !Objects.equals(pinned.opt(path), value))) {
        issue(
            errors,
            path,
            "Protected source differs from the packaged host",
            "Restore the installed baseline.");
      }
      if (!src.has(path) && !Versions.REQUIRED.contains(path)) continue;
      if (!(value instanceof String) || ((String) value).trim().isEmpty()) {
        issue(
            errors,
            path,
            "Required file missing or empty",
            "Restore the file from the active snapshot.");
        continue;
      }
      if (!seen.add(path.toLowerCase(Locale.ROOT))) {
        issue(errors, path, "Case-insensitive filename collision", "Use a distinct path.");
      }
      String text = (String) value;
      if (path.endsWith(".json")) {
        try (JsonReader reader = new JsonReader(new StringReader("[" + text + "]"))) {
          reader.beginArray();
          readValue(reader, 0);
          reader.endArray();
          if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException();
        } catch (Exception bad) {
          invalidJson.add(path);
          issue(
              errors,
              path,
              "Invalid JSON, duplicate key or nesting over 48",
              "Write one complete JSON value with unique keys.");
        }
      } else if (path.startsWith("application/skills/") && path.endsWith(".png")) {
        String root = path.substring(0,path.lastIndexOf('/')+1);
        try {
          JSONObject manifest = new JSONObject(src.getString(root+"skill.json"));
          if (!path.equals(root+manifest.getString("icon"))) throw new IOException();
          byte[] png=SkillPng.bytes(text);
          android.graphics.Bitmap bitmap=android.graphics.BitmapFactory.decodeByteArray(png,0,png.length);
          if (bitmap==null) throw new IOException();
          bitmap.recycle();
        } catch (IOException | JSONException bad) {
          issue(errors,path,"Invalid skill PNG","Declare a local static PNG up to 512 px and 71994 bytes as icon.");
        }
      } else if (path.endsWith(".svg")) {
        String root = path.substring(0,path.lastIndexOf('/')+1);
        JSONObject manifest = null;
        try { manifest = new JSONObject(src.optString(root+"skill.json")); }
        catch (JSONException invalid) { /* Manifest validation reports its own error. */ }
        boolean icon = manifest!=null && path.equals(root+manifest.optString("icon"));
        if (!SkillSvg.valid(text,icon))
          issue(errors,path,icon ? "Invalid skill icon" : "Invalid skill artwork",
              "Use a "+(icon ? "square " : "")+"viewBox and static paths or shapes. Remove scripts, links and transforms.");
      } else if (path.endsWith(".xml")) {
        try {
          checkXml(path, text);
        } catch (Exception bad) {
          issue(
              errors,
              path,
              "Invalid resource XML or forbidden declaration",
              "Check tags, root and namespaces. Remove external entities.");
        }
      } else if (path.startsWith("android/app/res/")) {
        try {
          byte[] bytes = Base64.decode(text.substring(7), Base64.NO_WRAP);
          if (!text.equals("base64:" + Base64.encodeToString(bytes, Base64.NO_WRAP))
              || bytes.length < 12
              || (path.endsWith(".png")
                  && !(bytes[0] == (byte) 137
                      && bytes[1] == 80
                      && bytes[2] == 78
                      && bytes[3] == 71))
              || (path.endsWith(".jpg") && !(bytes[0] == (byte) 255 && bytes[1] == (byte) 216))
              || (path.endsWith(".webp")
                  && !(bytes[8] == 87 && bytes[9] == 69 && bytes[10] == 66 && bytes[11] == 80)))
            throw new IOException();
        } catch (Exception bad) {
          issue(
              errors,
              path,
              "Invalid binary resource",
              "Use base64: and canonical Base64 of the indicated image format.");
        }
      }
    }
    if (errors.length() == 0) checks.put("snapshot").put("json").put("resources");
    List<String> diagnostics = architecture(src);
    if (diagnostics.isEmpty()) checks.put("architecture");
    for (String diagnostic : diagnostics) {
      int end = diagnostic.indexOf(':');
      String[] parts = diagnostic.split(" Fix: ", 2);
      issue(errors, end < 0 ? "" : diagnostic.substring(0, end), parts[0],
          parts.length == 2 ? parts[1] : "Check module dependencies.");
    }
  }

  private static void readValue(JsonReader reader, int depth) throws IOException {
    if (depth > 48) throw new IOException();
    switch (reader.peek()) {
      case BEGIN_OBJECT:
        reader.beginObject();
        Set<String> names = new HashSet<>();
        while (reader.hasNext()) {
          if (!names.add(reader.nextName())) throw new IOException();
          readValue(reader, depth + 1);
        }
        reader.endObject();
        break;
      case BEGIN_ARRAY:
        reader.beginArray();
        while (reader.hasNext()) readValue(reader, depth + 1);
        reader.endArray();
        break;
      case STRING:
      case NUMBER:
      case BOOLEAN:
      case NULL:
        reader.skipValue();
        break;
      default:
        throw new IOException();
    }
  }

  private static void checkXml(String path, String text) throws Exception {
    String upper = text.toUpperCase(Locale.ROOT);
    if (upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY")) throw new IOException();
    XmlPullParser xml = Xml.newPullParser();
    xml.setInput(new StringReader(text));
    int roots = 0;
    for (int event = xml.next(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
      if (xml.getDepth() > 64) throw new IOException();
      if (event == XmlPullParser.START_TAG && xml.getDepth() == 1) {
        roots++;
        if (path.startsWith("android/app/res/values/") && !"resources".equals(xml.getName()))
          throw new IOException();
      }
    }
    if (roots != 1) throw new IOException();
  }

  private void worker(JSONObject src) throws Exception {
    int before = errors.length();
    try {
      JSONArray list = new JSONArray(src.getString(WORKER));
      if (list.length() < 1 || list.length() > 48) throw new JSONException("module count");
      for (int i = 0; i < list.length(); i++) {
        if (!(list.get(i) instanceof String)) throw new JSONException("module name");
        String module = list.getString(i);
        if (!module.matches("(?:[a-zA-Z0-9_-]{1,48}/){0,5}[a-zA-Z0-9_-]{1,48}[.]js")) {
          issue(
              errors,
              WORKER,
              "Invalid module at index " + i,
              "Use a relative JavaScript path under application/.");
          continue;
        }
        String path = "application/" + module;
        if (!modules.add(path))
          issue(errors, WORKER, "Duplicate module " + module, "Keep one occurrence.");
        if (!src.has(path))
          issue(errors, path, "Broken worker import", "Restore this script or correct " + WORKER);
      }
    } catch (Exception invalid) {
      issue(errors, WORKER, "Invalid worker manifest", "Use a JSON array of 1 to 48 module paths.");
    }
    for (Iterator<String> keys = src.keys(); keys.hasNext(); ) {
      String path = keys.next();
      if (path.endsWith(".js") && !modules.contains(path) && !BEHAVIOR.equals(path))
        issue(
            warnings,
            path,
            "Not loaded by the default worker",
            "Link it in " + WORKER + " if it should run there.");
    }
    report.put("workerModules", modules.size());
    if (errors.length() == before && before < 8) checks.put("workerImports");
  }

  private static void collect(ScreenSpec spec, List<String> roots, Set<String> out) {
    for (String id : roots) {
      ScreenSpec.Component node = spec.getCustom().get(id);
      if (node != null && out.add(id)) collect(spec, node.getChildren(), out);
    }
  }

  // A literal component id may come from a module rather than screen.json.
  // Generated ids have no reliable direct location, so report the module set.
  private String location(JSONObject src, String id) {
    if (src.optString(ScreenSpec.PATH).contains(JSONObject.quote(id))) return ScreenSpec.PATH;
    for (Iterator<String> it = src.keys(); it.hasNext(); ) {
      String path = it.next();
      if (!path.endsWith(".compose")) continue;
      String code = src.optString(path);
      int offset = code.indexOf(JSONObject.quote(id));
      if (offset < 0) continue;
      int line = 1;
      for (int i = 0; i < offset; i++) if (code.charAt(i) == '\n') line++;
      return path + ":" + line;
    }
    return "application/presentation/";
  }

  private void view(JSONObject src, JSONObject live) throws Exception {
    try {
      DialogStyle.read(src);
      checks.put("dialogStyle");
    } catch (Exception invalid) {
      issue(
          errors,
          DialogStyle.PATH,
          "Invalid dialog tokens",
          "Check colors, contrast and sizes in DialogStyle.java.");
    }
    try {
      ScreenSpec spec = new ScreenSpec(src);
      if (src.has(QualityPlan.PREVIEW)) {
        try {
          JSONObject preview = new JSONObject(src.getString(QualityPlan.PREVIEW));
          Object route = preview.get("route");
          boolean registered = false;
          for (ScreenSpec.Panel panel : spec.getPanels())
            if (panel.getId().equals(route)) registered = true;
          if (!registered) throw new IllegalArgumentException();
          checks.put("previewRoute");
        } catch (Exception invalid) {
          issue(
              errors,
              QualityPlan.PREVIEW,
              "Unknown preview route",
              "Choose a route matching an existing Panel id or remove the preview file.");
        }
      }
      Set<String> home = new LinkedHashSet<>(), persistent = new LinkedHashSet<>();
      collect(spec, spec.getHome(), home);
      collect(spec, spec.getTop(), persistent);
      collect(spec, spec.getBottom(), persistent);
      collect(spec, spec.getComposerStart(), persistent);
      collect(spec, spec.getComposerEnd(), persistent);
      collect(spec, spec.getComposerAbove(), persistent);
      report
          .put("components", spec.getComponents().size())
          .put("homeOnly", new JSONArray(home))
          .put("persistent", new JSONArray(persistent));
      int before = errors.length();
      for (ScreenSpec.Component n : spec.getComponents()) {
        String id = n.getId();
        if (home.contains(id) && n.getKind().matches("button|native|field|list")) {
          issue(
              warnings,
              location(src, id),
              id + " appears only in an empty conversation",
              "Move its root from Home to Top or Bottom for ongoing conversations. Verify it after"
                  + " an exchange.");
        }
        if (!src.has(BEHAVIOR)
            && ("button".equals(n.getKind())
                || ("native".equals(n.getKind())
                    && Operations.supports(n.getValue())
                    && !Operations.isAttachment(n.getValue()))
                || ("native".equals(n.getKind()) && "describe".equals(n.getValue())))) {
          String path = location(src, id).split(":")[0];
          boolean changed = live.has(BEHAVIOR) || !Objects.equals(src.opt(path), live.opt(path));
          issue(
              changed ? errors : warnings,
              location(src, id),
              "No event handler for " + id,
              "Implement click or native results in " + BEHAVIOR + " and verify a visible effect.");
        }
        if ("native".equals(n.getKind())
            && Operations.isAttachment(n.getValue())
            && n.getArgs().length() != 0)
          issue(
              errors,
              location(src, id),
              "Invalid attachment arguments on " + id,
              "Remove args. The picker is only invoked by a live tap.");
        if ("native".equals(n.getKind()) && "model.request".equals(n.getValue())) {
          JSONObject args = n.getArgs();
          if (!(args.opt("prompt") instanceof String)
              || args.optString("prompt").trim().isEmpty()
              || args.optString("prompt").length() > 1600
              || args.has("image") && !(args.opt("image") instanceof Boolean))
            issue(
                errors,
                location(src, id),
                "Invalid model.request arguments on " + id,
                "Supply a prompt of 1–1600 characters and optional boolean image.");
        }
      }
      checks.put("componentTree");
      if (before == errors.length() && before < 8) checks.put("bindings");
    } catch (StackOverflowError tooDeep) {
      issue(
          errors,
          ScreenSpec.PATH,
          "Excessive nesting",
          "Simplify the component tree and its arguments.");
    } catch (Exception invalid) {
      String message = invalid instanceof IllegalArgumentException ? invalid.getMessage() : null;
      if (message == null || message.isEmpty()) message = "Invalid component or property";
      String path = ScreenSpec.PATH;
      if (message.startsWith("Unknown native operation ") && message.contains(" on "))
        path = location(src, message.substring(message.lastIndexOf(" on ") + 4));
      int colon = message.indexOf(':');
      if (colon > 0 && src.has(message.substring(0, colon))) path = message.substring(0, colon);
      issue(
          errors,
          path,
          message.substring(0, Math.min(175, message.length())),
          "Inspect the layout and .compose modules. Check IDs, placement and operation bindings.");
    }
  }

  // Run on host.io only. Sources are string arguments to a compiler in a fresh
  // isolated VM. The constructed functions are never invoked or given a bridge.
  static JSONObject scripts(LocalRuntime local, JSONObject source) throws Exception {
    ProjectVerifier check = new ProjectVerifier();
    JSONObject scripts = new JSONObject();
    for (Iterator<String> paths = source.keys(); paths.hasNext(); ) {
      String path = paths.next();
      if (path.endsWith(".js"))
        scripts.put(
            path, (BEHAVIOR.equals(path) ? "'use strict';\n" : "") + source.getString(path));
    }
    check.report.put("scripts", scripts.length());
    if (!local.available()) {
      check.pending.put("scriptSyntax");
      return check.result();
    }
    String program =
        "(()=>{const failures=[];for(const [path,code] of Object.entries(JSON.parse("
            + JSONObject.quote(scripts.toString())
            + "))){try{new"
            + " Function(code)}catch(e){failures.push([path,String(e.message).slice(0,100)])}}return"
            + " JSON.stringify(failures)})()";
    try {
      JSONArray failures = new JSONArray(local.evaluate(program));
      for (int i = 0; i < failures.length(); i++) {
        JSONArray failure = failures.getJSONArray(i);
        check.issue(
            check.errors,
            failure.getString(0),
            "JavaScript syntax error. " + failure.getString(1),
            "Repair syntax in this file and recheck.");
      }
      if (failures.length() == 0) check.checks.put("scriptSyntax");
    } catch (UnsupportedOperationException unavailable) {
      check.pending.put("scriptSyntax");
    }
    return check.result();
  }
}
