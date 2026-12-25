package app.vivy.android;

import app.vivy.android.GitHub.Failure;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;

/** Freeze a bounded export before opening a network connection. Never walk the device. */
final class GitFiles {
  private static final Pattern PRIVATE_PATH = Pattern.compile(
      "(?i)(?:\\.git|\\.ssh|\\.aws|\\.gnupg|\\.gradle|\\.idea|\\.env(?:\\..*)?|\\.netrc|"
          + "\\.npmrc|\\.pypirc|\\.git-credentials|local\\.properties|google-services\\.json|"
          + "secrets?|credentials?|signing|keystore|id_(?:rsa|dsa|ecdsa|ed25519)|"
          + "(?:secrets?|credentials?|keystore|signing|service[-_]?account)\\..*|"
          + ".*\\.(?:p12|pfx|jks|keystore|key|pem|der|kdbx|sqlite3?|db|vivy|apk|aab))");
  private static final Pattern SECRET = Pattern.compile(
      "(?i)-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----|github_pat_[a-z0-9_]{20,}|gh[pousr]_[a-z0-9]{20,}"
          + "|\\bsk-[a-z0-9_-]{20,}|\\bAKIA[A-Z0-9]{16}\\b|\\bAIza[a-z0-9_-]{35}"
          + "|\\bBearer[ \\t]+[a-z0-9._~-]{16,}"
          + "|(?<![a-z0-9_-])(?:api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|"
          + "password|private[_-]?key|auth[_-]?token|token|secret)\\b[\"']?[ \\t]*[:=][ \\t]*"
          + "[\"'][a-z0-9_+/=.~-]{8,}"
          + "|(?m)^[ \\t]*(?:token|api[_-]?key|secret|password|client[_-]?secret|access[_-]?token)"
          + "[ \\t]*[:=][ \\t]*[a-z0-9_+/=.~-]{12,}[ \\t]*$");
  final SortedMap<String, byte[]> files = new TreeMap<>();
  long bytes;

  static void publicText(String value, String token) throws Failure {
    if (value.contains(token) || SECRET.matcher(value).find()) throw new Failure("private_file");
  }

  static void validatePath(String path) throws Failure {
    if (path.isEmpty() || path.length() > 1024 || path.indexOf('\\') >= 0
        || !StandardCharsets.UTF_8.newEncoder().canEncode(path)) throw new Failure("invalid");
    for (String part : path.split("/", -1)) {
      if (part.isEmpty() || part.endsWith(".") || !part.equals(part.trim())
          || part.matches("(?s).*[\\p{Cc}\\p{Cf}].*")
          || part.getBytes(StandardCharsets.UTF_8).length > 255) throw new Failure("invalid");
      if (PRIVATE_PATH.matcher(part).matches()) throw new Failure("private_file");
    }
  }

  GitFiles(Map<String, byte[]> input, String prefix, String token) throws Failure {
    if (input == null || input.isEmpty()) throw new Failure("invalid");
    if (input.size() > 1024) throw new Failure("too_large");
    Set<String> folded = new HashSet<>();
    for (Map.Entry<String, byte[]> item : input.entrySet()) {
      if (item.getKey() == null || item.getValue() == null) throw new Failure("invalid");
      String path = (prefix.isEmpty() ? "" : prefix + "/") + item.getKey();
      validatePath(path);
      publicText(path, token);
      bytes += item.getValue().length;
      if (bytes > 8 * 1024 * 1024 || item.getValue().length > 4 * 1024 * 1024)
        throw new Failure("too_large");
      byte[] data = item.getValue().clone();
      publicText(new String(data, StandardCharsets.ISO_8859_1), token);
      files.put(path, data);
      if (!folded.add(path.toLowerCase(Locale.ROOT))) throw new Failure("invalid");
    }
    for (String path : folded) {
      for (int i = path.indexOf('/'); i > 0; i = path.indexOf('/', i + 1))
        if (folded.contains(path.substring(0, i))) throw new Failure("invalid");
    }
  }

  static String blob(byte[] bytes) throws Exception {
    MessageDigest hash = MessageDigest.getInstance("SHA-1");
    hash.update(("blob " + bytes.length + "\0").getBytes(StandardCharsets.US_ASCII));
    StringBuilder id = new StringBuilder(40);
    for (byte b : hash.digest(bytes)) {
      id.append(Character.forDigit((b & 255) >>> 4, 16));
      id.append(Character.forDigit(b & 15, 16));
    }
    return id.toString();
  }
}
