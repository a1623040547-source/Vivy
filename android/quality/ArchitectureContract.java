package app.vivy.android;

import java.util.*;

/** Source dependency checks shared by the installed verifier and the build. */
public final class ArchitectureContract {
  private ArchitectureContract() {}

  private static Set<String> names(String... values) {
    return new HashSet<>(Arrays.asList(values));
  }

  private static final String SKILLS = "android/skills/";
  private static final Set<String> HOST_VIEWS = names(
      SKILLS + "SkillPanel.kt",
      "android/bridge/UiTools.kt");
  private static final Set<String> EXECUTORS = names("kernel", "environment", "quality", "mobile",
      "recovery", "compiler", "bridge", "skills");
  private static final String APPS = "application/skills/";
  private static final Set<String> HOST_INTERNALS = names(
      "gateway", "versions", "task", "space", "sessions", "agent", "access", "settings", "live", "conversation");
  private static final Set<String> HOST_TYPES = names("Main", "Context", "LocalContext", "ChatScreen",
      "Activity", "ComponentActivity", "SkillSpace", "SkillGuide", "SkillStep", "Gateway",
      "Versions", "AgentWorker", "SharedSpace");
  private static final Set<String> IO_TYPES = names("File", "Files", "FileInputStream", "FileOutputStream",
      "FileReader", "FileWriter", "RandomAccessFile", "SQLiteDatabase", "SQLiteOpenHelper",
      "OkHttpClient", "HttpClient", "Retrofit", "Socket", "ServerSocket", "DatagramSocket",
      "URLConnection", "HttpURLConnection", "HttpsURLConnection", "URL", "ProcessBuilder");
  private static final Set<String> IO_CALLS = names("openConnection", "openStream", "openFileInput",
      "openFileOutput", "openInputStream", "openOutputStream", "getSharedPreferences", "execSQL",
      "rawQuery", "getContentResolver", "getFilesDir", "getCacheDir", "getExternalFilesDir");
  private static final Set<String> MODEL_CALLS = names("requestText", "decide", "models", "probe");
  private static final Set<String> PURE_SCRIPTS = names("application/evolution/operations.js",
      "application/evolution/toolkit.js", "application/evolution/skills.js");
  private static final Set<String> NETWORK = names("fetch", "XMLHttpRequest", "WebSocket", "EventSource",
      "WebTransport", "RTCPeerConnection", "importScripts");
  private static final Set<String> GLOBALS = names("globalThis", "window", "self", "global");
  private static final Set<String> SYSTEM = names("Android", "Java", "Packages", "Deno", "Bun",
      "process", "require", "localStorage", "indexedDB", "sessionStorage");
  private static final Set<String> BROWSER_APIS = names("geolocation", "mediaDevices", "credentials",
      "clipboard", "usb", "serial", "bluetooth", "storage");
  private static final Set<String> NODE_MODULES = names("'fs", "'fs/promises", "'net", "'http",
      "'https", "'tls", "'child_process", "'os", "'worker_threads");

  public static List<String> check(Map<String, String> source) {
    return check(source, Collections.emptyMap());
  }

  public static List<String> check(Map<String, String> source, Map<String, List<String>> access) {
    List<String> errors = new ArrayList<>();
    Map<String, String> layers = new HashMap<>();
    Set<String> paths = new TreeSet<>();
    for (String path : new TreeSet<>(source.keySet())) {
      if (path.startsWith("application/") && path.endsWith(".js")) paths.add(path);
      if (!(path.endsWith(".kt") || path.endsWith(".java"))) continue;
      if (path.startsWith(APPS)) {
        paths.add(path);
        new Unit(path, source.get(path)).collect(layers, path.startsWith(APPS+"ui/native/") ? "presentation" : APPS + folder(path, APPS.length()));
        continue;
      }
      if (!path.startsWith("android/")) continue;
      paths.add(path);
      if (!path.startsWith(SKILLS)) continue;
      String layer = folder(path, SKILLS.length());
      if (layer.equals("ui") || layer.equals("icons") || layer.equals("library"))
        new Unit(path, source.get(path)).collect(layers, layer);
    }
    for (String path : paths) {
      Unit unit = new Unit(path, source.get(path));
      if (unit.js) unit.script();
      else unit.nativeCode(layers, access);
      errors.addAll(unit.errors.values());
    }
    return errors;
  }

  private static String folder(String path, int start) {
    int end = path.indexOf('/', start);
    return end < 0 ? "" : path.substring(start, end);
  }

  public static void verify(Map<String, String> source, Map<String, List<String>> access) {
    List<String> errors = check(source, access);
    if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("\n", errors));
  }

  public static void selfCheck() {
    Map<String, String> good = new HashMap<>();
    good.put(SKILLS + "icons/Mark.kt", "@Composable fun Mark() { Canvas(size) {} }");
    good.put(SKILLS + "ui/View.kt", "@Composable fun SkillPage() { Mark(); emit(action) }");
    good.put(SKILLS + "icons/Parser.kt", "object Parser { class Item }");
    good.put(SKILLS + "library/Catalog.kt", "import androidx.compose.runtime.mutableStateOf\nclass Catalog { fun valid() = Parser.valid() }");
    good.put(APPS + "demo/native/Example.kt", "class DemoEngine { fun run() = 1 }");
    good.put(APPS + "demo/native/Start.kt", "class DemoEntry { fun run() = DemoEngine().run() }");
    Map<String,List<String>> access = Collections.singletonMap("demo/DemoEngine.run", Arrays.asList("Start.kt"));
    good.put("android/kernel/Providers.java", "return host.gateway.config();");
    good.put("android/kernel/Storage.kt", "val cache = context.getSharedPreferences(\"vault\",0); val c = host.gateway.config()");
    good.put("android/environment/Documents.java", "getContentResolver().openInputStream(uri); new File(path); Cipher.getInstance(algorithm);");
    good.put("android/app/Example.kt", "@Composable fun Show() { Text(\"File(path)\") /* DemoEngine.run() */ }");
    good.put("application/core/bridge.js", "function call(op){return prompt(op)}");
    good.put("application/evolution/toolkit.js", "Object.prototype.hasOwnProperty.call(input, key)");
    good.put("application/intelligence/test.js", "const re = /fetch\\(/; const help = 'prompt(x)';\n"
        + "// require('fs')\nservice.fetch(); call('knowledge', request)");
    if (!check(good).isEmpty()) throw new IllegalStateException("Rejected legal dependencies: " + check(good));
    String[][] bad = {
        {"executor-compose", SKILLS + "library/Sessions.kt", "import androidx.compose.ui.Modifier"},
        {"executor-compose", "android/kernel/NewTask.kt", "@Composable fun Bad() {}"},
        {"executor-compose", SKILLS + "Executor.kt", "import androidx.compose.ui.Modifier\nclass Executor"},
        {"ui-io", SKILLS + "ui/Page.kt", "import java.io.File as Local"},
        {"ui-io", "android/features/Page.kt", "@Composable fun Page() { url.openConnection() }"},
        {"ui-io", SKILLS + "ui/Page.kt", "host.gateway.requestText(revision, question, null)"},
        {"app-owner", SKILLS + "ui/Page.kt", "DemoEngine().run()"},
        {"skill-direction", SKILLS + "icons/Other.kt", "fun Other(host: Main) {}"},
        {"skill-direction", SKILLS + "library/Session.kt", "fun run() { SkillPage() }"},
        {"skill-direction", "android/kernel/Service.kt", "fun run() { Mark() }"},
        {"model-vault", "android/bridge/Leak.kt", "val c = host.gateway /* note */ .config()"},
        {"model-vault", "android/bridge/Leak.java", "getSharedPreferences(\"vault\",0);"},
        {"app-owner", APPS + "other/native/Rogue.kt", "DemoEngine.run()"},
        {"app-owner", "android/kernel/Bad.java", "DemoEntry.start()"},
        {"app-boundary", APPS + "demo/native/View.kt", "host.versions.live"},
        {"app-boundary", APPS + "demo/native/Access.kt", "guide.host.access.full()"},
        {"access-owner", APPS + "demo/native/Access.kt", "ctx.getSharedPreferences(\"agent_access\", 0)"},
        {"access-owner", "android/app/WorkspacePanel.kt", "access.setFull(true)"},
        {"access-owner", "android/bridge/Bad.kt", "a.access.setFull(true)"},
        {"app-access", APPS + "demo/native/View.kt", "DemoEngine.run()"},
        {"script-network", "application/extra.js", "globalThis['fetch'](url)"},
        {"script-network", "application/extra.js", "const x = `value ${fetch(url)}`"},
        {"script-system", "application/extra.js", "require('fs').readFile(p)"},
        {"script-system", "application/extra.js", "import fs from 'fs'"},
        {"script-system", "application/extra.js", "navigator.geolocation.getCurrentPosition(callback)"},
        {"script-bridge", "application/extra.js", "prompt(json)"},
        {"script-bridge", "application/skills/demo/test.js", "call('apply', edit)"}
    };
    for (String[] test : bad) {
      Map<String, String> sample = new HashMap<>(good);
      sample.put(test[1], "// fixture\n" + test[2]);
      String prefix = test[1] + ":2 [" + test[0] + "]";
      boolean found = false;
      List<String> diagnostics = check(sample,access);
      for (String error : diagnostics) found |= error.startsWith(prefix) && error.contains(" Fix: ");
      if (!found) throw new IllegalStateException("Missing architecture diagnostic " + prefix);
      if (diagnostics.size() != 1) throw new IllegalStateException("Unexpected extra diagnostic " + diagnostics);
    }
  }

  private static final class Unit extends SourceTokens {
    final Map<String, String> errors = new LinkedHashMap<>();
    final String path;

    Unit(String path, String body) {
      super(body, path.endsWith(".js"), path.endsWith(".kt"));
      this.path = path;
    }

    void issue(int i, String rule, String fix) {
      if (errors.containsKey(rule)) return;
      errors.put(rule, path + ":" + line(i) + " [" + rule + "] Unexpected dependency on "
          + at(i) + ". Fix: " + fix);
    }

    // Kotlin's package is shared across directories. An import is not necessary for a reverse edge.
    void collect(Map<String, String> layers, String layer) {
      if (layer.equals("icons") && viewDependency() < 0) layer = "graphics";
      int depth = 0;
      for (int i = 0; i < size(); i++) {
        if (at(i).equals("{")) depth++;
        if (at(i).equals("}")) depth--;
        if (depth != 0 || at(i-1).equals("private")) continue;
        String name = at(i + 1);
        if (name.isEmpty() || !Character.isUpperCase(name.charAt(0))) continue;
        switch (at(i)) {
          case "class": case "interface": case "object": case "fun": case "typealias":
            layers.put(name, layer);
        }
      }
    }

    int viewDependency() {
      for (int i = 0; i < size(); i++) {
        if (at(i).equals("Composable") && at(i-1).equals("@")) return i;
        if (at(i).equals("androidx") && at(i+2).equals("compose")
            && (!at(i+4).equals("runtime") || at(i+6).equals("Composable"))) return i+2;
      }
      return -1;
    }

    void nativeCode(Map<String, String> layers, Map<String,List<String>> access) {
      String app = path.startsWith(APPS) ? folder(path, APPS.length()) : "";
      String file = path.substring(path.lastIndexOf('/') + 1);
      String module = folder(path, "android/".length());
      boolean skill = module.equals("skills");
      String layer = skill ? folder(path, SKILLS.length()) : "";
      boolean icon = layer.equals("icons"), library = layer.equals("library");
      boolean view = icon || layer.equals("ui") || HOST_VIEWS.contains(path);
      boolean executor = !view && (EXECUTORS.contains(module) ||
          path.equals("android/features/Features.java") || path.equals("android/features/ModelAdapter.java"));
      int compose = viewDependency();
      if (executor && compose >= 0)
        issue(compose, "executor-compose", "Return data or callbacks. Render them in a UI file.");
      boolean presentation = view || !executor && (compose >= 0 || module.equals("ui") || path.contains("/ui/"));
      boolean config = module.equals("kernel");
      boolean gateway = contains("Gateway");
      for (int i = 0; i < size(); i++) {
        String t = at(i), next = at(i+1), prev = at(i-1);
        boolean method = next.equals("(") || prev.equals("::");
        boolean model = (prev.equals(".") || prev.equals("::")) && (at(i-2).equals("gateway") || gateway);
        if (presentation || library) {
          boolean type = IO_TYPES.contains(t) && (!prev.equals(".") || at(i-2).equals("io")
              || at(i-2).equals("net") || at(i-2).equals("file") || next.equals("(") || next.equals("as"));
          if (type || method && (IO_CALLS.contains(t) || model && MODEL_CALLS.contains(t)) ||
              (prev.equals(".") && (t.equals("contentResolver") || t.equals("filesDir") || t.equals("cacheDir"))))
            issue(i, "ui-io", "Move IO to a non-UI service, e.g. android/environment/. Call it from the UI.");
        }
        String provider = layers.get(t);
        if (provider != null && provider.startsWith(APPS) && !provider.equals(APPS + app))
          issue(i, "app-owner", "Use a registered service or application action instead of another app’s implementation.");
        if (!app.isEmpty()) {
          boolean screenOwner=app.equals("ui") && file.matches("(AppPages|Behavior|BuildTip|ChatScreen|Connections|SessionMenu|WorkspacePanel|ConversationUI|TurnActions|SkillLibraryPage|SkillPages)[.]kt");
          if (!screenOwner && HOST_INTERNALS.contains(t) && prev.equals(".") && at(i-2).equals("host"))
            issue(i, "app-boundary", "Request the host service through the skill interface.");
          String key = app + "/" + t;
          List<String> owners = access.get(key);
          List<String> members = next.equals(".") || next.equals("::") ? access.get(key + "." + at(i+2)) : null;
          if ((owners != null && !owners.contains(file)) || (members != null && !members.contains(file)))
            issue(i, "app-access", "Route through an existing nativeAccess owner: "
                + (owners != null && !owners.contains(file) ? owners : members) + ".");
        }
        if (skill || executor) {
          String owner = layers.get(t);
          boolean backwards = icon && (HOST_TYPES.contains(t) || "ui".equals(owner) || "library".equals(owner))
              || executor && ("ui".equals(owner) || "icons".equals(owner) || t.equals("SkillPanel"));
          if (backwards)
            issue(i, "skill-direction", "Pass values and callbacks down. Keep rendering and application services independent.");
        }
        if ((t.equals("setFull") && method && (prev.equals(".") || prev.equals("::"))
                && at(i-2).equals("access") && !path.equals("android/features/ConversationUI.kt")
                && !path.equals(APPS+"ui/native/ConversationUI.kt"))
            || (t.equals("getSharedPreferences") && at(i+2).equals("'agent_access")
                && !path.equals("android/kernel/AgentAccess.java")))
          issue(i, "access-owner", "Only the local user controls agent access. Use the host review interface.");
        if (!config && (t.equals("config") && method && model ||
            t.equals("getSharedPreferences") && at(i+2).equals("'vault")))
          issue(i, "model-vault", "Use provider metadata or gateway.ready(). Keep model secrets in the kernel.");
      }
    }

    void script() {
      boolean isolated = PURE_SCRIPTS.contains(path) || path.startsWith("application/skills/")
          || path.startsWith("application/behavior/");
      boolean bridge = path.equals("application/core/bridge.js");
      for (int i = 0; i < size(); i++) {
        String t = at(i), prev = at(i-1), next = at(i+1);
        boolean root = !prev.equals(".") && !prev.equals("function") && !next.equals(":");
        boolean member = prev.equals(".") && GLOBALS.contains(at(i-2));
        if (prev.equals("[") && GLOBALS.contains(at(i-2)) && t.startsWith("'")) {
          t = t.substring(1);
          member = true;
        }
        boolean browser = prev.equals(".") && at(i-2).equals("navigator");
        boolean network = (member || root) && NETWORK.contains(t)
            && (member || next.equals("(") || prev.equals("new") || prev.equals("="));
        if (network || browser && t.equals("sendBeacon") || member && t.equals("open") && next.equals("("))
          issue(i, "script-network", "Request a host skill or the knowledge operation through the bridge.");
        boolean module = (t.equals("import") || t.equals("from")) &&
            (next.startsWith("'node:") || NODE_MODULES.contains(next));
        boolean system = (member || root) && SYSTEM.contains(t)
            && (member || next.equals(".") || next.equals("(") || next.equals("["));
        if (system || module || browser && BROWSER_APIS.contains(t) || t.equals("import") && next.equals("("))
          issue(i, "script-system", "Use the workspace or request an explicit Android capability.");
        if (!bridge && (root || member) && t.equals("prompt") && (member || next.equals("("))
            || isolated && root && t.equals("call") && next.equals("("))
          issue(i, "script-bridge", isolated ? "Consume supplied data. Let the worker invoke host actions."
              : "Use call(op, args). Only core/bridge.js frames native requests.");
      }
    }
  }

  // A lexical check for direct dependencies. Keep prose and generated sources opaque,
  // but scan executable expressions inside Kotlin strings and JS template literals.
  private static class SourceTokens {
    final boolean js, kotlin;
    private final String text;
    private final List<String> tokens = new ArrayList<>();
    private int[] positions;
    private int p;

    SourceTokens(String body, boolean js, boolean kotlin) {
      this.js = js;
      this.kotlin = kotlin;
      text = body == null ? "" : body;
      positions = new int[16 + text.length()/4];
      scan(0);
    }

    int size() { return tokens.size(); }
    boolean contains(String name) { return tokens.contains(name); }
    String at(int i) { return i < 0 || i >= size() ? "" : tokens.get(i); }
    int line(int i) {
      int n = 1;
      for (int j = 0; j < positions[i]; j++) if (text.charAt(j) == '\n') n++;
      return n;
    }

    private void emit(int pos, String value) {
      if (size() == positions.length) positions = Arrays.copyOf(positions, positions.length * 2);
      positions[size()] = pos;
      tokens.add(value);
    }

    private void scan(int depth) {
      int braces = 0;
      while (p < text.length()) {
        int start = p;
        char c = text.charAt(p++);
        if (Character.isWhitespace(c)) continue;
        if (c == '/' && text.startsWith("/", p)) {
          while (p < text.length() && text.charAt(p) != '\n') p++;
        } else if (c == '/' && text.startsWith("*", p)) {
          p++;
          for (int n = 1; n > 0 && p < text.length();) {
            if (text.startsWith("*/", p)) { n--; p += 2; }
            else if (kotlin && text.startsWith("/*", p)) { n++; p += 2; }
            else p++;
          }
        } else if (js && c == '/' && regexStart()) {
          boolean bracket = false;
          while (p < text.length()) {
            char part = text.charAt(p++);
            if (part == '\\' && p < text.length()) p++;
            else if (part == '[') bracket = true;
            else if (part == ']') bracket = false;
            else if (part == '/' && !bracket || part == '\n') break;
          }
          emit(start, "/regex/");
        } else if (c == '\'' || c == '"' || c == '`') {
          quoted(start, c, depth);
        } else if (Character.isJavaIdentifierStart(c)) {
          while (p < text.length() && Character.isJavaIdentifierPart(text.charAt(p))) p++;
          emit(start, text.substring(start, p));
        } else {
          if (c == '{') braces++;
          if (c == '}' && --braces < 0 && depth > 0) return;
          if ((c == ':' && text.startsWith(":", p)) || (c == '?' && text.startsWith(".", p))) {
            p++;
            emit(start, c == ':' ? "::" : ".");
          } else emit(start, String.valueOf(c));
        }
      }
    }

    private boolean regexStart() {
      String prev = at(size()-1);
      return prev.isEmpty() || prev.equals("return") ||
          prev.length() == 1 && "([{=,:;!?&|>".indexOf(prev.charAt(0)) >= 0;
    }

    private void quoted(int start, char quote, int depth) {
      boolean block = !js && quote == '"' && text.startsWith("\"\"", p);
      boolean template = js && quote == '`' || kotlin && quote == '"';
      if (block) p += 2;
      while (p < text.length()) {
        char c = text.charAt(p++);
        if (c == '\\' && !(kotlin && block) && p < text.length()) p++;
        else if (template && c == '$' && text.startsWith("{", p) && depth < 32) {
          emit(p++, "{");
          scan(depth+1);
          emit(p-1, "}");
        } else if (c == quote && (!block || text.startsWith("\"\"", p))) {
          if (block) p += 2;
          String literal = !block && p-start <= 90 ? text.substring(start+1, p-1) : "";
          emit(start, kotlin && quote == '`' ? literal : "'" + literal);
          return;
        }
      }
    }
  }
}
