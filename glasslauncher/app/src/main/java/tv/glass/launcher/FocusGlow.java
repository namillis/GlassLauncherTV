package tv.glass.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * tvOS glow under the selected home-row app (round 3, X6; approval
 * picture 3 item 6): the app's own color, soft, around its card. Over black
 * tvOS reads about 9 59 58 one px outside a teal card and is back to the
 * background (13 12 12) by about 19 px.
 *
 * <p>Drawn as one ALPHA_8 mask (the card's rounded rect, box-blurred to a
 * Gaussian of {@link #SIGMA_SCREEN_PX} screen px) tinted with the card's
 * mean color at {@link #PEAK_ALPHA}. The mask is built once per card size,
 * off the UI thread ({@link Cache}); drawing allocates nothing. Home row
 * only: All apps keeps its plain focus.
 */
final class FocusGlow {
    /** Gaussian sigma of the glow on screen (1080p px): erfc falloff puts
     *  it about 0.45 of the peak at 1 px and within 3 levels of the
     *  backdrop by 19 px (round 4: 9.2 left +4 over black at 19 px). */
    static final float SIGMA_SCREEN_PX = 8.0f;
    /** Glow alpha at the card edge before the blur halves it: 0.80 x 0.5 =
     *  0.40 just outside, which over black gives tvOS's 9 59 58 for a
     *  teal card of about 3 129 127. */
    static final int PEAK_ALPHA = 204;
    static final int BOX_PASSES = 3;

    /** Box radius (card px) whose {@link #BOX_PASSES} passes approximate
     *  the sigma at the focus scale: sigma^2 = passes ((2r+1)^2 - 1) / 12. */
    static int boxRadius(float focusScale) {
        double sigma = SIGMA_SCREEN_PX / focusScale;
        double side = Math.sqrt(12.0 * sigma * sigma / BOX_PASSES + 1.0);
        return Math.max(1, (int) Math.round((side - 1.0) / 2.0));
    }

    /** Mean color of the opaque pixels (alpha >= 128), opaque ARGB;
     *  mid gray when there are none. */
    static int glowColor(int[] argb, int count) {
        long r = 0, g = 0, b = 0;
        int n = 0;
        for (int i = 0; i < count; i++) {
            int c = argb[i];
            if ((c >>> 24) < 128) continue;
            r += (c >> 16) & 0xff;
            g += (c >> 8) & 0xff;
            b += c & 0xff;
            n++;
        }
        if (n == 0) return 0xFF808080;
        return 0xFF000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
    }

    private final Bitmap mask;
    private final float margin;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

    FocusGlow(int cardW, int cardH, float corner, float focusScale) {
        int r = boxRadius(focusScale);
        int m = r * BOX_PASSES + 2;
        margin = m;
        int w = cardW + 2 * m, h = cardH + 2 * m;
        Bitmap argb = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setColor(0xFFFFFFFF);
        new Canvas(argb).drawRoundRect(new RectF(m, m, m + cardW, m + cardH),
                corner, corner, fill);
        int[] px = new int[w * h];
        argb.getPixels(px, 0, w, 0, 0, w, h);
        LegacyGridBlur.blurArgb(px, w, h, r, BOX_PASSES);
        argb.setPixels(px, 0, w, 0, 0, w, h);
        mask = argb.extractAlpha();
        argb.recycle();
    }

    /** Glow colors of card bitmaps, worked out on the worker that renders
     *  them ({@link #prepareColor}). Weak keys: an entry goes with its bitmap. */
    private static final Map<Bitmap, Integer> COLORS =
            Collections.synchronizedMap(new WeakHashMap<>());

    /** Work out a card's glow color ahead of drawing. Call on the thread
     *  that rendered it. */
    static void prepareColor(Bitmap card) {
        if (card == null || card.isRecycled() || card.getConfig() == Bitmap.Config.HARDWARE) return;
        COLORS.put(card, glowColor(card));
    }

    /** {@link #glowColor(Bitmap)}, read from {@link #prepareColor}'s result
     *  when there is one, else worked out now and kept. */
    static int colorOf(Bitmap card) {
        Integer c = COLORS.get(card);
        if (c != null) return c;
        int color = glowColor(card);
        if (card != null) COLORS.put(card, color);
        return color;
    }

    /** Mean color of a card bitmap, sampled on a coarse grid. */
    static int glowColor(Bitmap card) {
        if (card == null || card.isRecycled() || card.getWidth() <= 0) return 0xFF808080;
        int sw = Math.min(32, card.getWidth()), sh = Math.min(20, card.getHeight());
        int[] px = new int[sw * sh];
        for (int y = 0; y < sh; y++) {
            for (int x = 0; x < sw; x++) {
                px[y * sw + x] = card.getPixel(x * card.getWidth() / sw + card.getWidth() / (2 * sw),
                        y * card.getHeight() / sh + card.getHeight() / (2 * sh));
            }
        }
        return glowColor(px, px.length);
    }

    /**
     * Builds the glow for one card size on a background thread, so the
     * blur never runs inside onDraw. UI thread only. {@link #get} returns
     * null until the glow for the asked size is ready; the caller skips the
     * glow for those frames, and {@code onReady} runs (UI thread) once it
     * is, so the caller can redraw.
     */
    static final class Cache {
        private static final ThreadPoolExecutor WORKER = worker();

        private static ThreadPoolExecutor worker() {
            ThreadPoolExecutor e = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>());
            e.allowCoreThreadTimeOut(true);
            return e;
        }

        private final Handler ui = new Handler(Looper.getMainLooper());
        private final Runnable onReady;
        private FocusGlow glow;
        /** The size {@link #glow} was built for, then the size being built
         *  (or that failed to build, which is not retried). */
        private final float[] glowSize = new float[4];
        private final float[] askedSize = {-1, -1, -1, -1};

        Cache(Runnable onReady) {
            this.onReady = onReady;
        }

        FocusGlow get(int cardW, int cardH, float corner, float focusScale) {
            if (glow != null && same(glowSize, cardW, cardH, corner, focusScale)) return glow;
            if (same(askedSize, cardW, cardH, corner, focusScale)) return null;
            set(askedSize, cardW, cardH, corner, focusScale);
            try {
                WORKER.execute(() -> {
                    FocusGlow built;
                    try {
                        built = new FocusGlow(cardW, cardH, corner, focusScale);
                    } catch (OutOfMemoryError | RuntimeException e) {
                        built = null;
                    }
                    final FocusGlow done = built;
                    ui.post(() -> {
                        if (done == null || !same(askedSize, cardW, cardH, corner, focusScale)) return;
                        glow = done;
                        set(glowSize, cardW, cardH, corner, focusScale);
                        onReady.run();
                    });
                });
            } catch (RejectedExecutionException e) {
                set(askedSize, -1, -1, -1, -1);   // try again on the next draw
            }
            return null;
        }

        private static boolean same(float[] s, int w, int h, float corner, float scale) {
            return s[0] == w && s[1] == h && s[2] == corner && s[3] == scale;
        }

        private static void set(float[] s, float w, float h, float corner, float scale) {
            s[0] = w;
            s[1] = h;
            s[2] = corner;
            s[3] = scale;
        }
    }

    /** Draw around a card whose top-left corner is at ({@code left}, {@code top}). */
    void draw(Canvas canvas, float left, float top, int color) {
        if (GlassPath.hideGlass()) return;
        paint.setColor(color);
        paint.setAlpha(PEAK_ALPHA);
        canvas.drawBitmap(mask, left - margin, top - margin, paint);
    }
}
