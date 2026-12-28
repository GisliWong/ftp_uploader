package com.gisli.ftpuploader;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;

import static com.gisli.ftpuploader.CameraGlyphs.*;

/** Small bitmap alphabet for cameras without a complete Chinese system font. */
final class CameraInk {
    private final Bitmap atlas;
    private final Paint brush = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private final android.util.SparseArray<PorterDuffColorFilter> colors =
            new android.util.SparseArray<PorterDuffColorFilter>();

    CameraInk(Resources resources) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inScaled = false;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        atlas = BitmapFactory.decodeResource(resources, R.raw.camera_sheet, options);
    }

    private void color(int argb) {
        PorterDuffColorFilter tint = colors.get(argb);
        if (tint == null) {
            tint = new PorterDuffColorFilter(argb, PorterDuff.Mode.SRC_IN);
            colors.put(argb, tint);
        }
        brush.setColorFilter(tint);
    }

    private static int glyph(char c) {
        // All menu text is included at build time. Non-DCF filenames can contain other symbols.
        if (c >= ' ' && c <= '~') return c - ' ';
        int index = TEXT.indexOf(c);
        return index < 0 ? '?' - ' ' : index;
    }

    private static int width(String value, int end) {
        int units = 0;
        for (int i = 0; i < end; i++) units += WIDTH[glyph(value.charAt(i))];
        return units;
    }

    private void draw(Canvas c, int slot, float x, float y, float side) {
        int sx = slot % COLS * CELL, sy = slot / COLS * CELL;
        src.set(sx, sy, sx + CELL, sy + CELL);
        float half = side * .5f;
        dst.set(x - half, y - half, x + half, y + half);
        c.drawBitmap(atlas, src, dst, brush);
    }

    void icon(Canvas c, int id, float x, float y, float size, int argb) {
        color(argb);
        draw(c, id, x, y, size);
    }

    // Return the caret position using exactly the same advances as rendering.
    float line(Canvas c, String value, float left, float right, float mid,
               float pixels, int argb, Paint.Align align, int cursor) {
        int units = width(value, value.length());
        float scale = Math.min(pixels / EM, (right - left) / Math.max(1, units));
        float start = align == Paint.Align.LEFT ? left : align == Paint.Align.RIGHT
                ? right - units * scale : (left + right - units * scale) * .5f;
        color(argb);
        int advance = 0;
        for (int i = 0; i < value.length(); i++) {
            int slot = glyph(value.charAt(i));
            if (slot != 0) draw(c, slot, start + (advance + WIDTH[slot] * .5f) * scale,
                    mid, CELL * scale);
            advance += WIDTH[slot];
        }
        return start + (cursor < 0 ? 0 : width(value, Math.min(value.length(), cursor))) * scale;
    }
}
