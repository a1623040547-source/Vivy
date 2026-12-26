// Deliberately tiny protocol subset for the Android bridge. No shell, accounts or arbitrary RPC.
use anyhow::{Result, ensure};
use codex_core::{
    CompositePluginProvider, StartThreadOptions, ThreadManager, ThreadStoreBuilder,
    TurnInputRequest, config::ConfigBuilder,
};
use codex_protocol::{
    dynamic_tools::{DynamicToolResponse, DynamicToolSpec},
    items::{AgentMessageContent, TurnItem},
    models::MessagePhase,
    protocol::{EventMsg, Op, SessionSource},
    user_input::UserInput,
};
use serde_json::{Value, json};
use std::{path::PathBuf, sync::Arc};
use tokio::io::{AsyncBufReadExt, BufReader, Lines, Stdin};
async fn read(input: &mut Lines<BufReader<Stdin>>, method: &str) -> Result<Value> {
    let line = input
        .next_line()
        .await?
        .ok_or_else(|| anyhow::anyhow!("closed"))?;
    ensure!(line.len() <= 65536);
    let m: Value = serde_json::from_str(&line)?;
    ensure!(m["method"].as_str().unwrap_or("") == method);
    Ok(m)
}
#[tokio::main(worker_threads = 2)]
async fn main() {
    if std::env::args().nth(1).as_deref() == Some("--workspace-patch") {
        let result = (|| -> Option<String> {
            let mut text = String::new();
            std::io::stdin().read_line(&mut text).ok()?;
            if text.len() > 900_000 {return None;}
            let data: Value = serde_json::from_str(&text).ok()?;
            codex_apply_patch::vivy_update(
                data["path"].as_str()?, data["source"].as_str()?, data["input"].as_str()?)
        })();
        println!("{}", json!({"source":result}));
        return;
    }
    if let Err(e) = session().await {
        println!(
            "{}",
            json!({"error":{"message":e.to_string().chars().take(240).collect::<String>()}})
        );
    }
}
async fn session() -> Result<()> {
    let mut input = BufReader::new(tokio::io::stdin()).lines();
    let init = read(&mut input, "initialize").await?;
    let home = PathBuf::from(std::env::var("CODEX_HOME")?);
    // Android may expose the same app directory under two bind-mounted paths.
    use std::os::unix::fs::MetadataExt;
    let cwd = std::env::current_dir()?;
    let a = std::fs::symlink_metadata(&home)?;
    let b = std::fs::symlink_metadata(&cwd)?;
    ensure!(a.is_dir() && b.is_dir() && (a.dev(), a.ino()) == (b.dev(), b.ino()));
    let home = cwd;
    let mut config = ConfigBuilder::default()
        .codex_home(home.clone())
        .without_project_context()
        .build()
        .await?;
    config.ephemeral = true;
    ensure!(
        config
            .model_provider
            .base_url
            .as_deref()
            .is_some_and(|s| s.starts_with("http://127.0.0.1:"))
    );
    let auth =
        codex_login::AuthManager::shared_from_auth_config(config.auth_config(), false).await?;
    let startup = codex_core::build_startup_models(
        &config,
        auth,
        "android-lab".into(),
        Arc::new(codex_models_manager::manager::ModelCatalogSettings::disk(
            home,
        )),
    );
    let manager = ThreadManager::new(
        &config,
        startup,
        Default::default(),
        Arc::new(CompositePluginProvider::local_and_remote()),
        SessionSource::Exec,
        Arc::new(codex_exec_server::EnvironmentManager::without_environments(
            config.http_client_factory(),
        )),
        codex_extension_api::empty_extension_registry(),
        Arc::new(codex_home::CodexHomeUserInstructionsProvider::new(
            config.codex_home.clone(),
        )),
        None,
        codex_core::passthrough_image_store(),
        ThreadStoreBuilder::from_config(&config, None).build(),
        None,
        None,
        None,
    );
    println!("{}", json!({"id":init["id"],"result":{}}));
    read(&mut input, "initialized").await?;
    let start = read(&mut input, "thread/start").await?;
    ensure!(start["params"]["environments"] == json!([]));
    let specs: Vec<DynamicToolSpec> =
        serde_json::from_value(start["params"]["dynamicTools"].clone())?;
    // Only the Android host registers tools, before model input. Reject duplicate
    // or non-function registrations and dispatch only names in this thread.
    ensure!(!specs.is_empty() && specs.len() <= 64);
    let mut allowed = std::collections::HashSet::new();
    for spec in &specs {
        let DynamicToolSpec::Function(f) = spec else {
            anyhow::bail!("function tools required");
        };
        ensure!(!f.name.is_empty() && allowed.insert(f.name.to_string()));
    }
    let mut opts = StartThreadOptions::new(config);
    opts.environments = Some(vec![]);
    opts.dynamic_tools = specs;
    let created = Box::pin(manager.start_thread(opts)).await?;
    let thread = created.thread;
    println!(
        "{}",
        json!({"id":start["id"],"result":{"thread":{"id":created.thread_id}}})
    );
    let turn = read(&mut input, "turn/start").await?;
    ensure!(turn["params"]["threadId"] == json!(created.thread_id));
    let text = turn["params"]["input"][0]["text"]
        .as_str()
        .ok_or_else(|| anyhow::anyhow!("text required"))?
        .to_owned();
    thread
        .start_or_steer_turn(TurnInputRequest::user_input(vec![UserInput::Text {
            text,
            text_elements: vec![],
        }]))
        .await?;
    println!("{}", json!({"id":turn["id"],"result":{}}));
    let mut n = 0;
    loop {
        match thread.next_event().await?.msg {
            EventMsg::ItemCompleted(event) => {
                // Never serialize the item itself: reasoning can include raw content.
                let text = match event.item {
                    TurnItem::AgentMessage(m) if m.phase == Some(MessagePhase::Commentary) =>
                        m.content.into_iter().map(|AgentMessageContent::Text { text }| text).collect::<String>(),
                    TurnItem::Reasoning(r) => r.summary_text.join(" "),
                    _ => continue,
                };
                if !text.trim().is_empty() {
                    println!("{}", json!({"method":"item/completed","params":{"summary":text.chars().take(240).collect::<String>()}}));
                }
            }
            EventMsg::DynamicToolCallRequest(call) => {
                n += 1;
                ensure!(n <= 96 && allowed.contains(call.tool.as_str()));
                println!(
                    "{}",
                    json!({"method":"item/tool/call","id":n+10,"params":{"tool":call.tool,"callId":call.call_id,"arguments":call.arguments}})
                );
                let reply = read(&mut input, "").await?;
                ensure!(reply["id"] == n + 10);
                let response: DynamicToolResponse =
                    serde_json::from_value(reply["result"].clone())?;
                thread
                    .submit(Op::DynamicToolResponse {
                        id: call.call_id,
                        response,
                    })
                    .await?;
            }
            EventMsg::TurnComplete(_) => {
                println!(
                    "{}",
                    json!({"method":"turn/completed","params":{"turn":{"status":"completed"}}})
                );
                break;
            }
            EventMsg::Error(e) => anyhow::bail!("{}", e.message),
            EventMsg::TurnAborted(_) => anyhow::bail!("aborted"),
            _ => {}
        }
    }
    Ok(())
}
