package app.vivy.android;

import org.json.JSONTokener;

// Untrusted, user-reviewed display data. Neither a command nor proof of a tool action.
final class PreviewResult {
  private PreviewResult() {}
  static final String query="""
      (() => {
        const nodes = document.querySelectorAll('output[data-vivy-result]');
        if (!nodes.length) return null;
        if (nodes.length !== 1) return false;
        const el = nodes[0], rect = el.getBoundingClientRect();
        if (!rect.width || !rect.height || rect.bottom <= 0 || rect.right <= 0 ||
            rect.left >= innerWidth || rect.top >= innerHeight) return false;
        for (let p = el; p; p = p.parentElement) {
          const css = getComputedStyle(p);
          if (css.visibility !== 'visible' || +css.opacity === 0) return false;
        }
        const text = el.innerText.trim();
        return text.length <= 160 ? text : false;
      })()
      """;

  static boolean valid(String text) {
    if (text==null || text.isBlank() || text.length()>160) return false;
    return text.codePoints().noneMatch(c -> Character.isISOControl(c) ||
        Character.getType(c)==Character.SURROGATE ||
        (Character.getType(c)==Character.FORMAT && c!=0x200D && c!=0x200C) ||
        c==0x2028 || c==0x2029);
  }

  static String decode(String raw) {
    if (raw==null || raw.length()>962 || !raw.startsWith("\"")) return null;
    try {
      JSONTokener decoder=new JSONTokener(raw);
      Object value=decoder.nextValue();
      return value instanceof String s && decoder.nextClean()==0 && valid(s) ? s : null;
    } catch (Exception malformed) { return null; }
  }
}
