"""Loopback Responses adapter for a disposable, single-file, synthetic workspace only."""
from http.server import BaseHTTPRequestHandler
from socketserver import TCPServer as HTTPServer
import json, os, re, runpy, sys, time, uuid
from pathlib import Path
mlx = runpy.run_path(str(Path(__file__).resolve().parents[1]/"local-mlx.py"))
model, tokenizer = mlx["load"](sys.argv[1])
def generate(messages,tools):
    prompt=tokenizer.apply_chat_template(messages,tools=tools or None,tokenize=False,add_generation_prompt=True,enable_thinking=False)
    n=len(tokenizer.encode(prompt))
    if n>12000:raise ValueError("context")
    t=time.monotonic()
    text=mlx["generate"](model,tokenizer,prompt,max_tokens=512,sampler=mlx["make_sampler"](temp=0))
    print(n,len(tokenizer.encode(text)),round(time.monotonic()-t,2),flush=True)
    return mlx["completion"](text)["choices"][0]["message"]
def convert(req):
    tools=[]; raw={}
    for tool in req["tools"]:
        name=tool.get("name")
        if name not in ("apply_patch","shell_command","exec_command","shell"):continue
        if os.getenv("PATCH_ONLY") and name!="apply_patch":continue
        raw[name]=tool
        params=tool.get("parameters",dict(type="object",properties={"input":{"type":"string"}},required=["input"]))
        if name=="apply_patch":
            params["properties"]["input"]["description"]="Raw Codex patch, relative paths only. Syntax: *** Begin Patch\n*** Update File: <path>\n@@\n-<old line>\n+<new line>\n*** End Patch"
        if name!="apply_patch":
            params={**params, "properties":{k:v for k,v in params["properties"].items() if k in ("cmd","command")}}
        tools.append(dict(type="function",function=dict(name=name,description=tool["description"],parameters=params)))
    print("tools",list(raw),flush=True)
    messages=[dict(role="system",content=req.get("instructions") or "")]
    for part in req["input"]:
        typ=part.get("type")
        if typ=="message":
            v=part["content"]
            messages.append(dict(role={"developer":"system"}.get(part["role"],part["role"]),content=v if isinstance(v,str) else '\n'.join(p.get("text","") for p in v)))
        elif typ in ("function_call","custom_tool_call"):
            args=json.loads(part["arguments"]) if typ=="function_call" else {"input":part["input"]}
            messages.append(dict(role="assistant",content="",tool_calls=[dict(type="function",id=part["call_id"],function=dict(name=part["name"],arguments=args))]))
        elif typ.endswith("_call_output"):
            print("fixture receipt",str(part["output"])[:200],flush=True)
            messages.append(dict(role="tool",content=str(part["output"]),tool_call_id=part["call_id"]))
    reply=generate(messages,tools)
    call=reply.get("tool_calls",[None])[0]
    tag=uuid.uuid4().hex
    if not call:
        print("final",repr(reply["content"])[:180],flush=True)
        return dict(type="message",id="msg_"+tag,role="assistant",content=[dict(type="output_text",text=reply["content"])])
    fn=call["function"]; name=fn["name"]; args=json.loads(fn["arguments"])
    print("tool",name,type(args).__name__,flush=True)
    if name not in raw:raise ValueError("unknown")
    if name=="apply_patch":
        patch=args if isinstance(args,str) else args.get("input",args.get("patch",""))
        print("patch",repr(patch)[:200],flush=True)
        if not re.fullmatch(r"\*\*\* Begin Patch\n\*\*\* Update File: note[.]txt\n(?:(?:[-+ ]|@@)[^\n]*\n)+\*\*\* End Patch\n?",patch):raise ValueError("scope")
        if raw[name]["type"]=="custom":
            return dict(type="custom_tool_call",id="ctc_"+tag,call_id=tag,name=name,input=patch)
    else:
        cmd=args.get("cmd",args.get("command"))
        print("fixture command",str(cmd)[:80],flush=True)
        edit=isinstance(cmd,str) and re.fullmatch(r"sed -i 's/[a-zA-Z0-9 ]+/[a-zA-Z0-9 ]+/g?' note[.]txt",cmd)
        if (not edit and cmd not in ("cat note.txt","ls","pwd",["/bin/sh","-c","cat note.txt"],["cat","note.txt"])) or set(args)-{"cmd","command","yield_time_ms","max_output_tokens"}:raise ValueError("scope")
    return dict(type="function_call",id="fc_"+tag,call_id=tag,name=name,arguments=fn["arguments"])
class Endpoint(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.path!="/v1/responses" or self.server.budget<=0:return self.send_error(404)
        self.server.budget-=1
        try:
            size=int(self.headers["Content-Length"])
            if not 0<size<1000000:raise ValueError("length")
            item=convert(json.loads(self.rfile.read(size)))
        except Exception as e:
            print(type(e).__name__,str(e)[:60],flush=True)
            return self.send_error(400)
        rid="resp_"+uuid.uuid4().hex
        events=[dict(type="response.created",response=dict(id=rid)),dict(type="response.output_item.done",output_index=0,item=item),dict(type="response.completed",response=dict(id=rid,status="completed",output=[item]))]
        data="".join("event: "+e["type"]+"\ndata: "+json.dumps(e)+"\n\n" for e in events).encode()
        self.send_response(200);self.send_header("Content-Type","text/event-stream");self.send_header("Content-Length",str(len(data)));self.end_headers();self.wfile.write(data)
HTTPServer.allow_reuse_address=True
server=HTTPServer(("127.0.0.1",38172),Endpoint)
server.budget=18
print("ready",flush=True)
server.serve_forever()
