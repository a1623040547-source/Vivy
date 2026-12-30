package app.vivy.android;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Only explicit deliveries opt into reading. Never interpret a chat link as a file. */
final class DeliveredDocument {
  static final int MAX = 256 * 1024;

  static String extension(String source, String filename) {
    if (!"delivery".equals(source)) return "";
    int dot = filename.lastIndexOf('.');
    if (dot <= 0) return "";
    return switch (filename.substring(dot + 1).toLowerCase(Locale.ROOT)) {
      case "md", "markdown" -> "md";
      case "htm", "html" -> "html";
      default -> "";
    };
  }

  static byte[] inline(String name, String body) throws IOException {
    if (name.length() > 96 || !name.equals(name.strip()) || name.contains("/") || name.contains("\\")
        || name.chars().anyMatch(Character::isISOControl) || extension("delivery", name).isEmpty())
      throw new IOException("filename");
    if (body.length() > MAX || !StandardCharsets.UTF_8.newEncoder().canEncode(body))
      throw new IOException("content");
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    text(bytes);
    return bytes;
  }

  static String label(String extension, String filename) {
    String name = filename.replaceAll("[\\p{Cc}\\p{Cf}]", "").trim();
    if (name.length() > 96) name = name.substring(0, Character.isHighSurrogate(name.charAt(95)) ? 95 : 96) + "…";
    return (extension.equals("md") ? "Markdown" : "HTML") + " · " + name;
  }

  static String text(byte[] data) throws IOException {
    if (data.length == 0 || data.length > MAX) throw new IOException("size");
    String value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
    if (value.startsWith("\ufeff")) value = value.substring(1);
    if (value.isBlank() || value.chars().anyMatch(c ->
        Character.isISOControl(c) && c != '\t' && c != '\r' && c != '\n')) throw new IOException("text");
    return value.replace("\r\n", "\n").replace('\r','\n');
  }

  static void bind(MessageDigest hash, String thread, int seq, String ext) {
    hash.update(("document/" + thread + "/" + seq + "/" + ext + "/").getBytes(StandardCharsets.UTF_8));
  }

  static String verified(byte[] bytes, String thread, int seq, String stored) throws Exception {
    if (seq <= 0 || !stored.matches("delivery[.][a-f0-9]{64}[.](md|html)")) throw new IOException("binding");
    MessageDigest hash = MessageDigest.getInstance("SHA-256");
    bind(hash, thread, seq, stored.substring(74));
    StringBuilder hex = new StringBuilder();
    for (byte b : hash.digest(bytes)) hex.append(String.format(Locale.ROOT, "%02x", b));
    if (!stored.substring(9, 73).contentEquals(hex)) throw new IOException("changed");
    return text(bytes);
  }
}
