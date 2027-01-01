package app.vivy.android;

import app.vivy.components.ComponentCache.Role;

/** Release inputs reviewed with the host. Never read pins from a project or a download. */
final class ComponentPin {
  static final String DEVELOPMENT = "b3e4551bee3a815fee6ccde8167b6058df6d8c27d78d7604ea32de6cede1ee9c";
  final Role role;
  final int revision;
  final long bytes;
  final String name, signer, sha;

  ComponentPin(Role role, int revision, long bytes, String signer, String sha) {
    if (role == null || revision < 1 || revision > 2 || bytes < 1 || bytes > 512L*1024*1024
        || !signer.matches("[0-9a-f]{64}") || signer.equals(DEVELOPMENT)
        || !sha.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid component release");
    this.role = role;
    this.revision = revision;
    this.bytes = bytes;
    this.signer = signer;
    this.sha = sha;
    name = "app.vivy.components." + (role == Role.BUILDER ? "builder" : "runtime") + ".v" + revision;
  }

  boolean matches(String pkg, long version, long length, String certificate, String digest) {
    return name.equals(pkg) && version == revision && bytes == length
        && signer.equals(certificate) && sha.equals(digest);
  }

  static ComponentPin[] approved(Role role, java.util.Properties manifest) throws java.io.IOException {
    String key = role == Role.BUILDER ? "builder" : "runtime";
    String versions = manifest.getProperty(key, "");
    if (!versions.matches("1|2|2,1")) throw new java.io.IOException("Unsupported " + key + " revisions");
    java.util.List<ComponentPin> pins = new java.util.ArrayList<>();
    for (String version : versions.split(",")) {
      String[] fields = manifest.getProperty("app.vivy.components." + key + ".v" + version, "").split(":", -1);
      if (fields.length != 3) throw new java.io.IOException("Missing " + key + " release");
      try {
        pins.add(new ComponentPin(role, Integer.parseInt(version), Long.parseLong(fields[0]), fields[1], fields[2]));
      } catch (IllegalArgumentException invalid) {
        throw new java.io.IOException("Invalid " + key + " release", invalid);
      }
    }
    return pins.toArray(new ComponentPin[0]);
  }
}
