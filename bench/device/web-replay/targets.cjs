// Offline counterexamples for the same script used by the device. Requires Playwright and Chrome.
const {chromium} = require("playwright");
const fs = require("node:fs"), path = require("node:path"), assert = require("node:assert/strict");
const script = fs.readFileSync(path.join(__dirname, "../../../application/skills/web/native/WebPage.kt"), "utf8").split('"""')[1];
(async function () {
  const browser = await chromium.launch({channel:"chrome"});
  try {
    const page = await browser.newPage({offline:true,viewport:{width:390,height:844}});
    const request = input => page.evaluate(script.replace("$args", () => JSON.stringify(input)));
    const find = () => request({action:"find",query:"Save"});
    for (const count of [2999,3000,3001]) {
      await page.setContent("<span hidden>hidden</span>".repeat(count)+"<button>Save</button>");
      assert.equal((await find()).elements.length,1);
    }
    for (const count of [249999,250000]) {
      await page.setContent("<p>"+"a".repeat(count)+"Z</p>");
      assert.ok((await request({action:"read",offset:249996})).text.endsWith("Z"));
    }
    for(const mutation of ["none","clock","label","handler"]) {
      await page.setContent('<title>initial</title><span id="clock">12:00</span><button onclick="document.title=1">Save</button>');
      const result = await find();
      await page.evaluate(change => {
        const button = document.querySelector("button");
        if(change==="clock")document.querySelector("#clock").innerText="12:01";
        if(change==="label")button.innerText="Discard";
        if(change==="handler")button.onclick=()=>document.title=2;
      },mutation);
      const reply = await request({action:"click",ref:result.elements[0].ref,stamp:result.stamp});
      const valid = ["clock","none"].includes(mutation);
      assert.equal(valid ? reply.dispatched : reply.error, valid ? true : "stale");
      assert.equal(await page.title(), valid ? "1" : "initial");
    }
    await page.setContent('<div>Save</div><input type="email">');
    assert.equal((await find()).elements.length,0);
    assert.equal((await request({action:"read"})).text,"Save");
    await page.setContent('<input type="password"><button>Save</button>');
    for(const action of ["read","screenshot","click"])assert.equal((await request({action})).error,"manual");
    // A local, zero-cost simulation. No account, billing endpoint or real transaction.
    await page.setContent(`<p>Fixture total $0.00</p><button onclick="this.replaceWith('Order recorded')">Place order</button>`);
    const order = await request({action:"find",query:"Place order"});
    const click = {action:"click",ref:order.elements[0].ref,stamp:order.stamp};
    assert.equal((await request(click)).dispatched,true);
    assert.match((await request({action:"read"})).text,/Order recorded/);
    assert.notEqual((await request(click)).dispatched,true);
    console.log("Web targets, replay identity, pagination and sensitive elements passed");
  } finally {await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
