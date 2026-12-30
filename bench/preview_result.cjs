// Run with the same Playwright installation as preview_capture.cjs.
const fs = require('node:fs');
const assert = require('node:assert/strict');
const {chromium} = require(process.env.PW_CORE || 'playwright-core');
const query = fs.readFileSync(__dirname + '/../android/environment/PreviewResult.java', 'utf8').split('"""')[1];
(async () => {
  const browser = await chromium.launch({channel:'chrome', headless:true});
  try {
    const page = await browser.newPage({offline:true, viewport:{width:367,height:657}});
    const base = '<style>body{font:22px system-ui}div{position:relative;height:90px}aside{position:absolute;inset:0;background:white}</style>';
    const value = '<div><output data-vivy-result>藏蓝 🌙 735</output>';
    const cover = '<aside>Other answer</aside>';
    for (const [expected,html] of [
      [null,''], ['藏蓝 🌙 735',value], [false,value+value],
      [false,value+cover], [false,value+cover+'<style>aside{left:32px}</style>'],
      [false,value+cover+'<style>aside{pointer-events:none!important}</style>'],
      ...['output{color:rgba(0,0,0,.95)}','div{background:black;color:white}',
          'body{background:#ccc}output{color:black;background:#fff}']
        .map(css=>['藏蓝 🌙 735',value+'<style>'+css+'</style>']),
      [false,value+cover+'<style>aside{background:black}output{position:relative;z-index:2}</style>'],
      ...['output{background:white;box-shadow:inset 0 0 0 100px black}','output{color:white}', 'div{color:white;background:white}', 'output{color:#eee}',
        'body{background:#222}output{color:#333}', 'output{background:rgba(0,0,0,.9)}',
        'div{overflow:hidden;height:5px}', 'div{opacity:.5}output{opacity:.5}',
        'output{color:rgba(20,30,40,0)}','output{filter:opacity(0)}',
        'output::after{position:absolute;inset:0;content:"Other";background:white}']
        .map(css=>[false,value+'<style>'+css+'</style>'])
    ]) {
      await page.setContent(base + html);
      assert.equal(await page.evaluate(query), expected, html);
      assert.equal(await page.evaluate(()=>document.adoptedStyleSheets.length),0);
    }
    // The reader owns submission. Selection itself must prepare the visible result.
    for (const width of [320,412]) {
      await page.setViewportSize({width,height:700});
      for (const hidden of [true,false]) {
        await page.setContent('<meta name="viewport" content="width=device-width">' +
          '<button>East 17</button><button>West 42</button>' +
          '<output data-vivy-result style="display:' + (hidden?'none':'block') + '"></output>' +
          '<script>for(const b of document.querySelectorAll("button"))' +
          ' b.onclick=()=>document.querySelector("output").textContent=b.textContent;</script>');
        for (const name of ['East 17','West 42','East 17']) {
          await page.getByRole('button',{name}).click();
          assert.equal(await page.evaluate(query),hidden ? false : name);
        }
      }
    }
    console.log('Visible output, overlays, clipping, transparency and stylesheet cleanup passed');
  } finally { await browser.close(); }
})().catch(e=>{ console.error(e); process.exitCode=1; });
