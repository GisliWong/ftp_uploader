package com.gisli.photoinbox;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.ExifInterface;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** A user-granted document tree. Stage writes under a random name until the original is complete. */
final class AlbumStorage {
    private static final String KEY = "tree";
    private static final int ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private final ContentResolver resolver;
    private final Uri tree, base;

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("album", Context.MODE_PRIVATE);
    }

    static String label(Context context) {
        return prefs(context).getString("label", "应用内相册");
    }

    static void choose(Activity owner, Intent data) throws IOException {
        Uri uri = data == null ? null : data.getData();
        if (uri == null || (data.getFlags() & ACCESS) != ACCESS) throw new IOException();
        ContentResolver resolver = owner.getContentResolver();
        resolver.takePersistableUriPermission(uri, ACCESS);
        String previous = prefs(owner).getString(KEY, null);
        boolean success = false;
        try {
            Uri root = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri));
            String name;
            try (Cursor c = resolver.query(root, new String[]{Document.COLUMN_DISPLAY_NAME,
                    Document.COLUMN_FLAGS}, null, null, null)) {
                if (c == null || !c.moveToFirst() || (c.getInt(1) & Document.FLAG_DIR_SUPPORTS_CREATE) == 0)
                    throw new IOException("Folder not writable");
                name = c.getString(0);
            }
            prefs(owner).edit().putString(KEY,uri.toString()).putString("label",name).apply();
            success = true;
        } finally {
            if (!success && !uri.toString().equals(previous)) revoke(owner,uri.toString());
        }
        if (previous != null && !previous.equals(uri.toString())) revoke(owner,previous);
    }

    private static void revoke(Context context, String previous) {
        try { context.getContentResolver().releasePersistableUriPermission(Uri.parse(previous), ACCESS); }
        catch (RuntimeException ignored) {}
    }

    static void internal(Context context) {
        String previous = prefs(context).getString(KEY,null);
        prefs(context).edit().remove(KEY).remove("label").apply();
        if (previous != null) revoke(context,previous);
    }

    static AlbumStorage current(Context context) {
        String path = prefs(context).getString(KEY,null);
        return path == null ? null : new AlbumStorage(context, Uri.parse(path));
    }

    private AlbumStorage(Context context, Uri uri) {
        resolver = context.getContentResolver();
        tree = uri;
        base = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
    }

    /** Limit browsing to the date directories directly below the selected tree. */
    void appendPhotos(java.util.List<PhotoEntry> items) {
        try (Cursor folders = children(base)) {
            if (folders == null) return;
            while (folders.moveToNext()) {
                String name = folders.getString(1);
                if (name == null || !name.matches("[0-9]{8}") ||
                        !Document.MIME_TYPE_DIR.equals(folders.getString(2))) continue;
                Uri folder = DocumentsContract.buildDocumentUriUsingTree(tree, folders.getString(0));
                if (Thread.currentThread().isInterrupted()) return;
                try (Cursor rows = children(folder)) {
                    if (rows == null) continue;
                    while (rows.moveToNext()) {
                        String file = rows.getString(1);
                        if (file == null || file.startsWith(".") || file.startsWith("pmca-")
                                || !file.matches("(?i).+[.](jpe?g|arw)") || rows.getLong(3) <= 0) continue;
                        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0));
                        items.add(new PhotoEntry(uri, file, rows.getLong(3), rows.getLong(4)));
                    }
                }
            }
        } catch (RuntimeException unavailable) {
            // The original private gallery stays usable with a removed card or revoked grant.
        }
    }

    private Cursor children(Uri parent) {
        Uri list = DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getDocumentId(parent));
        return resolver.query(list,new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED},null,null,null);
    }

    private Uri find(Uri parent, String name) throws IOException {
        Uri list = DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getDocumentId(parent));
        try (Cursor c = resolver.query(list, new String[]{Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c == null) throw new IOException("Folder unavailable");
            while (c.moveToNext()) if (name.equalsIgnoreCase(c.getString(1)))
                return DocumentsContract.buildDocumentUriUsingTree(tree,c.getString(0));
        }
        return null;
    }

    private Uri create(Uri parent,String type,String name) throws IOException {
        Uri uri = DocumentsContract.createDocument(resolver,parent,type,name);
        if (uri == null) throw new IOException("Cannot create document");
        return uri;
    }

    private String shot(File file) {
        try {
            ExifInterface tags = new ExifInterface(file);
            String original = tags.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
            return original == null ? tags.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED) : original;
        } catch (IOException | RuntimeException ignore) { return null; }
    }

    private String displayName(Uri document) throws IOException {
        try (Cursor row = resolver.query(document,new String[]{Document.COLUMN_DISPLAY_NAME},null,null,null)) {
            if (row == null || !row.moveToFirst() || row.isNull(0)) throw new IOException("Missing name");
            return row.getString(0);
        }
    }

    // Look up the same directory as save(), without creating a date folder or a staging file.
    boolean exists(String name, String exif, String alias) throws IOException {
        PhotoNames target = new PhotoNames(name, exif, alias);
        Uri folder = find(base, target.folder);
        return folder != null && find(folder, target.name) != null;
    }

    // Stage first. Never open a previously saved original for writing.
    PhotoNames.Result save(File temp, String name, String alias, PhotoNames.Policy policy, BooleanSupplier active) throws IOException {
        PhotoNames target = new PhotoNames(name, shot(temp), alias);
        Uri folder = find(base,target.folder);
        if (folder == null) folder = create(base,Document.MIME_TYPE_DIR,target.folder);
        if (policy == PhotoNames.Policy.SKIP && find(folder, target.name) != null)
            return PhotoNames.Result.SKIPPED;
        Uri output = create(folder, "application/octet-stream",
                "pmca-" + UUID.randomUUID() + ".part");
        boolean committed = false;
        try {
            try (FileInputStream input = new FileInputStream(temp);
                 OutputStream stream = resolver.openOutputStream(output,"w")) {
                if (stream == null) throw new IOException("Document unavailable");
                byte[] bytes = new byte[131072];
                int n;
                while ((n = input.read(bytes)) != -1) {
                    if (!active.getAsBoolean()) throw new IOException("Stopped");
                    stream.write(bytes,0,n);
                }
            }
            try (Cursor c = resolver.query(output,new String[]{Document.COLUMN_SIZE},null,null,null)) {
                if (c == null || !c.moveToFirst() || c.isNull(0) || c.getLong(0) != temp.length())
                    throw new IOException("Incomplete document");
            }
            if (!active.getAsBoolean()) throw new IOException("Stopped");
            final Uri directory = folder;
            final Uri staged = output;
            PhotoPublisher<Uri> publisher = new PhotoPublisher<Uri>() {
                @Override java.util.Set<String> names() throws IOException {
                    java.util.Set<String> names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                    try (Cursor rows = children(directory)) {
                        if (rows == null) throw new IOException("No directory");
                        while (rows.moveToNext()) if (!rows.isNull(1)) names.add(rows.getString(1));
                    }
                    return names;
                }
                @Override Uri original(String name) throws IOException {
                    Uri doc = find(directory,name);
                    if (doc == null) return null;
                    try (Cursor row = resolver.query(doc, new String[]{Document.COLUMN_MIME_TYPE,
                            Document.COLUMN_FLAGS, Document.COLUMN_DISPLAY_NAME}, null,null,null)) {
                        if (row == null || !row.moveToFirst() || Document.MIME_TYPE_DIR.equals(row.getString(0))
                                || (row.getInt(1) & Document.FLAG_SUPPORTS_RENAME) == 0
                                || !name.equals(row.getString(2))) return null;
                        return doc;
                    }
                }
                @Override Uri rename(Uri doc, String to) throws IOException {
                    if (find(directory,to) != null) throw new java.nio.file.FileAlreadyExistsException(to);
                    Uri next = DocumentsContract.renameDocument(resolver, doc, to);
                    if (next == null) throw new IOException("Cannot rename");
                    return next;
                }
                @Override void verify(Uri doc, String to) throws IOException {
                    if (!to.equals(displayName(doc))) throw new IOException("Provider changed name");
                }
                @Override void remove(Uri doc) throws IOException {
                    if (!DocumentsContract.deleteDocument(resolver, doc)) throw new IOException("Cannot remove");
                }
            };
            PhotoNames.Result result = publisher.publish(staged, target.name, policy, active);
            committed = result != PhotoNames.Result.SKIPPED;
            return result;
        } finally {
            if (!committed) {
                try { DocumentsContract.deleteDocument(resolver,output); }
                catch (IOException | RuntimeException ignored) {}
            }
        }
    }
}
