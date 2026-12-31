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

  // Preferred, then compatible prior release. No external releases approved yet.
  static ComponentPin[] approved(Role role) {
    return new ComponentPin[0];
  }
}
