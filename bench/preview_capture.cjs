// Desktop only. Read trusted, self-contained synthetic fixtures from stdin.
// Mirror the local reader's opaque origin. Never resolve an asset from the network.
const fs = require('node:fs');
const { chromium } = require(process.env.PW_CORE || 'playwright-core');
const config = JSON.parse(fs.readFileSync(0, 'utf8'));
const entry = 'https://preview.invalid/fixture';
const csp = "sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; media-src data:; font-src data:; form-action 'none'; base-uri 'none'";

function inventory({target, original}) {
  const interactive = 'button,input:not([type=hidden]),select,textarea,summary,a[href],area[href],[onclick],[tabindex],[contenteditable=true],[role=button],[role=link],[role=option],[role=tab],[role=checkbox],[role=radio],[role=switch]';
  return [...document.querySelectorAll('*')].filter(n =>
    (n.matches(interactive) || typeof n.onclick==='function' || n.matches(target)) &&
    !original.has(n) &&
    n.getClientRects().length && n.checkVisibility({visibilityProperty:true})
  ).map(n=>n.localName+'#'+n.id);
}

// Read direct handlers through Chrome without replacing the fixture's EventTarget methods.
// Delegated document handlers and canvas subregions still need explicit action fixtures.
function listeners(target) {
  const events = /^(click|dblclick|pointerdown|pointerup|touchstart|touchend|mousedown|mouseup)$/;
  return [...document.querySelectorAll('*')].filter(n =>
    !n.matches(target) && n.getClientRects().length && n.checkVisibility({visibilityProperty:true}) &&
    Object.keys(getEventListeners(n)).some(name => events.test(name))
  ).map(n => n.localName+'#'+n.id);
}

async function inspectActions(page, cdp, args) {
  const omitted = await page.evaluate(inventory, args);
  const {result, exceptionDetails} = await cdp.send('Runtime.evaluate', {
    expression: '('+listeners.toString()+')('+JSON.stringify(args.target)+')',
    includeCommandLineAPI:true, returnByValue:true
  });
  if (exceptionDetails || !Array.isArray(result.value)) throw Error('Listener inventory unavailable');
  return [...new Set([...omitted, ...result.value])];
}

function measure({selectors:{target, subject, occluder}, actions, minTarget}) {
  const items = [...document.querySelectorAll(target)];
  const layers = [subject, occluder].map(s => [...document.querySelectorAll(s)]);
  if (!items.length || layers.some(l => !l.length)) throw Error('Missing target or layer');
  const [a, b] = layers;
  if (a.some(n => b.some(m => n.contains(m) || m.contains(n)))) throw Error('Layers must be independent');
  const scale = visualViewport.scale;
  const controls = items.map(n => {
    const r = n.getBoundingClientRect();
    const points = [[.5,.5], [.18,.5], [.82,.5], [.5,.18], [.5,.82]];
    const hits = points.map(([x,y]) => n.contains(document.elementFromPoint(r.left+x*r.width, r.top+y*r.height)));
    const visible = n.checkVisibility({opacityProperty:true, visibilityProperty:true}) &&
      r.left >= 0 && r.top >= 0 && r.right <= visualViewport.width && r.bottom <= visualViewport.height;
    // Estimate contiguous contact through the centre, in visible screen pixels.
    const spans = [0,1].map(axis => {
      const len = Math.min(axis ? r.height : r.width, axis ? innerHeight : innerWidth);
      const cx = r.left+r.width/2, cy = r.top+r.height/2;
      let span = 0;
      for (const sign of [-1,1]) {
        for (let d=.5; d<len/2; ++d) {
          if (!n.contains(document.elementFromPoint(cx+(axis?0:sign*d),cy+(axis?sign*d:0)))) break;
          span++;
        }
      }
      return span*scale;
    });
    // A clear cross can hide a hole anywhere off axis. Check a circular contact
    // patch to admit round buttons, recording the first miss in viewport CSS pixels.
    const radius = Math.min(minTarget, r.width*scale, r.height*scale)/2;
    let gap = null;
    scan: for (let dy=.5-radius; dy<radius; dy++) {
      for (let dx=.5-radius; dx<radius; dx++) {
        if (dx*dx + dy*dy >= radius*radius) continue;
        const x = r.left+r.width/2+dx/scale, y = r.top+r.height/2+dy/scale;
        if (!n.contains(document.elementFromPoint(x,y))) {
          gap = [x,y];
          break scan;
        }
      }
    }
    const rules = actions.filter(rule => n.matches(rule.target));
    return {spans,gap,expected:rules.length===1 ? rules[0].after : null,size:[r.width*scale,r.height*scale], hits, visible,
      enabled:!n.closest(':disabled,[inert],[aria-disabled=true]')};
  });
  return controls;
}

async function inspect(browser, width, height, index) {
  const context = await browser.newContext({viewport:{width,height}, isMobile:true, hasTouch:true, offline:true});
  try {
    const page = await context.newPage();
    page.setDefaultTimeout(3000);
    let blocked = 0, errors = 0, served = false;
    page.on('pageerror', () => errors++);
    await context.route('**/*', route => {
      const r = route.request();
      if (!served && r.url() === entry && r.isNavigationRequest() && r.frame() === page.mainFrame()) {
        served = true;
        return route.fulfill({body:config.html, contentType:'text/html; charset=utf-8',
          headers:{'Content-Security-Policy':csp, 'Cache-Control':'no-store'}});
      }
      blocked++;
      return route.abort();
    });
    await page.goto(entry);
    await page.evaluate(() => document.fonts.ready);
    const prefix = width+'x'+height+(index ? '-'+index : '');
    const controls = await page.evaluate(measure, {selectors:config.selectors,actions:config.actions,minTarget:config.minTarget});
    const original = await page.evaluateHandle(selector => new WeakSet(document.querySelectorAll(selector)),
                                               config.selectors.target);
    const inventoryArgs = {target:config.selectors.target,original};
    const cdp = await context.newCDPSession(page);
    const omitted = await inspectActions(page,cdp,inventoryArgs);
    const control = controls[index];
    if (!control) throw Error('Control inventory changed');
    const target = page.locator(config.selectors.target).nth(index);
    const active = control.expected && page.locator(control.expected);
    if (active && await active.count()) throw Error('Expected a distinct post-tap selector');
    await page.screenshot({path:prefix+'-start.png'});
    const box = await target.boundingBox();
    const style = await target.evaluate(el => {
      const prior = el.getAttribute('style');
      el.style.setProperty('transition','none','important');
      el.style.setProperty('opacity','0','important');
      return prior;
    });
    await page.screenshot({path:prefix+'-masked.png'});
    await target.evaluate((el, prior) => prior===null ? el.removeAttribute('style') : el.setAttribute('style',prior),style);
    await page.screenshot({path:prefix+'-restored.png'});
    if (box) await page.touchscreen.tap(box.x+box.width/2, box.y+box.height/2);
    if (active) await active.first().waitFor({state:'visible'}).catch(()=>{});
    // Wait for the mobile tap highlight to fade before capturing settled layers.
    await page.waitForTimeout(Math.max(400, config.settle));
    const changed = !!active && await active.first().isVisible();
    const unmapped = await inspectActions(page,cdp,inventoryArgs);
    for (const id of unmapped) if (!omitted.includes(id)) omitted.push(id);
    // Freeze the same live DOM for all four exposures. Opacity preserves layout.
    await page.evaluate(() => document.getAnimations().forEach(a => a.pause()));
    await page.addStyleTag({content:'*,*::before,*::after{transition:none!important;animation-play-state:paused!important}'});
    const {subject, occluder} = config.selectors;
    for (const [suffix, hide] of [['',[]],['-without',[subject]],['-clear',[occluder]],['-neither',[subject,occluder]]]) {
      const mask = hide.length ? await page.addStyleTag({content:hide.join(',')+'{opacity:0!important}'}) : null;
      await page.screenshot({path:prefix+'-tap'+suffix+'.png'});
      if (mask) await mask.evaluate(n => n.remove());
    }
    // JS timers and canvas draws can still invalidate a comparison.
    await page.screenshot({path:prefix+'-tap-restored.png'});
    return {frame:prefix+'-tap.png',index,controls,omitted,box,changed,blocked,errors};
  } finally { await context.close(); }
}

(async () => {
  const browser = await chromium.launch({channel:process.env.PW_CHANNEL || 'chrome',
    args:['--disable-background-networking','--host-resolver-rules=MAP * ~NOTFOUND']});
  try {
    const screens = [];
    for (const [w,h] of config.views) {
      const first = await inspect(browser,w,h,0);
      screens.push(first);
      for (let i=1; i<first.controls.length; i++) {
        const next = await inspect(browser,w,h,i);
        if (next.controls.length!==first.controls.length) throw Error('Control inventory changed');
        screens.push(next);
      }
    }
    console.log(JSON.stringify({browser:browser.version(),screens}));
  } finally { await browser.close(); }
})().catch(() => {console.error('Check local Chrome, fixture, selectors and capture directory.');process.exitCode=2;});
