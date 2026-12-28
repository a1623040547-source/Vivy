package app.vivy.android

import org.json.JSONObject

/** Only fixed operations. No page bridge, script arguments or persistent DOM handles. */
internal object WebPage {
    val writes=setOf("click","fill","select","press")
    fun script(request:JSONObject):String {
        val args=JSONObject()
        for(k in listOf("action","ref","key","query","offset","dy","value","x","y","stamp"))
            if(request.has(k)) args.put(k,request.optString(k))
        return """
        (function(q){
          const a=q.action, root=document.body;
          if(!root)return {error:'loading'};
          const compact=s=>String(s||'').replace(/\s+/g,' ').trim().slice(0,120);
          const visible=e=>{const b=e.getBoundingClientRect(),s=getComputedStyle(e);
            return b.width>0&&b.height>0&&s.visibility==='visible'&&s.opacity!=='0'&&!e.closest('[hidden],[inert],[aria-hidden=true]')};
          const sensitive=e=>e.matches('input[type]:not([type=text]):not([type=search]):not([type=checkbox]):not([type=radio]):not([type=button]):not([type=submit]),[contenteditable],iframe,canvas,video,object,embed')||
            e.matches('input,textarea,select')&&/pass|secret|token|auth|otp|pin|credit|card|cvc|captcha|验证码|密码|one-time|cc-/i.test([e.type,e.name,e.id,e.autocomplete,e.placeholder,e.getAttribute('aria-label')].join(' '));
          const controls=Array.from(document.querySelectorAll('input,textarea,[contenteditable],iframe,canvas,video,object,embed'));
          const opaque=e=>e.matches('iframe,canvas,video,object,embed');
          const unsafe=controls.some(e=>!opaque(e)&&visible(e)&&sensitive(e));
          const limited=controls.some(e=>opaque(e)&&visible(e));
          if((unsafe||limited)&&['thumb','screenshot'].includes(a))return {error:'manual'};
          if(unsafe&&a==='read')return {error:'manual'};
          const interactive='a[href],button,input:not([type=hidden]),select,textarea,[role=button],[role=link],summary';
          const nodes=Array.from(root.querySelectorAll(interactive+',img,h1,h2,h3,h4,h5,h6,[role],iframe,canvas,[tabindex],[onclick],div,span')).filter(e=>
            !e.matches('div,span')||e.matches('[role],[tabindex],[onclick]')||!e.childElementCount&&e.textContent.trim()&&e.textContent.length<=100&&!e.parentElement?.closest(interactive)).slice(0,3000).filter(visible);
          const name=e=>compact(e.getAttribute('aria-label')||e.labels?.[0]?.innerText||e.alt||e.placeholder||e.innerText||e.title);
          const targetName=e=>{
            const owner=e.closest(interactive);
            if(owner&&name(owner))return name(owner);
            if(name(e))return name(e);
            if(!e.matches('img,[role=img]'))return '';
            const b=e.getBoundingClientRect();
            if(b.width<40||b.height<40)return '';
            for(let p=e.parentElement,i=0;p&&p!==root&&i<5;i++,p=p.parentElement){
              if(p.querySelector('form,button,input,select,textarea,[role=button],a[href]')&&p!==owner)break;
              const lines=(p.innerText||'').split(/\n/).map(compact).filter(Boolean);
              if(lines.length>0&&lines.length<35&&lines[0].length<=80)return lines[0];
            }
            return '';
          };
          const rows=nodes.map((e,i)=>{
            const b=e.getBoundingClientRect(),tag=e.localName,blocked=sensitive(e);
            const role=e.getAttribute('role')||({a:'link',select:'combobox',textarea:'textbox',input:e.type==='text'?'textbox':e.type})[tag]||tag;
            const label=blocked?'[manual]':targetName(e);
            return {ref:'e'+(i+1),role:compact(role),label,disabled:!!e.disabled,checked:e.checked,blocked,
              bounds:[b.left,b.top,b.width,b.height].map(Math.round)};
          });
          const view=[innerWidth,innerHeight,scrollX,scrollY,root.scrollHeight];
          const text=unsafe?'':root.innerText.slice(0,250000);
          const material=JSON.stringify([location.href,view,rows,text,nodes.map(e=>[e.href,e.form?.action,e.formAction,e.form?.method,sensitive(e)?null:e.value])]);
          let h=2166136261;for(let i=0;i<material.length;i++)h=Math.imul(h^material.charCodeAt(i),16777619);
          const stamp=String(h),out={stamp,view,unsafe,limited,ready:document.readyState!=='loading'};
          if(q.stamp&&q.stamp!==stamp)return {error:'stale'};
          const offset=Math.max(0,parseInt(q.offset)||0), needle=(q.query||'').toLowerCase();
          let index=Number((q.ref||'').slice(1))-1, e=nodes[index];
          if(q.ref&&(!e||rows[index].ref!==q.ref))return {error:'stale'};
          if(a==='snapshot'||a==='find'){
            const filtered=rows.filter(r=>!needle||r.label.toLowerCase().includes(needle));
            out.title=unsafe?'':compact(document.title);out.elements=filtered.slice(offset,offset+40);
            if(filtered.length>offset+40)out.next=offset+40;
            if(needle)out.textOffset=text.toLowerCase().indexOf(needle);
          }else if(a==='read'){
            const body=e?e.innerText:text;out.text=body.slice(offset,offset+6000);
            if(body.length>offset+6000)out.next=offset+6000;
          }else if(a==='wait')out.ready=out.ready&&(!needle||text.toLowerCase().includes(needle));
          else if(a==='scroll'){
            const dy=Math.max(-5000,Math.min(5000,Number(q.dy)));
            if(!dy)return {error:'invalid'};(e||window).scrollBy(0,dy);
          }else if(['click','fill','press','select'].includes(a)){
            if(a==='click'&&!q.ref){
              const hit=document.elementFromPoint(Number(q.x)*innerWidth,Number(q.y)*innerHeight);
              e=hit;while(e&&!nodes.includes(e))e=e.parentElement;
            }
            if(!e||e.disabled||e.readOnly)return {error:'not_found'};
            if(sensitive(e)||e.closest('[contenteditable]'))return {error:'manual'};
            if(a==='fill'&&!e.matches('input:not([type]),input[type=text],input[type=search],textarea'))return {error:'manual'};
            if(a==='select'&&!e.matches('select'))return {error:'invalid'};
            if(a==='press'&&!['Enter','Tab','Escape'].includes(q.key))return {error:'invalid'};
            const control=e.closest('a[href],button,input,select,textarea')||e.closest('[role=button],[role=link],[onclick]')||e;
            if(control.disabled||control.getAttribute('aria-disabled')==='true')return {error:'not_found'};
            const form=control.form||control.closest('form');
            const dest=control.href||(control.hasAttribute('formaction')?control.formAction:form?.action);
            if(dest){const u=new URL(dest,location.href);
              const appLink=a==='click'&&control.matches('a[href]')&&/^[a-z][a-z0-9+.\-]+:\/\//i.test(u.href)&&!['http:','javascript:','file:','data:','content:','blob:','about:'].includes(u.protocol);
              if(u.protocol!=='https:'&&!appLink||form&&!control.href&&u.origin!==location.origin)return {error:'manual'}}
            if(a==='click')e.click();
            else if(a==='press'){
              e.focus();const ok=e.dispatchEvent(new KeyboardEvent('keydown',{key:q.key,bubbles:true,cancelable:true}));
              if(ok&&q.key==='Enter'){if(e.matches('button,a'))e.click();else if(e.form)e.form.requestSubmit()}
              if(ok&&q.key==='Tab')nodes.slice(index+1).find(n=>n.tabIndex>=0)?.focus();
              e.dispatchEvent(new KeyboardEvent('keyup',{key:q.key,bubbles:true}));
            }else{
              Object.getOwnPropertyDescriptor(Object.getPrototypeOf(e),'value').set.call(e,q.value);
              if(e.value!==q.value)return {error:'unconfirmed'};
              for(const event of ['input','change'])e.dispatchEvent(new Event(event,{bubbles:true}));
            }
            out.dispatched=true;
          }
          return out;
        })($args)
        """.trimIndent()
    }
}
