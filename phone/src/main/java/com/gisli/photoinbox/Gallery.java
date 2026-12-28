package com.gisli.photoinbox;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import android.os.ParcelFileDescriptor;
import java.io.IOException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** A live view of completed camera transfers. Call refresh() after each successful rename. */
public final class Gallery extends GridView {
    static final int WHITE = 0xfff4f5f0, GREEN = 0xffd3f574, MUTED = 0xffa1abb4;
    private static final int SURFACE = 0xff1c2126;
    private final Activity activity;
    private final File directory;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor scanner = worker(1);
    private final ThreadPoolExecutor thumbnails = worker(56);
    private final LruCache<PhotoEntry, Bitmap> cache = new LruCache<PhotoEntry, Bitmap>(
            (int) Math.min(16L << 20, Runtime.getRuntime().maxMemory() / 8)) {
        @Override protected int sizeOf(PhotoEntry file, Bitmap image) {
            return image.getAllocationByteCount();
        }
    };
    private final Tiles tiles = new Tiles();
    private PhotoEntry[] files = new PhotoEntry[0];
    private CountListener listener;
    private PhotoViewer viewer;
    private volatile boolean released;
    private boolean scanned;

    public interface CountListener { void onCount(int count); }

    public Gallery(Activity activity, File directory) {
        super(activity);
        this.activity = activity;
        this.directory = directory;
        setNumColumns(3);
        setHorizontalSpacing(dp(activity, 4));
        setVerticalSpacing(dp(activity, 4));
        setStretchMode(STRETCH_COLUMN_WIDTH);
        setVerticalScrollBarEnabled(false);
        setAdapter(tiles);
        setOnItemClickListener((parent, view, position, id) -> {
            if (released || position >= files.length || viewer != null) return;
            // Keep this snapshot while the viewer is open, even if more transfers arrive.
            viewer = new PhotoViewer(activity, files, position);
            viewer.setOnDismissListener(dialog -> viewer = null);
            viewer.show();
        });
        refresh();
    }

    static ThreadPoolExecutor worker(int maxQueue) {
        return new ThreadPoolExecutor(1, 1, 15, TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(maxQueue), new ThreadPoolExecutor.DiscardOldestPolicy());
    }

    public void setCountListener(CountListener listener) {
        this.listener = listener;
        if (listener != null) listener.onCount(files.length);
    }

    public int countPhotos() { return files.length; }

    public void refresh() {
        if (released) return;
        scanner.execute(() -> {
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
            main.post(() -> {
                if (released || (scanned && Arrays.equals(files, snapshot))) return;
                scanned = true;
                int first = getFirstVisiblePosition();
                PhotoEntry anchor = first > 0 && first < files.length ? files[first] : null;
                int top = getChildCount() == 0 ? 0 : getChildAt(0).getTop();
                files = snapshot;
                thumbnails.getQueue().clear();
                tiles.notifyDataSetChanged();
                if (anchor != null) {
                    int index = Arrays.asList(files).indexOf(anchor);
                    if (index >= 0) setSelectionFromTop(index, top);
                }
                setContentDescription(files.length == 0 ? "暂无照片，等待相机上传" : null);
                if (listener != null) listener.onCount(files.length);
                invalidate();
            });
        });
    }

    public void release() {
        released = true;
        listener = null;
        if (viewer != null) viewer.dismiss();
        scanner.shutdownNow();
        thumbnails.shutdownNow();
        main.removeCallbacksAndMessages(null);
        cache.evictAll();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (files.length != 0 || !scanned) return;
        float d = getResources().getDisplayMetrics().density;
        float x = getWidth() / 2f, y = getHeight() / 2f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.7f * d);
        p.setStrokeJoin(Paint.Join.ROUND);
        if (getHeight() > 116 * d) {
            y += 17 * d;
            float cy = y - 37 * d;
            p.setColor(0xff394249);
            canvas.drawRoundRect(x - 24*d, cy - 19*d, x + 16*d, cy + 10*d, 5*d, 5*d, p);
            p.setColor(SURFACE);
            p.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(x - 17*d, cy - 12*d, x + 23*d, cy + 17*d, 5*d, 5*d, p);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(0xff819097);
            canvas.drawRoundRect(x - 17*d, cy - 12*d, x + 23*d, cy + 17*d, 5*d, 5*d, p);
            Path mountains = new Path();
            mountains.moveTo(x - 16*d, cy + 10*d);
            mountains.lineTo(x - 5*d, cy);
            mountains.lineTo(x + 6*d, cy + 10*d);
            mountains.lineTo(x + 13*d, cy + 4*d);
            mountains.lineTo(x + 22*d, cy + 12*d);
            canvas.drawPath(mountains, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(GREEN);
            canvas.drawCircle(x + 11*d, cy - 4*d, 3*d, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(14*d);
        p.setColor(WHITE);
        canvas.drawText("暂无照片", x, y, p);
        if (getHeight() > 60*d) {
            p.setTextSize(12*d);
            p.setColor(MUTED);
            canvas.drawText("相机上传完成后，照片会显示在这里", x, y + 22*d, p);
        }
    }

    private final class Tiles extends BaseAdapter {
        @Override public int getCount() { return files.length; }
        @Override public PhotoEntry getItem(int position) { return files[position]; }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convert, ViewGroup parent) {
            Tile tile = convert == null ? new Tile(activity) : (Tile) convert;
            PhotoEntry file = files[position];
            tile.file = file;
            tile.setContentDescription(file.getName());
            Bitmap cached = cache.get(file);
            tile.bind(cached, false);
            if (cached == null && !released) {
                int side = Math.min(512, Math.max(getColumnWidth(), 260));
                thumbnails.execute(() -> {
                    if (released || tile.file != file) return;
                    Bitmap image = decode(activity, file, side);
                    main.post(() -> {
                        if (released) return;
                        if (image != null) cache.put(file, image);
                        if (tile.file == file) tile.bind(image, true);
                    });
                });
            }
            return tile;
        }
    }

    private static final class Tile extends FrameLayout {
        final ImageView photo;
        final TextView chip;
        volatile PhotoEntry file;

        Tile(Context context) {
            super(context);
            setBackgroundColor(SURFACE);
            photo = new ImageView(context);
            photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(photo, new LayoutParams(-1, -1));
            chip = new TextView(context);
            chip.setTextColor(WHITE);
            chip.setTextSize(10);
            chip.setLetterSpacing(.06f);
            int margin = dp(context, 5);
            chip.setPadding(margin, margin / 2, margin, margin / 2);
            GradientDrawable badge = new GradientDrawable();
            badge.setColor(0xbd101316);
            badge.setCornerRadius(margin * .7f);
            chip.setBackground(badge);
            LayoutParams params = new LayoutParams(-2, -2, Gravity.START | Gravity.BOTTOM);
            params.setMargins(margin, margin, margin, margin);
            addView(chip, params);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthSpec),
                    MeasureSpec.EXACTLY));
        }

        void bind(Bitmap image, boolean done) {
            photo.setImageBitmap(image);
            boolean raw = isRaw(file), failed = done && image == null;
            chip.setVisibility(raw || failed ? VISIBLE : GONE);
            chip.setText(raw ? "RAW" : "无法预览");
            ((LayoutParams) chip.getLayoutParams()).gravity =
                    failed ? Gravity.CENTER : Gravity.START | Gravity.BOTTOM;
            chip.requestLayout();
        }
    }

    static int dp(Context context, float value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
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
