// The environment is versioned with the policy that operates it.
// Every registered operation has one definition for discovery and dispatch.
const environment = (() => {
  const tools = new Map();
  function register(op, args, description, run, check = () => true) {
    if (
      !/^[a-z][a-z0-9_]{0,47}$/.test(op) ||
      tools.has(op) || !args || typeof args !== "object" || Array.isArray(args) || "op" in args ||
      typeof description !== "string" || !description.trim() ||
      typeof run !== "function" ||
      typeof check !== "function"
    )
      throw Error("Invalid or duplicate operation");
    tools.set(op, { op, args:{...args}, description, run, check });
  }
  function registered(op) {
    const tool = tools.get(op);
    if (!tool) throw Error("Unknown operation. Choose a registered tool.");
    return tool;
  }
  function invoke(action, seen) {
    return registered(action.op).run(action, seen);
  }
  function example(op, fields) {
    const tool = registered(op);
    if (fields && "op" in fields) throw Error("Example cannot change operation");
    return { op, ...tool.args, ...fields };
  }
  function catalog() {
    return Array.from(tools.values(), ({ op, description }) => ({example:example(op),description}));
  }
  function promptCatalog() {
    return catalog().filter(tool => tool.example.op !== "resume");
  }
  function verify() {
    return (
      ["list", "read", "write", "observe"].every((k) => tools.has(k)) &&
      Array.from(tools.values()).every((t) => t.check() === true)
    );
  }
  return { register, invoke, example, catalog, promptCatalog, verify };
})();
