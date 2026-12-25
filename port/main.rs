// Isolated Android adapter. Fixed Responses fixtures, no network, no model credentials.
use codex_protocol::{dynamic_tools::DynamicToolFunctionSpec,models::ResponseItem};
use codex_tools::*;
use codex_tool_call_id::ToolCallId;
use serde_json::{Value,json};
struct Input;
impl ToolInput for Input {type Call<'a>=&'a ToolPayload;}
struct Upper;
impl ToolExecutor<Input> for Upper {
 fn tool_name(&self)->ToolName{ToolName::plain("upper").with_default_namespace()}
 fn spec(&self)->ToolSpec{
  let spec: DynamicToolFunctionSpec=serde_json::from_value(json!({
    "name":"upper","description":"Uppercase text","inputSchema":{"type":"object","properties":{"text":{"type":"string"}},"required":["text"],"additionalProperties":false}
  })).unwrap();
  ToolSpec::Function(dynamic_tool_to_responses_api_tool(&spec).unwrap())
 }
 fn handle<'a>(&'a self,p:&'a ToolPayload)->ToolExecutorFuture<'a>{
  Box::pin(async move{
   let ToolPayload::Function{arguments}=p else{return Err(FunctionCallError::Blocked("unsupported".into()))};
   let value:Value=serde_json::from_str(arguments).map_err(|_|FunctionCallError::RespondToModel("bad JSON".into()))?;
   let text=value["text"].as_str().filter(|s|s.len()<=128).ok_or_else(||FunctionCallError::RespondToModel("bad input".into()))?;
   Ok(Box::new(JsonToolOutput::new(json!({"answer":text.to_uppercase()}))) as Box<dyn ToolOutput>)
  })
 }
}
fn rss()->String{std::fs::read_to_string("/proc/self/status").unwrap().lines().find(|s|s.starts_with("VmHWM")).unwrap().to_owned()}
fn main(){
 let start=std::time::Instant::now();
 let rt=tokio::runtime::Builder::new_current_thread().build().unwrap();
 let tools:Vec<Box<dyn ToolExecutor<Input>>>=vec![Box::new(Upper)];
 let spec=serde_json::to_value(tools[0].spec()).unwrap();
 assert_eq!(spec["name"],"upper");
 let mut history=vec![];
 for step in 0..2{
  let frame=if step==0{json!({"type":"function_call","name":"upper","call_id":"call_A","arguments":"{\"text\":\"vivy\"}"})}
  else{
   let reply:&Value=history.last().unwrap();
   assert_eq!(reply["type"],"function_call_output");assert_eq!(reply["call_id"],"call_A");
   let answer:Value=serde_json::from_str(reply["output"].as_str().unwrap()).unwrap();
   assert_eq!(answer["answer"],"VIVY");
   json!({"type":"message","role":"assistant","content":[{"type":"output_text","text":answer["answer"]}]})
  };
  let item:ResponseItem=serde_json::from_value(frame.clone()).unwrap();
  history.push(frame);
  match item{
   ResponseItem::FunctionCall{name,namespace,arguments,call_id,..}=>{
    let id=ToolCallId::from(call_id.as_str());
    let name=ToolName::new(namespace,name).with_default_namespace();
    let tool=tools.iter().find(|t|t.tool_name()==name).expect("unknown tool");
    let payload=ToolPayload::Function{arguments};
    let result=rt.block_on(tool.handle(&payload)).unwrap();
    let reply=serde_json::to_value(result.to_response_item(id.as_str(),&payload)).unwrap();
    println!("reply={reply}");history.push(reply);
   }
   ResponseItem::Message{..}=>{assert_eq!(step,1);println!("fixture=ok steps=2 us={} {}",start.elapsed().as_micros(),rss());return}
   _=>panic!("unexpected")
  }
 }
 panic!("no final message")
}
