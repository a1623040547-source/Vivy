// Test-only transport. Only exact public synthetic actions may reach the worker.
import {createServer} from 'node:net';
import {createInterface} from 'node:readline';
import {once} from 'node:events';
import {execFileSync} from 'node:child_process';
import {isDeepStrictEqual} from 'node:util';
const adb=(...args)=>execFileSync('adb',['-s','emulator-5584',...args],{timeout:15000,encoding:'utf8'});
export async function connect(){
 if(adb('emu','avd','name').split(/\r?\n/)[0]!=='VivyPort64'||adb('reverse','--list').includes('tcp:37645'))throw Error('avd');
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
  [sock]=await connected;sock.setTimeout(45000,()=>sock.destroy());server.close();
  const lines=createInterface({input:sock})[Symbol.asyncIterator]();
  const send=o=>sock.write(JSON.stringify(o)+'\n');
  async function next(){return JSON.parse((await lines.next()).value)}
  return {close,start(prompt,actions){send({prompt,actions})},
   async step(expected){
    const {action}=await next();
    if(!isDeepStrictEqual(expected,action))throw Error('action mismatch');
    return action;
   },receipt(stop,r,observation){
    send({stop,errors:r.errors,checked:r.checks,failed:r.failedChecks,observation:typeof observation==='string'?observation.slice(-700):''});
   },async done(count){const result=await next();if(!result.pass||result.calls!==count)throw Error('incomplete');return result}
  }
 }catch(e){close();throw e}
}
