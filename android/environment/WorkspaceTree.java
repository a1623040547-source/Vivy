package app.vivy.android;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.json.JSONException;
import org.json.JSONObject;

/** Immutable workspace records. All SAF I/O runs on the caller's background executor. */
final class WorkspaceTree {
  private static final int MAX_RECORD = 6 * 1024 * 1024;
  private static final int MAX_TOTAL = 8 * MAX_RECORD;
  private static final int MAX_ENTRIES = 4096;
  private static final String PREFIX = "Vivy-Workspace-";
  private static final Pattern MARKER =
      Pattern.compile(PREFIX + "([a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12})");
  private static final Pattern RECORD =
      Pattern.compile("v1-([0-9a-f]{64})-([1-9][0-9]{0,6})-([1-9][0-9]{0,6})-[a-f0-9]{32}[.]vivy");
  private static final String[] COLUMNS = {
    Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE
  };

  final String id, name;
  private final ContentResolver resolver;
  private final Uri root, folder;
  private int skipped;

  private WorkspaceTree(ContentResolver resolver, Entry root, Entry folder) {
    this.resolver = resolver;
    this.root = root.uri;
    this.folder = folder.uri;
    id = folder.name.substring(PREFIX.length());
    name = root.uri.equals(folder.uri) ? "Vivy" : root.name;
  }

  static WorkspaceTree open(Context context, Uri tree, boolean create) throws Exception {
    if (tree == null
        || !"content".equals(tree.getScheme())
        || tree.getAuthority() == null
        || !DocumentsContract.isTreeUri(tree)) throw new IOException("Choose a folder.");
    String document = DocumentsContract.getTreeDocumentId(tree);
    if (!tree.equals(DocumentsContract.buildTreeDocumentUri(tree.getAuthority(), document)))
      throw new IOException("Invalid folder grant.");
    ContentResolver resolver = context.getContentResolver();
    Entry root = info(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, document));
    if (!root.directory) throw new IOException("Choose a folder.");
    Entry folder = locate(resolver, root);
    if (folder == null && create) {
      // A directory name carries the identity in a single provider operation.
      String marker = PREFIX + UUID.randomUUID();
      createChild(resolver, root.uri, Document.MIME_TYPE_DIR, marker);
      folder = locate(resolver, root);
      if (folder == null || !marker.equals(folder.name))
        throw new IOException("Workspace creation is not visible yet.");
    }
    if (folder == null) throw new IOException("This folder has no Vivy workspace.");
    return new WorkspaceTree(resolver, root, folder);
  }

  String location() throws Exception {
    return EnvironmentStore.hash(
        folder.getAuthority() + "\n" + DocumentsContract.getDocumentId(folder));
  }

  private static final class Entry {
    final Uri uri;
    final String name;
    final boolean directory;

    Entry(Uri tree, Cursor c) throws IOException {
      String doc = c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID));
      name = c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME));
      if (doc == null
          || name == null
          || doc.isEmpty()
          || doc.length() > 4096
          || name.length() > 1024) throw new IOException("Invalid document provider response.");
      uri = DocumentsContract.buildDocumentUriUsingTree(tree, doc);
      directory =
          Document.MIME_TYPE_DIR.equals(
              c.getString(c.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)));
    }
  }

  private static void requireListing(Cursor c) throws IOException {
    if (c == null
        || c.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING)
        || c.getExtras().containsKey(DocumentsContract.EXTRA_ERROR))
      throw new IOException("Storage is not ready. Retry after sync.");
  }

  private static Entry info(ContentResolver resolver, Uri uri) throws IOException {
    try (Cursor c = resolver.query(uri, COLUMNS, null, null, null)) {
      requireListing(c);
      if (!c.moveToFirst()) throw new IOException("Document unavailable.");
      Entry entry = new Entry(uri, c);
      if (!uri.equals(entry.uri) || c.moveToNext()) throw new IOException("Ambiguous document.");
      return entry;
    }
  }

  private static List<Entry> children(ContentResolver resolver, Uri dir) throws IOException {
    Uri query =
        DocumentsContract.buildChildDocumentsUriUsingTree(
            dir, DocumentsContract.getDocumentId(dir));
    List<Entry> rows = new ArrayList<>();
    try (Cursor c = resolver.query(query, COLUMNS, null, null, null)) {
      requireListing(c);
      while (c.moveToNext()) {
        if (rows.size() == MAX_ENTRIES) throw new IOException("Too many files in the folder.");
        rows.add(new Entry(dir, c));
      }
    }
    return rows;
  }

  private static Entry locate(ContentResolver resolver, Entry root) throws IOException {
    Entry match = MARKER.matcher(root.name).matches() ? root : null;
    if (root.name.startsWith(PREFIX) && match == null)
      throw new IOException("Damaged workspace folder name.");
    for (Entry child : children(resolver, root.uri)) {
      if (!child.name.startsWith(PREFIX)) continue;
      if (match != null || !child.directory || !MARKER.matcher(child.name).matches())
        throw new IOException("Choose a single Vivy workspace folder.");
      match = child;
    }
    return match;
  }

  private static Uri createChild(ContentResolver resolver, Uri parent, String type, String name)
      throws IOException {
    Uri uri = DocumentsContract.createDocument(resolver, parent, type, name);
    if (uri == null
        || !DocumentsContract.isTreeUri(uri)
        || !parent.getAuthority().equals(uri.getAuthority())
        || !DocumentsContract.getTreeDocumentId(parent)
            .equals(DocumentsContract.getTreeDocumentId(uri)))
      throw new IOException("Unable to create workspace document.");
    Entry entry = info(resolver, uri);
    if (!name.equals(entry.name) || entry.directory != Document.MIME_TYPE_DIR.equals(type))
      throw new IOException("Storage changed the requested filename.");
    return uri;
  }

  private List<Entry> entries() throws IOException {
    Entry current = locate(resolver, info(resolver, root));
    if (current == null || !folder.equals(current.uri) || !(PREFIX + id).equals(current.name))
      throw new IOException("Workspace changed. Reopen the folder.");
    return children(resolver, folder);
  }

  // Anchor to the workspace itself even when the grant points at its parent.
  private Uri routineDirectory(String owner, boolean create) throws Exception {
    if (!owner.equals("root") && !owner.matches("skill/[a-z][a-z0-9_]{0,30}"))
      throw new IllegalArgumentException();
    Uri dir = folder;
    String path = owner.equals("root") ? ".routine" : ".routine/" + owner;
    for (String segment : path.split("/")) {
      Uri found=null;
      for (Entry child : children(resolver,dir)) {
        if (!child.name.equals(segment)) continue;
        if (found!=null || !child.directory) throw new IOException("Ambiguous routine folder");
        found=child.uri;
      }
      if (found==null && create) found=createChild(resolver,dir,Document.MIME_TYPE_DIR,segment);
      if (found==null) return null;
      dir=found;
    }
    return dir;
  }

  private static final Object exportWriter = new Object();

  private Entry child(Uri parent, String name) throws IOException {
    Entry match = null;
    for (Entry e : children(resolver, parent)) {
      if (!name.equalsIgnoreCase(e.name)) continue;
      if (match != null || !name.equals(e.name)) throw new IOException("Ambiguous name");
      match = e;
    }
    return match;
  }

  JSONObject exchange(String project, String action, JSONObject input,
      java.util.function.BooleanSupplier live) throws Exception {
    synchronized (exportWriter) {
      entries();
      String directory = "Files-" + EnvironmentStore.hash(project).substring(0, 24);
      JSONObject result = new JSONObject().put("directory", directory).put("status", "ok");
      boolean create = action.equals("files.create");
      Entry existing = child(folder, directory);
      if (existing != null && !existing.directory) throw new IOException("Expected folder");
      if (!live.getAsBoolean()) throw new SecurityException();
      Uri dir = existing != null ? existing.uri :
          create ? createChild(resolver, folder, Document.MIME_TYPE_DIR, directory) : null;
      if (action.equals("files.list")) {
        List<String> names = new ArrayList<>();
        if (dir != null) for (Entry e : children(resolver, dir))
          if (!e.directory && SharedText.allowed(e.name)) names.add(e.name);
        Collections.sort(names);
        int start = Math.min(input.optInt("offset", 0), names.size());
        int end = Math.min(start + 64, names.size());
        if (end < names.size()) result.put("nextOffset", end);
        return result.put("created", dir != null).put("count", names.size())
            .put("names", new org.json.JSONArray(names.subList(start, end)));
      }
      String name = input.getString("name");
      result.put("name", name);
      Entry file = dir == null ? null : child(dir, name);
      if (!create) {
        if (file == null || file.directory) return result.put("status","error").put("reason","not_found");
        try {
          return result.put("text", boundedText(file.uri, SharedText.LIMIT));
        } catch (JSONException e) {
          return result.put("status","error").put("reason","expected_utf8_up_to_16KiB");
        }
      }
      if (file != null) return result.put("status","error").put("reason","already_exists");
      String body = input.getString("text");
      byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
      String ext = name.substring(name.lastIndexOf('.') + 1);
      String type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
      if (!live.getAsBoolean()) throw new SecurityException();
      Uri stage = createChild(resolver, dir, type == null ? "application/octet-stream" : type,
          "_pending-" + UUID.randomUUID() + "." + ext);
      try {
        try (OutputStream out = resolver.openOutputStream(stage, "w")) {
          if (out == null) throw new IOException("Provider unavailable");
          out.write(bytes);
        }
        if (!body.equals(boundedText(stage, SharedText.LIMIT)) || child(dir, name) != null)
          throw new IOException("Cannot publish");
        if (!live.getAsBoolean()) throw new SecurityException();
        Uri published = DocumentsContract.renameDocument(resolver, stage, name);
        if (published == null) throw new IOException("Rename unavailable");
        stage = null;
        Entry saved = child(dir, name);
        if (saved == null || !published.equals(saved.uri) ||
            !body.equals(boundedText(saved.uri, SharedText.LIMIT))) throw new IOException("Check file");
        return result.put("bytes", bytes.length).put("verified", true);
      } finally {
        if (stage != null) try { DocumentsContract.deleteDocument(resolver, stage); }
        catch (Exception ignored) { /* Only our private staging document. */ }
      }
    }
  }

  private String routineText(Uri uri) throws Exception {
    return boundedText(uri, RoutineFiles.LIMIT);
  }

  private String boundedText(Uri uri, int limit) throws Exception {
    try (InputStream in=resolver.openInputStream(uri)) {
      if (in==null) throw new IOException("Document unavailable");
      ByteArrayOutputStream data=new ByteArrayOutputStream();
      byte[] buf=new byte[4096];
      for (int n; (n=in.read(buf))!=-1;) {
        if (data.size()+n>limit) throw new JSONException("Size");
        data.write(buf,0,n);
      }
      try { return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data.toByteArray())).toString(); }
      catch (java.nio.charset.CharacterCodingException invalid) { throw new JSONException("Expected UTF-8"); }
    }
  }

  RoutineFiles routines(String owner) throws Exception {
    synchronized (routineWriter) {
      Uri dir=routineDirectory(owner,false);
      return routineIndex(owner,dir,true);
    }
  }

  private static final String PRIOR="_previous-";

  // A crash between renames leaves the exact previous name recoverable. Discovery never mutates SAF.
  private RoutineFiles routineIndex(String owner, Uri dir, boolean recover) throws Exception {
    RoutineFiles files=new RoutineFiles(owner,id);
    if (dir==null) return files;
    List<Entry> items=children(resolver,dir);
    Set<String> present=new HashSet<>();
    for (Entry e : items) if (!e.directory) {
      present.add(e.name);
      files.add(e.name,()->routineText(e.uri));
    }
    if (recover) for (Entry e : items) if (!e.directory && e.name.startsWith(PRIOR)) {
      String file=e.name.substring(PRIOR.length());
      if (!present.contains(file)) files.addBackup(file,()->routineText(e.uri));
    }
    return files;
  }

  private Uri rename(Uri doc,String name) throws Exception {
    Uri result=DocumentsContract.renameDocument(resolver,doc,name);
    if (result==null || !name.equals(info(resolver,result).name))
      throw new IOException("Provider did not preserve routine filename");
    return result;
  }

  // Never truncate a visible file. Unsupported renames fail before replacing it.
  private static final Object routineWriter=new Object();
  JSONObject saveRoutine(String owner,JSONObject request,java.util.function.BooleanSupplier live) throws Exception {
    String body=RoutineFiles.candidate(request);
    String name=request.getString("name"), file=name+".json", pin=request.getString("digest");
    synchronized(routineWriter) {
      if (!live.getAsBoolean()) throw new SecurityException();
      routines(owner).expect(name,pin);
      Uri dir=routineDirectory(owner,true);
      for (Entry e : children(resolver,dir)) if (e.name.equals(PRIOR+file)) {
        // Never overwrite a concurrent edit. If both versions survived, keep the prior copy.
        RoutineFiles visible=routineIndex(owner,dir,false);
        if (!live.getAsBoolean()) throw new SecurityException();
        if (!visible.contains(name)) rename(e.uri,file);
        else rename(e.uri,"_saved-"+UUID.randomUUID()+"-"+file);
      }
      String nonce=UUID.randomUUID().toString();
      Uri stage=createChild(resolver,dir,"application/json","_pending-"+nonce+".json");
      Uri backup=null;
      try {
        try (OutputStream out=resolver.openOutputStream(stage,"w")) {
          if (out==null) throw new IOException("Provider unavailable");
          out.write(body.getBytes(StandardCharsets.UTF_8));
        }
        if (!routineText(stage).equals(body)) throw new IOException("Incomplete routine");
        if (!live.getAsBoolean()) throw new SecurityException();
        routines(owner).expect(name,pin);
        if (!pin.equals("new")) {
          for (Entry e : children(resolver,dir)) if (e.name.equals(file)) {
            backup=rename(e.uri,PRIOR+file);
            break;
          }
          if (backup==null) throw new ConcurrentModificationException();
          String prior=routineText(backup);
          RoutineFiles moved=new RoutineFiles(owner,id);
          moved.add(file,()->prior);
          moved.expect(name,pin);
        }
        routineIndex(owner,dir,false).expect(name,"new");
        if (!live.getAsBoolean()) throw new SecurityException();
        Uri visible=rename(stage,file);
        stage=null;
        if (!body.equals(routineText(visible))) throw new IOException("Unconfirmed published routine");
        JSONObject result=routines(owner).inspect(new JSONObject().put("name",name));
        if (backup!=null) DocumentsContract.deleteDocument(resolver,backup);
        return result;
      } finally {
        if (stage!=null) {
          if (backup!=null) rename(backup,file);
          DocumentsContract.deleteDocument(resolver,stage);
        }
      }
    }
  }

  private static byte[] exact(InputStream input, int length) throws IOException {
    if (input == null) throw new IOException("Document unavailable.");
    byte[] data = new byte[length];
    new DataInputStream(input).readFully(data);
    if (input.read() != -1) throw new IOException("Unexpected record length.");
    return data;
  }

  private String read(Uri uri, String digest, int length, int packed) throws Exception {
    byte[] bytes;
    try (InputStream in = resolver.openInputStream(uri)) {
      bytes = exact(in, packed);
    }
    try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
      bytes = exact(in, length);
    }
    String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    if (!digest.equals(EnvironmentStore.hash(text)))
      throw new IOException("Record checksum failed.");
    return text;
  }

  // A provider can hold arbitrary input. Bound nesting and object count before JSONObject recurses.
  private static JSONObject decode(String text) throws Exception {
    try (JsonReader reader = new JsonReader(new StringReader(text))) {
      reader.beginObject();
      int depth = 1, tokens = 0;
      while (depth > 0) {
        if (depth > 64 || ++tokens > 150000) throw new IOException("Record too complex.");
        switch (reader.peek()) {
          case BEGIN_OBJECT:
            reader.beginObject();
            depth++;
            break;
          case BEGIN_ARRAY:
            reader.beginArray();
            depth++;
            break;
          case END_OBJECT:
            reader.endObject();
            depth--;
            break;
          case END_ARRAY:
            reader.endArray();
            depth--;
            break;
          case NAME:
            reader.nextName();
            break;
          default:
            reader.skipValue();
        }
      }
      if (reader.peek() != JsonToken.END_DOCUMENT)
        throw new IOException("Invalid workspace record.");
    }
    return new JSONObject(text);
  }

  synchronized int skipped() {
    return skipped;
  }

  synchronized List<JSONObject> records() throws Exception {
    List<JSONObject> records = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    int remaining = MAX_TOTAL, allowance = MAX_TOTAL + 2 * MAX_RECORD;
    skipped = 0;
    for (Entry e : entries()) {
      Matcher m = RECORD.matcher(e.name);
      if (e.directory || !m.matches()) continue;
      String digest = m.group(1);
      if (seen.contains(digest)) continue;
      int length = Integer.parseInt(m.group(2)), packed = Integer.parseInt(m.group(3));
      if (length > MAX_RECORD || packed > length + 65536) {
        skipped++;
        continue;
      }
      if ((allowance -= length) < 0) throw new IOException("Workspace exceeds the scan limit.");
      try {
        JSONObject record = decode(read(e.uri, digest, length, packed));
        records.add(record);
        seen.add(digest);
      } catch (IOException | JSONException | IllegalStateException invalid) {
        // A writer may still be streaming. The next scan retries this exact document.
        skipped++;
        continue;
      }
      if ((remaining -= length) < 0) throw new IOException("Workspace exceeds the read limit.");
    }
    return records;
  }

  synchronized void append(JSONObject record) throws Exception {
    String text = record.toString();
    if (text == null || text.length() > MAX_RECORD) throw new IOException("Invalid record size.");
    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    if (bytes.length > MAX_RECORD) throw new IOException("Record exceeds 6 MiB.");
    decode(text);
    String digest = EnvironmentStore.hash(text);
    long remaining = MAX_TOTAL;
    int retries = 0;
    Set<String> seen = new HashSet<>();
    List<Entry> rows = entries();
    for (Entry e : rows) {
      Matcher m = RECORD.matcher(e.name);
      if (e.directory || !m.matches()) continue;
      int length = Integer.parseInt(m.group(2)), packed = Integer.parseInt(m.group(3));
      if (length > MAX_RECORD || packed > length + 65536) continue;
      if (digest.equals(m.group(1))) {
        if (++retries > 4) throw new IOException("Too many incomplete copies.");
        try {
          if (text.equals(read(e.uri, digest, length, packed))) return;
        } catch (IOException incomplete) {
          continue;
        }
      }
      if (seen.add(m.group(1))) remaining -= length;
    }
    if (rows.size() >= MAX_ENTRIES || bytes.length > remaining)
      throw new IOException("Workspace is full.");
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    try (GZIPOutputStream out = new GZIPOutputStream(buffer)) {
      out.write(bytes);
    }
    // Distinct names let two installs race without replacing or truncating either writer's data.
    String name =
        "v1-"
            + digest
            + "-"
            + bytes.length
            + "-"
            + buffer.size()
            + "-"
            + UUID.randomUUID().toString().replace("-", "")
            + ".vivy";
    Uri uri = createChild(resolver, folder, "application/octet-stream", name);
    try (OutputStream out = resolver.openOutputStream(uri, "wt")) {
      if (out == null) throw new IOException("Workspace is read-only.");
      buffer.writeTo(out);
    }
    if (!text.equals(read(uri, digest, bytes.length, buffer.size())))
      throw new IOException("Record verification failed.");
  }
}
