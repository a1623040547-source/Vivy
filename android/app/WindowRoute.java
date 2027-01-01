package app.vivy.android;

/** A same-build navigation address, never a saved command or form submission. */
public final class WindowRoute {
  final String kind, id, version;
  final boolean parent;

  WindowRoute(String kind, String id, String version, boolean parent) {
    this.kind = kind;
    this.id = id;
    this.version = version;
    this.parent = parent;
  }

  String[] save(long build, String thread, String mount) {
    return new String[] {Long.toString(build), thread, mount, kind, id, version, parent ? "1" : "0"};
  }

  static WindowRoute read(String[] data, long build, String thread, String mount) {
    if (data == null || data.length != 7 || thread == null || thread.isEmpty()
        || !Long.toString(build).equals(data[0]) || !thread.equals(data[1])
        || mount == null || mount.isEmpty() || !mount.equals(data[2])) return null;
    for (String value : data) if (value == null) return null;
    boolean parent = "1".equals(data[6]);
    if (!parent && !"0".equals(data[6])) return null;
    if (!"skills".equals(data[3]) && !"apps".equals(data[3]) && !"connection".equals(data[3])) return null;
    if ("connection".equals(data[3])) {
      if (!data[5].isEmpty() || !(data[4].isEmpty() || data[4].matches("image|video|audio|3d"))) return null;
    } else if (data[4].isEmpty() != data[5].isEmpty() || (parent && data[4].isEmpty())) return null;
    return new WindowRoute(data[3], data[4], data[5], parent);
  }
}
