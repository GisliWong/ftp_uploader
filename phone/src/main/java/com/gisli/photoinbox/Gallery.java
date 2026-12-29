package com.gisli.photoinbox;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/** I/O only. The Compose grid and viewer share the EXIF-aware decoder. */
final class Gallery {
    private Gallery() {}

    static PhotoEntry[] scan(Context activity) {
        File directory = new File(activity.getFilesDir(), "photos");
        File[] result = directory.listFiles(f -> {
            String name = f.getName().toLowerCase(Locale.US);
            return !name.startsWith(".") && (name.endsWith(".jpg")
                    || name.endsWith(".jpeg") || name.endsWith(".arw")) && f.isFile();
        });
        ArrayList<PhotoEntry> all = new ArrayList<>();
        if (result != null) for (File f : result) all.add(new PhotoEntry(f));
        AlbumStorage album = AlbumStorage.current(activity);
        if (album != null) album.appendPhotos(all);
        PhotoEntry[] snapshot = all.toArray(new PhotoEntry[0]);
        Arrays.sort(snapshot, Comparator.comparingLong(PhotoEntry::lastModified).reversed()
                .thenComparing(PhotoEntry::getName));
        return snapshot;
    }

    static boolean isRaw(PhotoEntry file) { return file.getName().toLowerCase(Locale.US).endsWith(".arw"); }

    /** Decode at display resolution. ARW is never decompressed as a full sensor image. */
    static Bitmap decode(Context context, PhotoEntry file, int requestedSide) {
        try (ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(file.uri, "r")) {
            if (fd == null) return null;
            ExifInterface exif = null;
            try {
                exif = new ExifInterface(fd.getFileDescriptor());
            } catch (IOException | RuntimeException ignored) {
                // A JPEG without readable EXIF can still be displayed.
            }
            int orientation = exif == null ? 1 : exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
            byte[] rawPreview = null;
            if (isRaw(file)) {
                if (exif == null) return null;
                long[] range = exif.getThumbnailRange();
                if (range == null || range[1] > 4 * 1024 * 1024) return null;
                rawPreview = exif.getThumbnail();
                if (rawPreview == null) return null;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            read(context, file, rawPreview, options);
            int edge = Math.max(options.outWidth, options.outHeight);
            if (options.outWidth <= 0 || options.outHeight <= 0) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (edge / options.inSampleSize > requestedSide * 1.4f) options.inSampleSize *= 2;
            Bitmap bitmap = read(context, file, rawPreview, options);
            if (bitmap == null) return null;
            Matrix matrix = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: matrix.setScale(-1, 1); break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL: matrix.setScale(1, -1); break;
                case ExifInterface.ORIENTATION_ROTATE_90: matrix.setRotate(90); break;
                case ExifInterface.ORIENTATION_ROTATE_180: matrix.setRotate(180); break;
                case ExifInterface.ORIENTATION_ROTATE_270: matrix.setRotate(-90); break;
                case ExifInterface.ORIENTATION_TRANSPOSE:
                    matrix.setRotate(90); matrix.postScale(-1, 1); break;
                case ExifInterface.ORIENTATION_TRANSVERSE:
                    matrix.setRotate(-90); matrix.postScale(-1, 1); break;
                default: return bitmap;
            }
            Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0,
                    bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            if (rotated != bitmap) bitmap.recycle();
            return rotated;
        } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
            return null;
        }
    }

    private static Bitmap read(Context context, PhotoEntry file, byte[] preview,
                               BitmapFactory.Options options) throws IOException {
        if (preview != null) return BitmapFactory.decodeByteArray(preview, 0, preview.length, options);
        try (InputStream stream = context.getContentResolver().openInputStream(file.uri)) {
            if (stream == null) throw new IOException("Photo unavailable");
            return BitmapFactory.decodeStream(stream, null, options);
        }
    }
}
