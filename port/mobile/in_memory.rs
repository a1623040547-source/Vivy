
// Apply already parsed chunks without granting filesystem access to the app UID.
pub fn vivy_update(path: &str, contents: &str, chunks: &[crate::UpdateFileChunk]) -> Option<String> {
    let mut file = SourceFile::parse(contents);
    let replacements = compute_replacements(&file.line_texts(), path, chunks).ok()?;
    file.apply_replacements(&replacements);
    Some(file.into_contents())
}
