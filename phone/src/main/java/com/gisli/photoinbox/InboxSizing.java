package com.gisli.photoinbox;

/** Dimensions here use the available content area, after bars and display cutouts. */
final class InboxSizing {
    private InboxSizing() {}

    static boolean twoPanes(int widthDp, int heightDp) {
        return widthDp >= 720 || (widthDp >= 600 && heightDp < 480);
    }

    static int controls(int widthDp) {
        return Math.max(320, Math.min(480, widthDp / 2));
    }

    static int actionMaxWidth(int panelWidth, float density) {
        return Math.max(Math.round(48 * density), panelWidth / 2);
    }

    static float numberSize(float preferredPx, float measuredPx, int widthPx, float density) {
        if (measuredPx <= 0 || measuredPx <= widthPx - 2 * density) return preferredPx;
        float fit = (float)Math.floor(preferredPx * (widthPx - 2 * density) / measuredPx);
        return Math.min(preferredPx, Math.max(14 * density, fit));
    }
}
