// Add pure tools here with env.register("group.name", "arguments", (args, env) => result).
// They become available to discovery, batch operations and isolated programs on activation.
function installTools(env) {}
// Worker-level operations that need an existing host capability may instead use
// environment.register(name, exampleArgs, description, run, selfCheck).
