package app.vivy.android;

import java.util.*;
import java.util.regex.*;
import org.json.*;

// Compile a bounded UI language to ScreenSpec's native Compose tree. Only the
// renderer can run Android code. No class loading or evaluation of Kotlin text.
final class CompositionCompiler {
  private static final Pattern TOKEN =
      Pattern.compile(
          "//[^\\n]*|\\s+|[A-Za-z_][A-Za-z0-9_]*|[0-9]+|[(){},=+;]|\"(?:[^\"\\\\\\n]|\\\\.)*+\"");
  private final Map<String, Node> functions = new HashMap<>();
  private final List<Node> roots = new ArrayList<>();
  private final JSONObject layout;
  private int budget = 1024;

  private CompositionCompiler(JSONObject layout) {
    this.layout = layout;
  }

  static JSONObject compile(JSONObject source, JSONObject layout) throws Exception {
    CompositionCompiler compiler = new CompositionCompiler(layout);
    // Schema 1 projects created before composer extensions omit these roots.
    for (String name : new String[] {"composerStart", "composerEnd", "composerAbove"}) {
      if (!layout.has(name)) layout.put(name, new JSONArray());
    }
    SortedSet<String> paths = new TreeSet<>();
    for (Iterator<String> i = source.keys(); i.hasNext(); ) {
      String path = i.next();
      if (path.startsWith("application/presentation/") && path.endsWith(".compose"))
        paths.add(path);
    }
    for (String path : paths) compiler.new Parser(path, source.getString(path)).parse();
    for (Node root : compiler.roots) {
      JSONArray target;
      if (root.name.equals("Panel")) {
        JSONObject panel = root.eval(Collections.emptyMap());
        target = new JSONArray();
        layout.getJSONArray("panels").put(panel.put("children", target));
      } else {
        root.check(
            root.attrs.isEmpty() && root.name.matches("Top|Home|Bottom|ComposerStart|ComposerEnd|ComposerAbove"),
            "Expected Top, Home, Bottom, ComposerStart, ComposerEnd, ComposerAbove or Panel");
        target = layout.getJSONArray(Character.toLowerCase(root.name.charAt(0)) + root.name.substring(1));
      }
      compiler.expand(root.body, Collections.emptyMap(), target, 0);
    }
    return layout;
  }

  private void expand(List<Node> nodes, Map<String, String> scope, JSONArray into, int depth)
      throws Exception {
    for (Node node : nodes) {
      node.check(--budget >= 0 && depth < 24, "Recursive or oversized composition");
      JSONObject props = node.eval(scope);
      Node fn = functions.get(node.name);
      if (fn != null) {
        node.check(
            node.body.isEmpty() && props.length() == fn.params.size(),
            "Wrong arguments to " + node.name);
        Map<String, String> args = new HashMap<>();
        for (String key : fn.params) {
          node.check(props.has(key), "Missing parameter " + key);
          args.put(key, props.getString(key));
        }
        expand(fn.body, args, into, depth + 1);
      } else {
        node.check(
            props.has("id") && !props.has("children") && !props.has("kind"),
            "Use an id and a child block");
        String kind = Character.toLowerCase(node.name.charAt(0)) + node.name.substring(1);
        props.put("kind", kind);
        for (String key : new String[] {"gap", "weight", "padding"}) {
          if (props.has(key)) props.put(key, Integer.parseInt(props.getString(key)));
        }
        if (props.has("args")) props.put("args", new JSONObject(props.getString("args")));
        into.put(props.getString("id"));
        layout.getJSONArray("components").put(props);
        if (!node.body.isEmpty()) {
          JSONArray children = new JSONArray();
          props.put("children", children);
          expand(node.body, scope, children, depth + 1);
        }
      }
    }
  }

  private static final class Node {
    final String name, location;
    final List<Node> body = new ArrayList<>();
    final Map<String, List<String>> attrs = new LinkedHashMap<>();
    final Set<String> params = new HashSet<>();

    Node(String name, String location) {
      this.name = name;
      this.location = location;
    }

    void check(boolean ok, String message) {
      if (!ok) throw new IllegalArgumentException(location + " " + message);
    }

    JSONObject eval(Map<String, String> scope) throws Exception {
      JSONObject obj = new JSONObject();
      for (Map.Entry<String, List<String>> entry : attrs.entrySet()) {
        StringBuilder text = new StringBuilder();
        for (String token : entry.getValue()) {
          if (token.startsWith("\"")) text.append(new JSONTokener(token).nextValue());
          else if (Character.isDigit(token.charAt(0))) text.append(token);
          else {
            check(scope.containsKey(token), "Unbound parameter " + token);
            text.append(scope.get(token));
          }
          check(text.length() <= 4000, "Attribute too long");
        }
        obj.put(entry.getKey(), text.toString());
      }
      return obj;
    }
  }

  private final class Parser {
    final String path, input;
    final Matcher lexer;
    String token;
    int offset, line = 1;

    Parser(String path, String input) {
      this.path = path;
      this.input = input;
      lexer = TOKEN.matcher(input);
      advance();
    }

    String location() {
      return path + ":" + line;
    }

    void check(boolean ok, String reason) {
      if (!ok) throw new IllegalArgumentException(location() + " " + reason);
    }

    void advance() {
      while (offset < input.length()) {
        lexer.region(offset, input.length());
        check(lexer.lookingAt(), "Invalid token");
        token = lexer.group();
        offset = lexer.end();
        if (token.startsWith("//")) continue;
        if (!Character.isWhitespace(token.charAt(0))) return;
        for (int i = 0; i < token.length(); i++) if (token.charAt(i) == '\n') line++;
      }
      token = "";
    }

    boolean accept(String wanted) {
      if (!token.equals(wanted)) return false;
      advance();
      return true;
    }

    void expect(String wanted) {
      check(accept(wanted), "Expected " + wanted);
    }

    String take() {
      String result = token;
      check(!token.isEmpty(), "Unexpected end");
      advance();
      return result;
    }

    String name() {
      check(token.matches("[A-Za-z_][A-Za-z0-9_]*"), "Expected a name");
      return take();
    }

    Node node(boolean function, int depth) {
      check(depth < 16 && --budget >= 0, "Too many nodes or nesting levels");
      String loc = location();
      Node result = new Node(name(), loc);
      if (accept("(") && !accept(")")) {
        do {
          String key = name();
          if (function) check(result.params.add(key), "Duplicate parameter " + key);
          else {
            expect("=");
            List<String> expr = new ArrayList<>();
            do {
              expr.add(take());
            } while (accept("+"));
            check(result.attrs.put(key, expr) == null, "Duplicate attribute " + key);
          }
        } while (accept(","));
        expect(")");
      }
      if (accept("{")) {
        while (!accept("}")) result.body.add(node(false, depth + 1));
      }
      accept(";");
      return result;
    }

    void parse() {
      while (!token.isEmpty()) {
        boolean function = accept("fun");
        Node n = node(function, 0);
        if (function) {
          n.check(
              !n.body.isEmpty() && functions.put(n.name, n) == null, "Empty or duplicate function");
        } else roots.add(n);
      }
    }
  }
}
