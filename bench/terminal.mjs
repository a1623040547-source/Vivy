// Verify message provenance independently of any model or scripted turns.
import {readFileSync} from 'node:fs'
import {randomUUID} from 'node:crypto'
import {strict as assert} from 'node:assert'
import vm from 'node:vm'

const read = path => readFileSync(new URL('../application/'+path,import.meta.url),'utf8')
const modules = JSON.parse(read('worker.json')).map(read).join('\n;\n')
const complete = vm.runInNewContext('(()=>{'+modules+`
  return (state, text, changes) => {
    const events = []
    call = (op, value) => {
      if (op==='info') return {changes}
      events.push({op, value})
    }
    session = {...state, steps:1, files:[], memory:{}, replies:[], history:[], seen:new Set(),
      declined:new Set(), completedTools:new Set(), receipts:[], revision:changes.length}
    answer(text)
    return events
  }
})()`, Object.create(null))

for(let n=0;n<512;n++){
  const text = '⟨'+randomUUID()+'⟩\n'+(n%2 ? ' /build ' : '🪴')
  const state = {
    requirement:randomUUID(), goal:randomUUID(), restored:!!(n&1),
    clarifying:!!(n&2), readOnly:!!(n&4),
    work:{active:!!(n&8),criteria:n&16?[randomUUID()]:[],
          outcome:n&32?{kind:'delivery'}:null},
    hostFailure:n&64?{denied:true}:null,
    verification:n&128?{passed:false,stage:randomUUID()}:null
  }
  const events=complete(state,text,n&256?[randomUUID()]:[])
  assert.equal(events.length,1)
  const [{op,value}]=events
  assert.equal(op,'end')
  assert.equal(value.summary,text)
  assert.equal(value.status,n&128?'Failed':'Completed')
  assert(!value.notice && !value.propose && !value.apply && !value.effect)
}
console.log('512 terminal message combinations passed')

// Distinguish changing a JSON value from accidentally renaming its field.
const transaction = vm.runInNewContext(read('evolution/operations.js')+'\ntransaction')
for (let i=0; i<32; i++) {
  const path = randomUUID()+'.json', field=randomUUID(), value=randomUUID(), next=randomUUID()
  const source = {[path]: JSON.stringify({[field]:value})}
  const execute = work => transaction({source,original:source},()=>true,()=>{},({fs})=>work(fs),{},[])
  assert.throws(()=>execute(fs=>fs.patch(path,field,next)), /remove JSON fields/)
  const edit = execute(fs=>fs.patch(path,value,next))
  assert.deepEqual(JSON.parse(edit.edits[path]),{[field]:next})
  const rename = execute(fs=>{fs.read(path); fs.patch(path,field,next)})
  assert.deepEqual(JSON.parse(rename.edits[path]),{[next]:value})
}
console.log('32 randomized JSON edit checks passed')
