// This function is also loaded as source into a fresh JS isolate. Keep it
// independent of the DOM, the Android bridge and mutable worker globals.
function transaction(input, editable, install, work, memory, seen) {
  "use strict";
  const source = new Map(Object.entries(input.source));
  const original = new Map(Object.entries(input.original));
  const staged = new Map();
  const read = new Set(seen);
  const tools = new Map();
  const paths = (root = "") =>
    Array.from(source.keys())
      .filter((p) => p.startsWith(root))
      .sort();
  function requireFile(path) {
    if (!source.has(path)) {
      const name = String(path).split("/").pop();
      const matches = paths().filter(p => p.endsWith("/" + name)).slice(0,5);
      throw Error("No file at " + path + (matches.length ? ". Exact paths: " + matches.join(", ")
        : ". List the parent or search for the class before retrying. Do not repeat this path."));
    }
    return source.get(path);
  }
  function stage(path, text) {
    if (!editable(path)) throw Error("Protected or invalid path: " + path);
    if (text === null) source.delete(path);
    else {
      if (typeof text !== "string" || !text.trim() || text.length > 96000)
        throw Error("Invalid size for " + path);
      if (path.endsWith(".json")) {
        try { JSON.parse(text); }
        catch (error) {
          const hint = path.startsWith("application/tools/") ?
            " Tool fields: description, inputs, steps, tests. See prompt_trace module operations." : "";
          throw Error(path + ": " + error.message + ". Use valid JSON without trailing commas." + hint);
        }
      }
      source.set(path, text);
    }
    if (text === (input.source[path] ?? null)) staged.delete(path);
    else staged.set(path, text);
    read.add(path);
    return path;
  }
  function base(path) {
    return original.has(path)
      ? original.get(path)
      : (input.source[path] ?? null);
  }
  function changes() {
    return Array.from(new Set([...original.keys(), ...staged.keys()])).filter(
      (p) => (source.get(p) ?? null) !== base(p),
    );
  }
  const fs = {
    list: paths,
    stat(path) {
      const value = requireFile(path);
      return {
        path,
        editable: editable(path),
        characters: value.length,
        lines: value.split("\n").length,
      };
    },
    read(path, start = 1, end) {
      const text = requireFile(path);
      if (
        !Number.isInteger(start) ||
        start < 1 ||
        (end != null && (!Number.isInteger(end) || end < start))
      )
        throw Error("Use 1-based line numbers.");
      if (start === 1 && end == null) {
        read.add(path);
        return text;
      }
      return text
        .split("\n")
        .slice(start - 1, end)
        .join("\n");
    },
    search(pattern, root = "", limit = 30) {
      if (
        typeof pattern !== "string" ||
        !pattern.length ||
        pattern.length > 1000
      )
        throw Error("Use a nonempty literal.");
      const hits = [],
        needle = pattern.toLowerCase();
      for (const path of paths(root)) {
        const lines = source.get(path).split("\n");
        for (let i = 0; i < lines.length; i++) {
          const offset = lines[i].toLowerCase().indexOf(needle);
          if (offset < 0) continue;
          hits.push({
            path,
            line: i + 1,
            text: lines[i].slice(Math.max(0, offset - 80), offset + 160),
          });
          if (hits.length >= Math.min(120, limit)) return hits;
        }
      }
      return hits;
    },
    write(path, value) {
      if (source.has(path) && !read.has(path))
        throw Error(
          "Read before replacing " + path + " or use a unique patch.",
        );
      if (typeof value !== "string") throw Error("Write text only.");
      return stage(path, value);
    },
    patch(path, find, replace) {
      if (!source.has(path) && typeof find === "string" && find.length && find.length <= 1000) {
        const matches = fs.search(find, "", 6).map(({path,line}) => ({path,line}));
        if (matches.length) throw Error(JSON.stringify({missingPath:path,literalMatches:matches}));
      }
      const text = requireFile(path);
      if (
        typeof find !== "string" ||
        !find ||
        typeof replace !== "string" ||
        text.indexOf(find) < 0 ||
        text.indexOf(find) !== text.lastIndexOf(find)
      )
        throw Error("Expected exactly one literal match in " + path);
      if (find === replace) throw Error("No change in " + path);
      const updated = text.replace(find, () => replace);
      // A unique literal can be a property name. Require inspection before
      // removing or renaming fields in an existing configuration.
      if (path.endsWith(".json") && !read.has(path)) {
        const before = JSON.parse(text), after = JSON.parse(updated);
        if (before && typeof before === "object" && !Array.isArray(before)) {
          const removed = Object.keys(before).filter(k =>
            !after || !Object.prototype.hasOwnProperty.call(after, k));
          if (removed.length)
            throw Error("Patch would remove JSON fields: " + JSON.stringify(removed).slice(0, 240)
              + ". No changes saved. Read " + path + " before changing its structure.");
        }
      }
      return stage(path, updated);
    },
    remove(path) {
      requireFile(path);
      return stage(path, null);
    },
    copy(path, to) {
      if (source.has(to)) throw Error("Destination exists: " + to);
      return stage(to, requireFile(path));
    },
    move(path, to) {
      fs.copy(path, to);
      fs.remove(path);
      return to;
    },
    diff(path) {
      const before = base(path),
        after = source.get(path) ?? null;
      const a = before === null ? [] : before.split("\n"),
        b = after === null ? [] : after.split("\n");
      let i = 0,
        j = 0;
      while (i < a.length && i < b.length && a[i] === b[i]) i++;
      while (
        j < a.length - i &&
        j < b.length - i &&
        a[a.length - 1 - j] === b[b.length - 1 - j]
      )
        j++;
      return {
        path,
        line: i + 1,
        removed: a.slice(i, a.length - j).join("\n"),
        added: b.slice(i, b.length - j).join("\n"),
      };
    },
  };
  function register(name, help, run) {
    if (
      !/^[a-z][\w.]{0,63}$/.test(name) ||
      tools.has(name) ||
      typeof run !== "function" ||
      !help
    )
      throw Error("Invalid operation " + name + ". Use env.register(uniqueName, help, run). The third argument must be a function taking (args, env).");
    tools.set(name, { help, run });
  }
  const env = {
    fs,
    memory,
    register,
    discover: () => Array.from(tools, ([name, t]) => ({ name, help: t.help })),
    inspect(area) {
      if (!area) return input.facts;
      if (!Object.prototype.hasOwnProperty.call(input.facts, area))
        throw Error("Unknown area: " + area);
      return input.facts[area];
    },
    execute(name, args = {}) {
      const tool = tools.get(name);
      if (!tool) throw Error("Unknown operation " + name + ". Use discover.");
      return tool.run(args, env);
    },
    observe: () => ({
      ...input.facts.runtime,
      changes: changes(),
      staged: Array.from(staged.keys()),
    }),
  };
  register("discover", "List operations and arguments", env.discover);
  register(
    "inspect",
    "area? state, app, device, runtime, cache or versions",
    (a) => env.inspect(a.area),
  );
  register("observe", "Verification and staged changes", env.observe);
  register("filesystem.list", "root?", (a) => fs.list(a.root));
  register("filesystem.stat", "path", (a) => fs.stat(a.path));
  register("filesystem.read", "path,start?,end? (lines, inclusive)", (a) =>
    fs.read(a.path, a.start, a.end),
  );
  register("filesystem.search", "pattern,root?,limit?", (a) =>
    fs.search(a.pattern ?? a.query, a.root, a.limit),
  );
  register("filesystem.write", "path,value", (a) => fs.write(a.path, a.value));
  register("filesystem.patch", "path,find,replace", (a) =>
    fs.patch(a.path, a.find, a.replace),
  );
  register("filesystem.copy", "path,to", (a) => fs.copy(a.path, a.to));
  register("filesystem.move", "path,to", (a) => fs.move(a.path, a.to));
  register("filesystem.remove", "path", (a) => fs.remove(a.path));
  register("filesystem.diff", "path", (a) => fs.diff(a.path));
  register("memory.read", "key (temporary task data)", (a) =>
    Object.prototype.hasOwnProperty.call(memory, a.key) ? memory[a.key] : null,
  );
  register("memory.write", "key,value", (a) => {
    if (!/^[a-z][a-z0-9_]{0,47}$/i.test(a.key))
      throw Error("Invalid memory key");
    memory[a.key] = a.value;
    return a.key;
  });
  install(env);
  const result = work(env);
  if (result && typeof result.then === "function")
    throw Error("Use a synchronous program.");
  return {
    result: result ?? null,
    edits: Object.fromEntries(staged),
    memory,
    seen: Array.from(read),
  };
}
