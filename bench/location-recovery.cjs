// Execute the shipped decision loop with synthetic transport only. No device or coordinates.
const fs = require('node:fs'), assert = require('node:assert/strict');
const read = path => fs.readFileSync('application/' + path, 'utf8');
const worker = JSON.parse(read('worker.json')).map(read).join('\n;\n');
const state = { provider:{model:'fixture',family:'openai'}, config:{}, skills:[],
  fullAccess:true, decisionLimit:12, operations:{'android.run':'Test status only'} };
function run(failure) {
  const calls = [], requests = [];
  let buffer = '';
  function prompt(frame) {
    if (/^[+=]/.test(frame)) {
      buffer += frame.slice(frame.indexOf(':') + 1);
      if (frame[0] === '+') return String(buffer.length);
      frame = buffer; buffer = '';
    }
    const q = JSON.parse(frame);
    let value = true;
    switch (q.op) {
      case 'state': value = state; break;
      case 'info': value = {changes:[], id:1, code:1}; break;
      case 'list': value = []; break;
      case 'progress': break;
      case 'request': requests.push(q); break;
      case 'knowledge': calls.push(q.action); break;
      case 'invoke': calls.push(q.args.operation); break;
      default: throw Error('Unexpected operation: ' + q.op);
    }
    return JSON.stringify({value});
  }
  const receive = new Function('prompt','setTimeout',worker+'\n;return receive;')(prompt,()=>{throw Error('Unexpected timer')});
  receive('start',{steps:0,profile:state.provider,messages:[],requirement:'Plan a short trip. Use my location if available.'});
  const check = (operation,inputs) => receive('decision',{op:'invoke',name:'android.run',args:{operation,inputs}});
  const current='location.current', status='location.status';
  if (failure.inspect) {
    const {inspect,request}=failure;
    check(inspect,{});
    receive('invoke',{status:'permission_required'});
    check(request,{});
    receive('invoke',{status:'declined'});
    check(inspect,{});
    assert.deepEqual(calls,[inspect,request,inspect]);
    receive('invoke',{status:'permission_required'});
    check(request,{});
    assert.deepEqual(calls,[inspect,request,inspect]);
    assert.match(requests.at(-1).observation,/Already attempted/);
    return;
  }
  if (failure.receipts) {
    check('media.receipts',{});
    receive('invoke',{status:'ok',receipts:[]});
    check('media.deliver',{filename:'test.md',content:'sample'});
    receive('invoke',{status:'ok',delivery:{id:'a'.repeat(64),state:'attached'}});
    check('media.receipts',{});
    assert.deepEqual(calls,['media.receipts','media.deliver','media.receipts']);
    return;
  }
  if (failure.permissionState==='first_request') {
    check(current);
    receive('invoke',failure);
    check(current,{requestPermission:true});
    assert.deepEqual(calls,[current,current]);
    receive('invoke',{status:'available',permissionState:'granted',fixAvailable:true});
    check(current,{requestPermission:false});
    assert.deepEqual(calls,[current,current]);
    return;
  }
  if (failure.exports) {
    const name = 'outline.md';
    const create = {name, text:'draft'};
    check('files.list', {});
    receive('invoke',{status:'ok', names:[]});
    check('files.read', {name});
    receive('invoke',{status:'error', reason:'not_found'});
    check('files.create', create);
    receive('invoke',{status:'ok', verified:true});
    check('files.read', {name});
    receive('invoke',{status:'ok', text:'draft'});
    check('files.list', {});
    receive('invoke',{status:'ok', names:[name]});
    check('files.create', create);
    assert.deepEqual(calls,['files.list','files.read','files.create','files.read','files.list']);
    return;
  }
  if (failure.other) {
    for (const version of [0,1,2,0]) {
      check('apps.list',{query:'example.test'});
      receive('invoke',{status:'available',scope:'visible_packages_only',
        apps:version ? [{package:'example.test',versionCode:version}] : []});
    }
    assert.deepEqual(calls,Array(4).fill('apps.list'));
    check('apps.open',{package:'example.test'});
    receive('invoke',{status:'requested'});
    check('apps.open',{package:'example.test'});
    assert.equal(calls.filter(op=>op==='apps.open').length,1);
    assert.match(requests.at(-1).observation,/Already attempted/);
    return;
  }
  if (failure.permissionState==='pending') {
    check(current,{requestPermission:true});
    receive('invoke',failure);
    check(status);
    receive('invoke',{status:'available',permissionState:'granted'});
    check(current,{timeoutMs:15000,requestPermission:true});
    assert.deepEqual(calls,[current,status,current]);
    receive('invoke',{status:'unavailable',permissionState:'granted',reason:'timeout'});
    check(current,{requestPermission:false});
    assert.deepEqual(calls,[current,status,current]);
    return;
  }
  check(current);
  receive('invoke',failure);
  assert.deepEqual(calls,['location.current']);
  assert.equal(requests.length,2);
  assert.match(requests[1].observation, new RegExp(failure.reason));
  assert.doesNotMatch(requests[1].observation,/latitude|longitude/);
  assert.match(requests[1].observation,/continue_without_location/);
  if (failure.permissionState==='granted') {
    // An identical retry in unchanged state never reaches Android.
    check(current,{timeoutMs:15000,requestPermission:false});
    assert.match(requests.at(-1).observation,/Already attempted/);
    check(status);
    receive('invoke',{status:'available',permissionState:'granted'});
    check(current,{requestPermission:true});
    assert.deepEqual(calls,[current,status]);
  } else {
    receive('decision',{op:'knowledge',action:'search',query:'day trip packing checklist'});
    assert.deepEqual(calls,['location.current','search']);
  }
}
run({status:'unavailable',reason:'timeout',permissionState:'granted',next:'continue_without_location'});
run({status:'permission_required',reason:'foreground_location',permissionState:'denied',next:'continue_without_location'});
run({status:'requested',permissionState:'pending',fixAvailable:false,next:'check_permission_status'});
run({status:'permission_required',permissionState:'first_request'});
run({other:true});
run({exports:true});
console.log('Worker: equivalent flags deduplicated, missing permission can prompt, confirmed grant resumes once, unrelated operation keys preserved.');

run({receipts:true});
const guard = new Function('hostOperations',read('intelligence/interruption.js')+'\n;return preventReplay;')([['invoke']]);
const resume = operation => guard({interruption:{completed:[],uncertain:['invoke']}},
  {op:'invoke',name:'android.run',args:{operation}});
resume('media.receipts');
assert.throws(()=>resume('media.deliver'),/earlier attempt/);
console.log('Delivery recheck after write and uncertain interruption, replay refused.');

for(const [inspect,request] of [['health.status','health.steps'],['calendar.status','calendar.draft'],
    ['notifications.status','notifications.request'],['alarm.status','alarm.draft']]){
  run({inspect,request});
  resume(inspect);
  assert.throws(()=>resume(request),/earlier attempt/);
}
resume('bluetooth.status');
assert.throws(()=>resume('unregistered.status'),/earlier attempt/);
console.log('Read-only status after a refusal or interruption, with no repeat effect.');
