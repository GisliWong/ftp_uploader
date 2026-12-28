package com.gisli.photoinbox;

import android.net.Uri;
import java.io.File;

/** A snapshot with no open descriptor and no copy of the original. */
final class PhotoEntry {
    final Uri uri;
    private final String name;
    private final long size, modified;

    PhotoEntry(File file) {
        this(Uri.fromFile(file), file.getName(), file.length(), file.lastModified());
    }

    PhotoEntry(Uri uri, String name, long size, long modified) {
        this.uri = uri;
        this.name = name;
        this.size = size;
        this.modified = modified;
    }

    String getName() { return name; }
    long length() { return size; }
    long lastModified() { return modified; }

    @Override public boolean equals(Object other) {
        if (!(other instanceof PhotoEntry)) return false;
        PhotoEntry that = (PhotoEntry) other;
        return uri.equals(that.uri) && size == that.size && modified == that.modified && name.equals(that.name);
    }

    @Override public int hashCode() { return uri.hashCode(); }
}
