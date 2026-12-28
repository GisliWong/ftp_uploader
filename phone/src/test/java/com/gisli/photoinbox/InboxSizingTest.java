package com.gisli.photoinbox;

/** Desktop regression checks for the sizing policy. Android measures the actual typeface at runtime. */
public final class InboxSizingTest {
    private static void check(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
    }

    public static void main(String[] args) {
        int cases = 0;
        for (int width : new int[]{240, 280, 320, 360, 393, 411, 480, 599, 600, 640, 719, 720, 840, 1024, 1280}) {
            for (int height : new int[]{220, 360, 479, 480, 640, 800, 1200}) {
                boolean dual = InboxSizing.twoPanes(width, height);
                int panel = dual ? InboxSizing.controls(width) : width;
                if (dual) {
                    check(panel >= 320 && panel <= 480, "receiver width");
                    check(width - panel >= 280, "album width");
                }
                // Reserve the wider XML margins even in a narrow split window.
                int usable = panel - 80;
                for (float density : new float[]{1f, 1.5f, 2f, 2.625f, 3.5f}) {
                    int space = Math.round(usable * density);
                    int button = InboxSizing.actionMaxWidth(space, density);
                    check(button >= 48*density - 1 && button <= space/2, "network action");
                    for (float font : new float[]{.85f, 1f, 1.15f, 1.3f, 1.5f, 2f}) {
                        for (String text : new String[]{"192.168.255.254", "172.031.255.254", "10.0.0.2", "001234"}) {
                            float normal = (text.length() == 6 ? 28 : 30) * density * font;
                            float advance = text.length() * .65f;
                            float result = InboxSizing.numberSize(normal, normal * advance, space, density);
                            check(result > 0 && result <= normal, "unexpected size");
                            check(result * advance <= space + .01f, "clipped " + text + " at " + width);
                            if (normal * advance <= space - 2*density) check(result == normal,"unneeded reduction");
                            cases++;
                        }
                    }
                }
            }
        }
        check(!InboxSizing.twoPanes(360,780) && InboxSizing.twoPanes(780,360), "rotation");
        check(InboxSizing.numberSize(30,270,48,1)==14, "narrow window retains readable size for wrapping");
        System.out.println("PASS: " + cases + " viewport, density, font scale and text sizing cases");
    }
}
