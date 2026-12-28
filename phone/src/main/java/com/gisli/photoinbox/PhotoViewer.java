package com.gisli.photoinbox;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;


import java.util.concurrent.ThreadPoolExecutor;

import static com.gisli.photoinbox.Gallery.*;

/** The dialog owns a single decoded preview, independent of the thumbnail cache. */
final class PhotoViewer extends Dialog {
    private final Activity activity;
    private final PhotoEntry[] files;
    private final ThreadPoolExecutor decoder = worker(1);
    private int position;
    private int generation;
    private Preview image;
    private TextView message, counter, name, details, left, right;
    private LinearLayout header, footer;

    PhotoViewer(Activity activity, PhotoEntry[] files, int position) {
        super(activity, android.R.style.Theme_Material_NoActionBar);
        this.activity = activity;
        this.files = files;
        this.position = position;
        setOwnerActivity(activity);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        window.setStatusBarColor(Color.BLACK);
        window.setNavigationBarColor(Color.BLACK);
        FrameLayout stage = new FrameLayout(activity);
        stage.setBackgroundColor(Color.BLACK);
        MainActivity.protectEdges(window, stage);
        setContentView(stage);
        window.setLayout(-1, -1);
        image = new Preview();
        stage.addView(image, new FrameLayout.LayoutParams(-1, -1));
        message = label("", 15, MUTED);
        stage.addView(message, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        header = bar(true);
        TextView close = action("关闭", view -> dismiss());
        counter = label("", 14, WHITE);
        TextView save = action("导出原图", view -> PhotoExport.save(activity, files[position]));
        save.setTextColor(GREEN);
        header.addView(close, new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(counter, new LinearLayout.LayoutParams(0, -2, 1.3f));
        header.addView(save, new LinearLayout.LayoutParams(0, -2, 1.5f));
        stage.addView(header, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        footer = bar(false);
        left = action("‹", view -> navigate(-1));
        left.setTextSize(32);
        left.setContentDescription("上一张");
        right = action("›", view -> navigate(1));
        right.setTextSize(32);
        right.setContentDescription("下一张");
        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER);
        name = label("", 14, WHITE);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        details = label("", 12, MUTED);
        details.setPadding(0, dp(activity, 4), 0, 0);
        info.addView(name, -1, -2);
        info.addView(details, -1, -2);
        footer.setMinimumHeight(dp(activity, 76));
        footer.addView(left, dp(activity, 52), -2);
        footer.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        footer.addView(right, dp(activity, 52), -2);
        stage.addView(footer, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        navigate(0);
    }

    private TextView label(String value, int textSize, int color) {
        TextView text = new TextView(activity);
        text.setGravity(Gravity.CENTER);
        text.setTextColor(color);
        text.setTextSize(textSize);
        text.setText(value);
        return text;
    }

    private TextView action(String value, View.OnClickListener click) {
        TextView text = label(value, 15, WHITE);
        text.setMinHeight(dp(activity, 52));
        text.setPadding(0, dp(activity, 5), 0, dp(activity, 5));
        text.setOnClickListener(click);
        text.setFocusable(true);
        return text;
    }

    private LinearLayout bar(boolean top) {
        LinearLayout bar = new LinearLayout(activity);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBaselineAligned(false);
        bar.setBackground(new GradientDrawable(top ? GradientDrawable.Orientation.TOP_BOTTOM
                : GradientDrawable.Orientation.BOTTOM_TOP, new int[] {0xcf000000, 0x41000000}));
        return bar;
    }

    private void navigate(int delta) {
        if (position + delta < 0 || position + delta >= files.length || decoder.isShutdown()) return;
        position += delta;
        int ticket = ++generation;
        PhotoEntry file = files[position];
        image.reset(null);
        image.setContentDescription(file.getName());
        message.setText("正在载入…");
        message.setVisibility(View.VISIBLE);
        counter.setText((position + 1) + "  /  " + files.length);
        name.setText(file.getName());
        details.setText((isRaw(file) ? "RAW · 内嵌预览" : "JPEG")
                + "    ·    " + Formatter.formatFileSize(activity, file.length()));
        left.setVisibility(position == 0 ? View.INVISIBLE : View.VISIBLE);
        right.setVisibility(position == files.length - 1 ? View.INVISIBLE : View.VISIBLE);
        // The largest decoded buffer and its rotated copy should fit even on low-memory devices.
        int budget = (int) Math.sqrt(Runtime.getRuntime().maxMemory() / 64.0);
        int edge = Math.min(2048, budget);
        decoder.execute(() -> {
            Bitmap bitmap = decode(activity, file, edge);
            activity.runOnUiThread(() -> {
                if (ticket != generation || !isShowing()) return;
                if (bitmap == null) {
                    message.setText(isRaw(file) ? "RAW 原片暂无可用预览\n可导出原图查看" : "无法预览此照片");
                    details.setText(Formatter.formatFileSize(activity, file.length()));
                } else {
                    message.setVisibility(View.GONE);
                    image.reset(bitmap);
                }
            });
        });
    }

    @Override protected void onStop() {
        generation++;
        decoder.shutdownNow();
        if (image != null) image.reset(null);
        super.onStop();
    }

    private final class Preview extends ImageView {
        private final Matrix matrix = new Matrix();
        private final GestureDetector tap;
        private final ScaleGestureDetector pinch;
        private float zoom = 1, offsetX, offsetY, downX, downY;
        private boolean multiple;
        private Bitmap bitmap;

        Preview() {
            super(PhotoViewer.this.activity);
            setScaleType(ScaleType.MATRIX);
            setOnClickListener(v -> {
                int visibility = header.getVisibility() == VISIBLE ? INVISIBLE : VISIBLE;
                header.setVisibility(visibility);
                footer.setVisibility(visibility);
            });
            tap = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent event) { return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent event) { return performClick(); }
                @Override public boolean onDoubleTap(MotionEvent event) {
                    magnify(zoom > 1 ? 1 : 2.5f, event.getX(), event.getY());
                    return true;
                }
                @Override public boolean onScroll(MotionEvent first, MotionEvent last,
                                                  float dx, float dy) {
                    if (zoom > 1 && last.getPointerCount() == 1) {
                        offsetX -= dx;
                        offsetY -= dy;
                        fit();
                    }
                    return true;
                }
            });
            pinch = new ScaleGestureDetector(activity, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector detector) {
                    magnify(zoom * detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                    return true;
                }
            });
            pinch.setQuickScaleEnabled(false);
        }

        void reset(Bitmap bitmap) {
            this.bitmap = bitmap;
            setImageBitmap(bitmap);
            zoom = 1;
            offsetX = offsetY = 0;
            fit();
        }

        private void magnify(float value, float x, float y) {
            if (bitmap == null) return;
            float next = Math.min(6, Math.max(1, value));
            offsetX += (x - getWidth() / 2f - offsetX) * (1 - next / zoom);
            offsetY += (y - getHeight() / 2f - offsetY) * (1 - next / zoom);
            zoom = next;
            fit();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            super.onSizeChanged(w, h, oldW, oldH);
            fit();
        }

        private void fit() {
            if (bitmap == null || getWidth() == 0 || getHeight() == 0) return;
            float w = bitmap.getWidth(), h = bitmap.getHeight();
            float scale = Math.min(getWidth() / w, getHeight() / h) * zoom;
            float dx = (getWidth() - w * scale) / 2, dy = (getHeight() - h * scale) / 2;
            offsetX = dx >= 0 ? 0 : Math.min(-dx, Math.max(dx, offsetX));
            offsetY = dy >= 0 ? 0 : Math.min(-dy, Math.max(dy, offsetY));
            matrix.setScale(scale, scale);
            matrix.postTranslate(dx + offsetX, dy + offsetY);
            setImageMatrix(matrix);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                downY = event.getY();
                multiple = zoom > 1;
            }
            if (event.getPointerCount() > 1) multiple = true;
            pinch.onTouchEvent(event);
            tap.onTouchEvent(event);
            if (event.getActionMasked() == MotionEvent.ACTION_UP && !multiple && zoom == 1) {
                float dx = event.getX() - downX, dy = event.getY() - downY;
                if (Math.abs(dx) > dp(activity, 48) && Math.abs(dx) > Math.abs(dy) * 1.5f)
                    navigate(dx < 0 ? 1 : -1);
            }
            return true;
        }
    }
}
