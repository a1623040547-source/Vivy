
// Android owns the workspace. Apply an upstream UpdateFile to a caller-supplied
// snapshot only. Never interpret provider paths as local filesystem paths.
pub fn vivy_update(path: &str, contents: &str, patch: &str) -> Option<String> {
    let args = crate::parse_patch(patch).ok()?;
    let [crate::Hunk::UpdateFile {path: target, move_path: None, chunks}] =
        args.hunks.as_slice() else { return None };
    if args.environment_id.is_some() || target.to_str()? != path {
        return None;
    }
    let mut file = SourceFile::parse(contents);
    let replacements = compute_replacements(&file.line_texts(), path, chunks).ok()?;
    file.apply_replacements(&replacements);
    Some(file.into_contents())
}
