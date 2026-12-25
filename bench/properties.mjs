// Interpret only straight-line integer arithmetic from javap. Never load generated classes.
export function property(code,expected){
 const body=code.split(/static int next\(int\);\s+Code:\s*/)[1]?.split(/\n\s*\n|\n\s*\}/)[0];
 if(!body)return false;
 const input=[-2147483648,-9999,-1,0,1,7,18571,2147483647];
 const lines=body.trim().split('\n');
 if(lines.length>64)return false;
 return input.every(x=>{
  const stack=[];
  for(const [i,row] of lines.entries()){
   const parsed=row.trim().match(/^\d+:\s+(\w+)(?:\s+(-?\d+))?$/);
   if(!parsed)return false;
   const [,op,arg]=parsed;
   if(op==='iload_0')stack.push(x);
   else if(/^iconst_[0-5]$/.test(op))stack.push(Number(op.at(-1)));
   else if(op==='iconst_m1')stack.push(-1);
   else if(['bipush','sipush'].includes(op))stack.push(Number(arg));
   else if(op==='ireturn')return i===lines.length-1&&stack.length===1&&stack[0]===(expected(x)|0);
   else{
    if(stack.length<2)return false;
    const b=stack.pop(),a=stack.pop();
    if(op==='iadd')stack.push((a+b)|0);
    else if(op==='isub')stack.push((a-b)|0);
    else if(op==='imul')stack.push(Math.imul(a,b));
    else return false;
   }
  }
  return false;
 });
}
export function challenge(seed){
 if(!/^[0-9]{1,8}$/.test(seed))throw Error('Seed must be a nonnegative integer under 100000000');
 const x=(Math.imul(Number(seed),1664525)+1013904223)>>>0;
 const scale=2+(x%25),offset=7+((x>>>8)%41),label='Local-'+((x>>>15)%1000);
 const a='android/demo/Counter.java',b='android/demo/Label.java',c='android/demo/Connection.java';
 const patch=(path,find,replace)=>({op:'patch',path,find,replace});
 return {id:'challenge',seed,allowed:[a,b,c],
  prompt:'重构标题来源，将 Label.value 改名为 Label.caption，更新 Connection 调用并显示 '+label+'，保留默认关闭的共享策略。Counter.next 要用一条无分支的整型表达式实现先加 '+offset+' 再乘 '+scale+'，按 Java int 溢出。不得引入依赖或修改配置。请编译验证。',
  // A reference trace is used only to test transport and the grader with no provider.
  replay:[{op:'read',paths:[a,b,c]}, {op:'batch',actions:[patch(a,'x+1','(x+'+offset+')*'+scale),patch(b,'value(){return "Local"','caption(){return "'+label+'"'),patch(c,'Label.value','Label.caption')],checks:[]},{op:'finish',summary:'已编译'}],
  grade:r=>[r.compiled,property(r.bytecode,x=>Math.imul(x+offset,scale)),
   /static java.lang.String title\(\);\s+Code:\s+0: invokestatic[^\n]+Label.caption:/.test(r.bytecode),
   /static java.lang.String caption\(\);\s+Code:\s+0: ldc[^\n]+String (\S+)/.exec(r.bytecode)?.[1]===label,
   /static boolean shareByDefault\(\);\s+Code:\s+0: iconst_0\s+1: ireturn/.test(r.bytecode)]};
}
