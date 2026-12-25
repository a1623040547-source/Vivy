// Port the order and retention of validated Responses history into a chat API.
// Text always comes from the trusted fixture and local worker. Discard all AVD paths,
// developer messages, machine descriptions and credential headers.
export class History {
 #start;
 #items=new Map();
 constructor(messages){this.#start=structuredClone(messages)}
 commit(n,action,output){
  if(this.#items.has('call_'+n))throw Error('duplicate');
  this.#items.set('call_'+n,[{role:'assistant',content:JSON.stringify(action)},
   {role:'user',content:'Observation: '+JSON.stringify(output)}]);
 }
 project(ids){
  if(ids.length>12||new Set(ids).size!==ids.length)throw Error('replayed');
  return this.#start.concat(ids.flatMap(id=>{
   if(!this.#items.has(id))throw Error('unbound');
   return this.#items.get(id);
  }));
 }
}
