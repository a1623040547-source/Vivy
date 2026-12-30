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
          // A more specific !important rule may still hide painted layers from hit testing.
          const bounds = el.getBoundingClientRect(), all = document.getElementsByTagName('*');
          if (all.length > 4096) return false;
          for (const layer of all) {
            if (getComputedStyle(layer).pointerEvents !== 'none') continue;
            const r = layer.getBoundingClientRect();
            if (r.right > bounds.left && r.left < bounds.right &&
                r.bottom > bounds.top && r.top < bounds.bottom) return false;
          }
          // Estimate contrast for composited solid fills. A bitmap, gradient or
          // blend below translucent ink needs pixel evidence we cannot infer here.
          function rgba(color) {
            if (!color.startsWith('rgb')) return null;
            const parts = color.slice(color.indexOf('(')+1,-1).split(',').map(Number);
            if (parts.length === 3) parts.push(1);
            return parts.length === 4 && parts.every(Number.isFinite) ? parts : null;
          }
          const over = (fg,bg,a) => bg.map((v,i) => v + (fg[i]-v)*a);
          function light(rgb) {
            const [r,g,b] = rgb.map(n => n/255).map(n =>
                n <= .04045 ? n/12.92 : ((n+.055)/1.055)**2.4);
            return .05 + .2126*r + .7152*g + .0722*b;
          }
          function readable(owner) {
            let ink = rgba(getComputedStyle(owner).webkitTextFillColor);
            if (!ink) return false;
            let paper = [255,255,255], solid = false;
            const layers = [];
            for (let p = owner; p; p = p.parentElement) {
              const css = getComputedStyle(p);
              if (css.mixBlendMode !== 'normal') return false;
              const fill = solid ? [0,0,0,0] : rgba(css.backgroundColor);
              if (!fill || (!solid && (css.backgroundImage !== 'none' ||
                  css.boxShadow.includes('inset')))) return false;
              layers.push([fill,+css.opacity]);
              solid = (solid || fill[3] === 1) && +css.opacity === 1;
            }
            let under = paper;
            for (let i = layers.length-1; i >= 0; i--) {
              const [fill,alpha] = layers[i];
              layers[i] = [under,alpha];
              under = over(fill,under,fill[3]);
            }
            let a = over(ink,under,ink[3]), b = under;
            for (const [base,alpha] of layers) {
              a = over(a,base,alpha);
              b = over(b,base,alpha);
            }
            const ratio = light(a)/light(b);
            return Math.max(ratio,1/ratio) >= 3;
          }
          const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
          const range = document.createRange();
          let checked = 0;
          for (let n; (n = walker.nextNode());) {
            if (!n.data.trim()) continue;
            const owner = n.parentElement;
            let opacity = 1;
            for (let p = owner; p; p = p.parentElement) {
              const css = getComputedStyle(p);
              opacity *= +css.opacity;
              if (css.visibility !== 'visible' || opacity < .5 || css.filter !== 'none') return false;
              if (p === owner && ['::before', '::after'].some(part =>
                  !['none', 'normal'].includes(getComputedStyle(p, part).content))) return false;
            }
            if (!readable(owner)) return false;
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
                const stack = document.elementsFromPoint(r.left + r.width / 2, r.top + r.height * dy);
                if (stack[0] !== owner) return false;
                // A sibling behind transparent ink is absent from its computed ancestor fills.
                for (const layer of stack) {
                  if (!layer.contains(owner)) return false;
                  if (getComputedStyle(layer).backgroundColor.startsWith('rgb(')) break;
                }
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
