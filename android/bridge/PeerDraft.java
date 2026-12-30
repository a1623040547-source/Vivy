package app.vivy.android;

import java.util.UUID;

/** A public, untrusted text envelope. Never addresses a local task or grants authority. */
final class PeerDraft {
  private static final String PREFIX = "Vivy draft 1 / ";
  private static final String REQUEST = "Vivy request 1 / ";
  private static final String RESULT = "Vivy result 1 / ";
  private static final String UUID4 = "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
  record Note(String id, String text, String replyTo) {
    Note(String id,String text) { this(id,text,null); }
    Note linked(String requestId) {
      return new Note(UUID.randomUUID().toString(),text,requestId);
    }
    boolean request() { return "".equals(replyTo); }
    boolean result() { return replyTo!=null && !request(); }
    String wire() {
      String header = result() ? RESULT + id + " / " + replyTo : (request() ? REQUEST : PREFIX) + id;
      return header + "\n" + text;
    }
  }
  static String slot(String thread,String path) {
    return "peer.link:"+thread.length()+":"+thread+":"+path;
  }
  // Keep the one-line wire contract. Overlong drafts stay editable and cannot be sent.
  static String preview(String text) {
    return text.replaceAll("[\\r\\n\\t]+"," ").trim();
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
    if (wire==null || wire.length()>500) return null;
    String prefix=wire.startsWith(RESULT)?RESULT:wire.startsWith(REQUEST)?REQUEST:PREFIX;
    int end=wire.indexOf('\n');
    if (!wire.startsWith(prefix) || end<prefix.length()) return null;
    String[] ids=wire.substring(prefix.length(),end).split(" / ",-1);
    String text=wire.substring(end+1);
    if (ids.length!=(prefix.equals(RESULT)?2:1) || !valid(text)) return null;
    for(String id:ids) if(!id.matches(UUID4)) return null;
    return new Note(ids[0],text,ids.length==2?ids[1]:prefix.equals(REQUEST)?"":null);
  }
  static Note create(String text) {
    if (!valid(text)) throw new IllegalArgumentException();
    return new Note(UUID.randomUUID().toString(),text);
  }
}
