package app.vivy.android;

import java.util.UUID;

/** A public, untrusted text envelope. Never addresses a local task or grants authority. */
final class PeerDraft {
  private static final String PREFIX = "Vivy draft 1 / ";
  record Note(String id, String text) {
    String wire() { return PREFIX + id + "\n" + text; }
  }
  static boolean valid(String text) {
    if (text == null || text.isEmpty() || text.length() > 400 || !text.trim().equals(text)) return false;
    boolean content=false;
    for (int i=0; i<text.length();) {
      int cp=text.codePointAt(i);
      int type=Character.getType(cp);
      if (Character.isISOControl(cp) || type==Character.FORMAT || type==Character.SURROGATE ||
          type==Character.LINE_SEPARATOR || type==Character.PARAGRAPH_SEPARATOR) return false;
      if (!Character.isSpaceChar(cp) && type!=Character.NON_SPACING_MARK) content=true;
      i+=Character.charCount(cp);
    }
    return content;
  }
  static Note parse(String wire) {
    int end=PREFIX.length()+36;
    if (wire==null || wire.length()<=end || wire.length()>end+401 ||
        !wire.startsWith(PREFIX) || wire.charAt(end)!='\n') return null;
    String id=wire.substring(PREFIX.length(),end), text=wire.substring(end+1);
    if (!valid(text) || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")) return null;
    return new Note(id,text);
  }
  static Note create(String text) {
    if (!valid(text)) throw new IllegalArgumentException();
    return new Note(UUID.randomUUID().toString(),text);
  }
}
