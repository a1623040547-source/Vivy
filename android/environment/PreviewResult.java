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
        const el = nodes[0], text = el.innerText.trim();
        if (!text || text.length > 160 || el.textContent.length > 512) return false;
        // A transparent-to-input cover can still hide the result. Include such
        // layers in this synchronous hit test and restore styles before paint.
        const sheet = new CSSStyleSheet();
        sheet.replaceSync('* { pointer-events: auto !important }');
        const saved = Array.from(document.adoptedStyleSheets);
        try {
          document.adoptedStyleSheets = [...saved, sheet];
          const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
          const range = document.createRange();
          let checked = 0;
          for (let n; (n = walker.nextNode());) {
            if (!n.data.trim()) continue;
            const owner = n.parentElement;
            for (let p = owner; p; p = p.parentElement) {
              const css = getComputedStyle(p);
              if (css.visibility !== 'visible' || +css.opacity < .5) return false;
            }
            const ink = getComputedStyle(owner).webkitTextFillColor;
            if (ink === 'transparent' || ink === 'rgba(0, 0, 0, 0)') return false;
            for (let i = 0; i < n.length;) {
              const start = i;
              i += n.data.codePointAt(i) > 65535 ? 2 : 1;
              if (!n.data.slice(start, i).trim()) continue;
              range.setStart(n, start);
              range.setEnd(n, i);
              const r = range.getBoundingClientRect();
              if (r.width < 1 || r.height < 1 || r.left < 0 || r.top < 0 ||
                  r.right > innerWidth || r.bottom > innerHeight) return false;
              for (const dy of [.3, .5, .7]) {
                if (document.elementFromPoint(r.left + r.width / 2,
                    r.top + r.height * dy) !== owner) return false;
              }
              checked++;
            }
          }
          return checked && el.innerText.trim() === text ? text : false;
        } finally {
          document.adoptedStyleSheets = saved;
        }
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
