// Test-only transport. AVD cannot supply an action other than the one the host just issued.
const serial=process.env.ANDROID_SERIAL||'emulator-5584';
const target={'emulator-5584':'VivyPort64','emulator-5586':'VivyPort16'}[serial];
import {createServer} from 'node:net';
import {createInterface} from 'node:readline';
import {once} from 'node:events';
import {execFileSync} from 'node:child_process';
import {isDeepStrictEqual} from 'node:util';
const adb=(...args)=>execFileSync('adb',['-s',serial,...args],{timeout:15000,encoding:'utf8'});
export async function connect(){
 if(!target||adb('emu','avd','name').split(/\r?\n/)[0]!==target||adb('reverse','--list').includes('tcp:37645'))throw Error('avd');
 const server=createServer();server.listen(0,'127.0.0.1');await once(server,'listening');
 let sock,forward=false;
 function close(){
  sock?.end('end\n');server.close();
  if(forward){forward=false;adb('reverse','--remove','tcp:37645')}
 }
 try{
  adb('reverse','--no-rebind','tcp:37645','tcp:'+server.address().port);forward=true;
  const connected=once(server,'connection',{signal:AbortSignal.timeout(15000)});
  adb('shell','am','start','-S','-n','com.termux.terminal.vivyport/com.termux.terminal.ServerLab','--ez','suite','true');
  [sock]=await connected;sock.setTimeout(75000,()=>sock.destroy());server.close();
  const lines=createInterface({input:sock})[Symbol.asyncIterator]();
  const send=o=>sock.write(JSON.stringify(o)+'\n');
  async function next(){return JSON.parse((await lines.next()).value)}
  return {close,start(prompt,actions,streaming){send({prompt,actions:streaming?[]:actions,streaming})},
   async model(step,generate){
    const frame=await next();
    const outputs=Array.from({length:step-1},(_,i)=>'call_'+(i+1));
    if(frame.step!==step||frame.registered!==true||!Array.isArray(frame.outputs)||
       frame.outputs.length>outputs.length||!isDeepStrictEqual(frame.outputs,outputs.slice(outputs.length-frame.outputs.length))||
       (step>1&&!frame.outputs.length))throw Error('model-frame');
    // Host constructs the model prompt from its trusted local worker. No AVD-supplied
    // strings, environment or untrusted requests are proxied to a provider.
    const action=await generate(frame.outputs);
    if(Buffer.byteLength(JSON.stringify(action))>15000)throw Error('response');
    send({decision:action});
    return action;
   },
   async step(expected){
    const {action}=await next();
    if(!isDeepStrictEqual(expected,action))throw Error('action mismatch');
    return action;
   },receipt(stop,r,observation){
    const receipt={stop,errors:r.errors,checked:r.checks,failed:r.failedChecks,observation:typeof observation==='string'?observation.slice(-12000):''};
    send(receipt);return receipt;
   },async done(count){const result=await next();if(!result.pass||result.calls!==count)throw Error('incomplete');return result}
  }
 }catch(e){close();throw e}
}
