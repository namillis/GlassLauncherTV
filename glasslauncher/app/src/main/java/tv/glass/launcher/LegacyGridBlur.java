package tv.glass.launcher;

import android.graphics.Bitmap;

import java.util.Arrays;

/** Repeated box blur for the legacy grid preview. Three passes approximate
 *  a Gaussian kernel after the caller downsamples the wallpaper.
 *
 *  <p>Each pass averages every channel over the clamped window
 *  [i - radius, i + radius] (the window shrinks at the edges; edge pixels are
 *  not repeated), first along rows, then along columns, rounding down. The
 *  window sums run incrementally, so a pass costs the same at any radius. */
final class LegacyGridBlur {
    private LegacyGridBlur() {}

    static Bitmap apply(Bitmap bitmap, int radius, int passes) {
        if (bitmap == null || radius <= 0 || passes <= 0) return bitmap;
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        blurArgb(pixels, width, height, radius, passes);
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
        return bitmap;
    }

    static void blurArgb(int[] pixels, int width, int height, int radius) {
        blurArgb(pixels, width, height, radius, 1);
    }

    static void blurArgb(int[] pixels, int width, int height, int radius, int passes) {
        if (passes <= 0 || pixels == null || width <= 0 || height <= 0
                || pixels.length < width * height || radius <= 0) return;
        // One set of scratch arrays for every pass.
        int[] horizontal = new int[width * height];
        int[] colA = new int[width], colR = new int[width];
        int[] colG = new int[width], colB = new int[width];
        for (int pass = 0; pass < passes; pass++) {
            blurRows(pixels, horizontal, width, height, radius);
            blurColumns(horizontal, pixels, width, height, radius, colA, colR, colG, colB);
        }
    }

    private static void blurRows(int[] src, int[] dst, int width, int height, int radius) {
        int last = width - 1;
        for (int y = 0; y < height; y++) {
            int row = y * width;
            int a = 0, r = 0, g = 0, b = 0;
            for (int i = 0, end = Math.min(last, radius); i <= end; i++) {
                int c = src[row + i];
                a += c >>> 24;
                r += (c >>> 16) & 0xff;
                g += (c >>> 8) & 0xff;
                b += c & 0xff;
            }
            for (int x = 0; x < width; x++) {
                int count = Math.min(last, x + radius) - Math.max(0, x - radius) + 1;
                dst[row + x] = ((a / count) << 24) | ((r / count) << 16)
                        | ((g / count) << 8) | (b / count);
                int in = x + 1 + radius;
                if (in <= last) {
                    int c = src[row + in];
                    a += c >>> 24;
                    r += (c >>> 16) & 0xff;
                    g += (c >>> 8) & 0xff;
                    b += c & 0xff;
                }
                int out = x - radius;
                if (out >= 0) {
                    int c = src[row + out];
                    a -= c >>> 24;
                    r -= (c >>> 16) & 0xff;
                    g -= (c >>> 8) & 0xff;
                    b -= c & 0xff;
                }
            }
        }
    }

    /** Column pass, walked row by row with one running sum per column so the
     *  reads stay sequential in memory. */
    private static void blurColumns(int[] src, int[] dst, int width, int height, int radius,
                                    int[] colA, int[] colR, int[] colG, int[] colB) {
        int last = height - 1;
        Arrays.fill(colA, 0);
        Arrays.fill(colR, 0);
        Arrays.fill(colG, 0);
        Arrays.fill(colB, 0);
        for (int i = 0, end = Math.min(last, radius); i <= end; i++) {
            addRow(src, i * width, width, colA, colR, colG, colB, 1);
        }
        for (int y = 0; y < height; y++) {
            int count = Math.min(last, y + radius) - Math.max(0, y - radius) + 1;
            int row = y * width;
            for (int x = 0; x < width; x++) {
                dst[row + x] = ((colA[x] / count) << 24) | ((colR[x] / count) << 16)
                        | ((colG[x] / count) << 8) | (colB[x] / count);
            }
            int in = y + 1 + radius;
            if (in <= last) addRow(src, in * width, width, colA, colR, colG, colB, 1);
            int out = y - radius;
            if (out >= 0) addRow(src, out * width, width, colA, colR, colG, colB, -1);
        }
    }

    private static void addRow(int[] src, int row, int width,
                               int[] colA, int[] colR, int[] colG, int[] colB, int sign) {
        for (int x = 0; x < width; x++) {
            int c = src[row + x];
            colA[x] += sign * (c >>> 24);
            colR[x] += sign * ((c >>> 16) & 0xff);
            colG[x] += sign * ((c >>> 8) & 0xff);
            colB[x] += sign * (c & 0xff);
        }
    }
}
