// Desktop only. Read trusted, self-contained synthetic fixtures from stdin.
// Mirror the local reader's opaque origin. Never resolve an asset from the network.
const fs = require('node:fs');
const { chromium } = require(process.env.PW_CORE || 'playwright-core');
const config = JSON.parse(fs.readFileSync(0, 'utf8'));
const entry = 'https://preview.invalid/fixture';
const csp = "sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; media-src data:; font-src data:; form-action 'none'; base-uri 'none'";

function measure({target, subject, occluder}) {
  const items = [...document.querySelectorAll(target)];
  const layers = [subject, occluder].map(s => [...document.querySelectorAll(s)]);
  if (!items.length || layers.some(l => !l.length)) throw Error('Missing target or layer');
  const [a, b] = layers;
  if (a.some(n => b.some(m => n.contains(m) || m.contains(n)))) throw Error('Layers must be independent');
  const scale = visualViewport.scale;
  return items.map(n => {
    const r = n.getBoundingClientRect();
    const points = [[.5,.5], [.18,.5], [.82,.5], [.5,.18], [.5,.82]];
    const hits = points.map(([x,y]) => n.contains(document.elementFromPoint(r.left+x*r.width, r.top+y*r.height)));
    const visible = n.checkVisibility({opacityProperty:true, visibilityProperty:true}) &&
      r.left >= 0 && r.top >= 0 && r.right <= visualViewport.width && r.bottom <= visualViewport.height;
    return {size:[r.width*scale,r.height*scale], hits, visible,
      enabled:!n.closest(':disabled,[inert],[aria-disabled=true]')};
  });
}

async function inspect(browser, width, height) {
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
    const prefix = width+'x'+height;
    const controls = await page.evaluate(measure, config.selectors);
    const active = page.locator(config.selectors.after);
    if (await active.count()) throw Error('Expected a distinct post-tap selector');
    await page.screenshot({path:prefix+'-start.png'});
    const box = await page.locator(config.selectors.target).first().boundingBox();
    if (box) await page.touchscreen.tap(box.x+box.width/2, box.y+box.height/2);
    const changed = await active.first().waitFor({state:'visible'}).then(()=>true,()=>false);
    // Wait for the mobile tap highlight to fade before capturing settled layers.
    await page.waitForTimeout(Math.max(400, config.settle));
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
    return {frame:prefix+'-tap.png', controls, changed, blocked, errors};
  } finally { await context.close(); }
}

(async () => {
  const browser = await chromium.launch({channel:process.env.PW_CHANNEL || 'chrome',
    args:['--disable-background-networking','--host-resolver-rules=MAP * ~NOTFOUND']});
  try {
    const screens = [];
    for (const [w,h] of config.views) screens.push(await inspect(browser,w,h));
    console.log(JSON.stringify({browser:browser.version(),screens}));
  } finally { await browser.close(); }
})().catch(() => {console.error('Check local Chrome, fixture, selectors and capture directory.');process.exitCode=2;});
