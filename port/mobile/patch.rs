use anyhow::{Result, anyhow, ensure};
use codex_apply_patch::{Hunk, parse_patch, vivy_update};
use serde_json::{Value, json};
use std::{collections::HashSet, path::Path};

fn target(path: &Path, seen: &mut HashSet<String>) -> Result<String> {
    let name = path.to_str().ok_or_else(|| anyhow!("Invalid path"))?;
    ensure!(!path.is_absolute() && !name.split('/').any(|p| matches!(p, "" | "." | "..")), "Use relative project paths");
    ensure!(seen.insert(name.to_owned()), "Repeated path: {name}");
    Ok(name.to_owned())
}

// Pass one resolves paths only. Pass two uses the same patch and only the
// snapshots supplied by the owner. Nothing is committed by this process.
fn prepare(data: Value) -> Result<Value> {
    let args = parse_patch(data["input"].as_str().ok_or_else(|| anyhow!("Missing input"))?)?;
    ensure!(args.environment_id.is_none(), "No external environment");
    let mut seen = HashSet::new();
    let mut ops = Vec::new();
    for hunk in args.hunks {
        match hunk {
            Hunk::AddFile {path, contents} => {
                ops.push(json!({"path":target(&path,&mut seen)?,"add":true,"value":contents}));
            }
            Hunk::DeleteFile {path} => {
                ops.push(json!({"path":target(&path,&mut seen)?,"remove":true}));
            }
            Hunk::UpdateFile {path,move_path,chunks} => {
                let name = target(&path,&mut seen)?;
                let value = if data["files"].is_object() {
                    let old = data["files"][&name].as_str().ok_or_else(|| anyhow!("Missing snapshot: {name}"))?;
                    vivy_update(&name,old,&chunks).ok_or_else(|| anyhow!("Context mismatch: {name}"))?
                } else { String::new() };
                if let Some(dest) = move_path {
                    ops.push(json!({"path":name,"remove":true}));
                    ops.push(json!({"path":target(&dest,&mut seen)?,"add":true,"value":value}));
                } else {
                    ops.push(json!({"path":name,"value":value}));
                }
            }
        }
    }
    ensure!(!ops.is_empty(), "Empty patch");
    Ok(json!({"ops":ops}))
}

pub fn run() -> Result<Value> {
    let mut text = String::new();
    std::io::stdin().read_line(&mut text)?;
    ensure!(text.len() <= 4_000_000, "Split large patch");
    prepare(serde_json::from_str(&text)?)
}
