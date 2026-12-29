package com.gisli.ftpuploader;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import java.io.BufferedInputStream;
import java.io.FileInputStream;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.gisli.ftpuploader.CameraControls.MAX_TILES;

/** Only decode the current page. File selection always refers to the original, including RAW. */
final class PhotoPicker {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CameraScreen screen;
    private volatile int revision;
    private int first = -1, pageSize;

    PhotoPicker(CameraScreen screen) { this.screen = screen; }

    void show(final List<File> files, CameraControls controls) {
        final int index = controls.photo, tiles = controls.tiles;
        File item = files.get(index);
        screen.photoName = item.getParentFile().getName()+"/"+item.getName();
        screen.photoInfo = String.format(Locale.US, "%.1f MB", item.length()/1048576.0);
        final int start = controls.firstPhoto();
        if (start == first && tiles == pageSize) return;
        clear();
        first = start;
        pageSize = tiles;
        final int ticket = revision;
        worker.execute(() -> {
            int visible = Math.min(tiles,files.size()-start);
            for (int i=0; i<visible && ticket==revision; i++) {
                final int slot = (index - start + i) % visible;
                final Bitmap bitmap = decode(files.get(start+slot),tiles == 1 ? 1000 : tiles == 6 ? 320 : 224);
                main.post(() -> {
                    if (ticket != revision) {
                        if (bitmap != null) bitmap.recycle();
                        return;
                    }
                    screen.loaded[slot] = true;
                    screen.images[slot] = bitmap;
                    screen.invalidate();
                });
            }
        });
    }

    void clear() {
        revision++;
        first = -1;
        for (int i=0; i<MAX_TILES; i++) {
            if (screen.images[i] != null) screen.images[i].recycle();
            screen.images[i] = null;
            screen.loaded[i] = false;
        }
    }

    void release() { clear(); worker.shutdownNow(); }

    private Bitmap decode(File file,int limit) {
        try {
            Bitmap image = fromFile(file,limit);
            if (image == null && file.getName().toLowerCase(Locale.US).endsWith(".arw")) {
                String path = file.getAbsolutePath();
                String stem = path.substring(0,path.length()-4);
                for (String extension : new String[]{".JPG", ".jpg", ".JPEG", ".jpeg"}) {
                    File jpg = new File(stem+extension);
                    if (jpg.isFile() && (image = fromFile(jpg,limit)) != null) break;
                }
            }
            return image;
        } catch (OutOfMemoryError unavailable) {
            return limit > 320 ? decode(file,320) : null;
        }
    }

    private Bitmap fromFile(File file,int limit) {
        PreviewReader source = null;
        try {
            source = new PreviewReader(file);
            java.util.HashSet<Long> tried = new java.util.HashSet<Long>();
            for (int pass = 0; pass < 2; pass++) {
                if (pass == 1) source.findExtra();
                int count = source.images.size();
                for (int i=0; i<count; i++) {
                    PreviewReader.Image range = source.images.get(limit > 320 ? count - 1 - i : i);
                    if (!tried.add(range.start)) continue;
                    try {
                        Bitmap b = sampled(source, range, file, limit);
                        if (b != null) return rotate(b, source.orientation);
                    } catch (IOException | RuntimeException unsupported) { /* next preview */ }
                }
            }
        } catch (IOException | RuntimeException unavailable) {
            return null;
        } finally {
            if (source != null) try { source.close(); } catch (IOException ignored) {}
        }
        return null;
    }

    private Bitmap sampled(PreviewReader source, PreviewReader.Image range, File file, int limit) throws IOException {
        byte[] bytes = source.read(range);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        readBitmap(file,range.start,bytes,options);
        int side = Math.max(options.outWidth,options.outHeight);
        if (side < 32 || side > 32768 || options.outWidth <= 0 || options.outHeight <= 0) return null;
        int sample = 1;
        while (side/sample > limit) sample <<= 1;
        options.inSampleSize = sample;
        options.inJustDecodeBounds = false;
        options.inScaled = false;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        return readBitmap(file,range.start,bytes,options);
    }

    private Bitmap readBitmap(File file,long offset,byte[] bytes,BitmapFactory.Options options)
            throws IOException {
        if (bytes != null) return BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
        FileInputStream input = new FileInputStream(file);
        try {
            input.getChannel().position(offset);
            return BitmapFactory.decodeStream(new BufferedInputStream(input,32768),null,options);
        } finally { input.close(); }
    }

    private Bitmap rotate(Bitmap src,int orientation) {
        int degrees = orientation == 6 ? 90 : orientation == 8 ? 270 : orientation == 3 ? 180 : 0;
        if (degrees == 0) return src;
        Matrix matrix = new Matrix();
        matrix.postRotate(degrees);
        Bitmap result = Bitmap.createBitmap(src,0,0,src.getWidth(),src.getHeight(),matrix,true);
        if (result != src) src.recycle();
        return result;
    }
}
