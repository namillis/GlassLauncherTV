package tv.glass.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.text.format.DateFormat;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.BitmapShader;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextPaint;
import android.util.ArrayMap;
import android.util.ArraySet;
import android.util.DisplayMetrics;
import android.util.LruCache;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.SoundEffectConstants;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.OverScroller;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class LauncherActivity extends Activity implements HoldHomePanel.Source {

    /** Round icon cache size. Its only consumers are the settings lists'
     *  app rows (smallIconFor, onIconLoaded), which draw it at px(40) = 20 dp;
     *  rendering at that size means it is never scaled. */
    private static final int    ICON_DP        = 20;
    private static final int    RING_STROKE_DP = 3;
    // TV-style 5:3 banner tiles, sized dynamically from the screen width and
    // selected 4–7 column count (see computeTileDims()).
    // Volatile: written on the UI thread (onCreate / config change), read on
    // the icon executor inside loadBannerBlocking.
    private volatile int        tileWpx      = 0;   // banner / cell width
    private volatile int        bannerHpx    = 0;   // banner height (5:3)
    private volatile int        tileCornerPx = 0;   // corner radius
    private volatile int        cellHpx      = 0;   // cell height (banner + focused label)
    private volatile int        plateHpx     = 0;   // favorites plate height (tvOS dock 230 px)
    // Clock cadence lives in {@link ClockFormatter#nextMinuteDelay} now.
    // The launcher schedules ticks aligned to the minute boundary so a
    // 1 Hz wakeup loop is avoided; the clock has no seconds, so anything
    // finer would be 59 wakeups per minute of pure waste.
    private static final String PREFS          = "glass_launcher";
    private static final String KEY_WP_URI     = "wp_uri";
    /** Slideshow: picked folder (SAF tree URI string), the rotation setting
     *  ({@code 0}=off, {@code 1}=each restart, {@code 5..60}=minutes), and the
     *  current sequential position. */
    private static final String KEY_SLIDESHOW_FOLDER = "slideshow_folder";
    private static final String KEY_SLIDESHOW_FOLDER_NAME = "slideshow_folder_name";
    private static final String KEY_SLIDESHOW_DURATION = "slideshow_duration_sec";
    private static final String KEY_SLIDESHOW_RESTART  = "slideshow_restart";
    private static final String KEY_SLIDESHOW_INDEX  = "slideshow_index";
    private static final String KEY_SLIDESHOW_SEED   = "slideshow_seed";
    /** Let Android draw the system wallpaper behind a transparent window. */
    private static final String KEY_SYSTEM_WALLPAPER = "system_wallpaper";
    private static final String KEY_SCROLL_IDX = "scroll_idx";
    private static final String KEY_APP_ORDER  = "app_order";
    /** v1.5.0: number of leading apps (in the visible / non-hidden order)
     *  that form the bottom "home favourites" row and, equivalently, the
     *  centred first row of the pull-down app drawer. Range [0, COLS]. Absent on
     *  first run after the v1.5.0 upgrade → resolved lazily to
     *  {@link HomeDrawerModel#defaultHomeCount(int)} (the first
     *  {@link HomeDrawerModel#COLS} of the
     *  user's EXISTING stored order) so an upgrade never resets favourites.
     *  The flat {@link #KEY_APP_ORDER} string is unchanged and stays the
     *  single source of truth for ordering; this key only records where the
     *  home/drawer boundary sits. */
    static final String KEY_HOME_COUNT = "home_count";
    static final String KEY_LAYOUT_COLUMNS = "layout_columns";
    static final String KEY_CARD_CORNER_PERCENT = "card_corner_percent";
    private static final String KEY_FOCUS_BORDER_ENABLED = "focus_border_enabled";
    private static final String KEY_FOCUS_BORDER_COLOR = "focus_border_color";
    private static final String KEY_FAVORITES_BACKGROUND = "favorites_background";
    static final String KEY_SINGLE_ROW = "single_row";
    private static final String KEY_WRAP_HOME_ROW = "wrap_home_row";
    static final String KEY_CUSTOM_ICON_BACKGROUND = "custom_icon_background";
    private static final String KEY_HOME_OPENS_ALL_APPS = "home_opens_all_apps";
    // Persisted remote-key→app shortcut map. Format: "kc=pkg,kc=pkg,...".
    // Keys are raw Android keycode integers (e.g. 183 = KEYCODE_PROG_RED).
    // Loaded once at startup into the in-memory keyMap SparseArray; every
    // mapped key press anywhere on the home screen launches its app via
    // dispatchKeyEvent. Saved synchronously on every config change so the
    // user never has to confirm.
    static final String KEY_KEYMAP     = "key_map";
    /** Button shortcuts also work in other apps, through the Home button
     *  service (off by default). The service reads it from the same prefs. */
    static final String KEY_SHORTCUTS_ANY_APP = "shortcuts_any_app";
    // Persisted set of packages hidden from the home shelf. Comma-separated
    // package names. The list is "hide from shelf only" — hidden packages
    // are still visible in the keymap picker so they can be bound to a
    // remote-key shortcut. Loaded once at startup into hiddenApps; saved
    // synchronously on every toggle.
    static final String KEY_HIDDEN      = "hidden_apps";
    /** Encoded package/input identity → local display-name overrides. */
    static final String KEY_CUSTOM_NAMES = "custom_names";
    /** Persisted "show clock" preference. true = clock pill rendered with
     *  a "EEE · h:mm a" date prefix (locale-aware short day-of-week);
     *  false = clock pill hidden entirely and no minute tick scheduled.
     *  v1.3.0 introduced this toggle alongside the unified settings panel.
     *  Default true so existing installs see no behaviour change. */
    private static final String KEY_SHOW_CLOCK = "show_clock";
    /** v1.4.9: 3-state clock display mode (replaces the boolean show/hide).
     *  Persisted as an int; see {@link #CLOCK_FULL} / {@link #CLOCK_TIME_ONLY}
     *  / {@link #CLOCK_OFF}. {@link #KEY_SHOW_CLOCK} is still read once for
     *  migration of pre-v1.4.9 installs. */
    private static final String KEY_CLOCK_MODE = "clock_mode";
    /** Set once the liquid glass update has moved the old default big clock
     *  ({@link #CLOCK_FULL}) into the status capsule. */
    private static final String KEY_STATUS_CLOCK_MIGRATED = "status_clock_migrated";
    // Top-right bubble and gear geometry: see HomeGlass (H1B).
    private static final int    MATCH          = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int    WRAP           = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int    REQ_PICK_WP    = 42;
    private static final int    REQ_BACKUP_EXPORT = 43;
    private static final int    REQ_BACKUP_IMPORT = 44;
    private static final int    REQ_PICK_ICON  = 45;
    private static final int    REQ_PERM_MEDIA = 71;   // runtime media-read permission
    private static final long   MEDIA_SCAN_TIMEOUT_SEC = 10;
    private static final int    REQ_PERM_BT    = 72;   // runtime Nearby devices permission
    private static final String BACKUP_FILENAME   = "glasslauncher-backup.zip";
    /** Interval auto-enabled when a folder is picked while the slideshow is
     *  completely off. Must be one of {@link WallpaperModes#CHANGE_STEPS}. */
    private static final int    SLIDESHOW_DEFAULT_SEC = 30;

    // Subtle focus pop — animations toned down for performance / stability.
    // No vertical lift (saves a frame of layout work and removes a class of
    // visual jitter on slow TV ROMs). Scale is small enough to read as
    // "selected" without dominating the shelf.
    private static final float  FOCUS_SCALE    = TvGlass.FOCUS_SCALE;   // tvOS 1.224
    // Focused app tiles rise above the wallpaper with a soft platform shadow.
    // translationZ is animated with the existing scale tween, then reset to
    // zero on blur and recycler reuse so only the selected tile casts it.
    private static final int    FOCUS_SHADOW_Z_DP = 12;
    // Toolbar pill (network / mapper / wallpaper) focus pop. Smaller than
    // FOCUS_SCALE because the toolbar plates are themselves smaller — at
    // 1.06× the pop read as too aggressive against a 40 dp box. 1.04 is
    // enough for "this is selected" without dominating the corner.
    private static final float  BTN_FOCUS_SCALE = 1.04f;
    /** The idle gear is full white, as the approved H1B picture draws it
     *  (it was 0.6 alpha, which read gray on the glass bubble). */
    private static final float  GEAR_IDLE_ALPHA = 1f;
    // Bumped 130 -> 150 ms so the bounce has enough frames to be perceived
    // (at 130 ms the spring barely registered on 60 Hz panels). Still well
    // under the 200 ms threshold where animations start to feel sluggish.
    private static final int    FOCUS_DUR_MS   = TvGlass.FOCUS_DURATION_MS;   // tvOS 0.17 s
    private static final int    UNFOCUS_DUR_MS = 100;
    // Compositor-level alpha for every non-selected card while the context
    // menu is open. Applying the property to all attached cards in one UI
    // transaction keeps the dim transition on one frame at every grid density.
    private static final float  REORDER_DIM_ALPHA = 0.4f;
    // The drawer now travels between the focused home row and its resting
    // grid position, rather than fading across a fixed six-percent nudge.
    // Keep the duration short enough for remote input to feel immediate.
    private static final int    DRAWER_ANIM_MS = NavigationMotion.SURFACE_DURATION_MS;
    // Grid cards stay anchored in their layout slots. Only scale and shadow
    // ease to the focused state; held D-pad repeats still snap immediately.
    private static final int    GRID_FOCUS_DUR_MS = NavigationMotion.GRID_FOCUS_DURATION_MS;
    // PixelCopy is optional polish. If a legacy compositor never reaches the
    // requested frame or callback, open the drawer without blur rather than
    // leaving the home shelf hidden and navigation blocked indefinitely.
    private static final int    LEGACY_BLUR_CAPTURE_TIMEOUT_MS = 250;

    // Easing curves. Defined once, reused everywhere — no per-animation alloc.
    //   FOCUS_EASE      — decelerate-out, the canonical "press / lift" curve
    //   FOCUS_IN_BOUNCE — subtle overshoot for focus-IN only. Tension 2.8
    //                     gives a slightly springier "pop" than the previous
    //                     2.0 — the cell ticks ~7% past FOCUS_SCALE before
    //                     settling. Higher tension is a math-only change
    //                     with zero CPU / GPU cost. Peak visible width
    //                     (cellW * 1.073) still fits inside the cell stride,
    //                     so neighbours never overlap during the bounce.
    //   SCROLL_EASE     — Material standard ease-in-out for shelf scrolling
    //   REORDER_EASE    — quick decelerate for the swap slide
    //   MENU_IN         — gentle overshoot-free pop-in for the context menu
    private static final Interpolator FOCUS_EASE      = new DecelerateInterpolator(1.6f);
    private static final Interpolator FOCUS_IN_BOUNCE = new OvershootInterpolator(TvGlass.FOCUS_OVERSHOOT_TENSION);
    private static final Interpolator SCROLL_EASE     = new PathInterpolator(0.33f, 0f, 0.2f, 1f);
    private static final Interpolator REORDER_EASE    = new PathInterpolator(0.25f, 0.1f, 0.2f, 1f);
    private static final Interpolator MENU_IN         = new PathInterpolator(0.18f, 0.7f, 0.25f, 1f);
    private static final Interpolator MENU_OUT        = new PathInterpolator(0.4f, 0f, 0.7f, 0.3f);

    // Static icon-pipeline scratch buffers (sMatrixTL, sPixelBuf, sFillPts)
    // and paints (sMaskPaint, sSrcInPaint, sDrawPaint, sWhiteFill) used to
    // live here. They moved to {@link IconRenderer}, which is the only
    // consumer — pulling them out drops ~25 lines from the activity and
    // gives the icon pipeline a single home.
    //
    // sPhFill stays here because the only caller is {@code CellView.drawIcon}
    // (the placeholder rendered before the real icon bitmap arrives). It is
    // shared across every cell; one paint per process keeps GC pressure
    // zero on the cold-start icon-flood frames.
    private static final Paint sPhFill = new Paint(Paint.ANTI_ALIAS_FLAG);

    static {
        sPhFill.setStyle(Paint.Style.FILL);
        sPhFill.setColor(0x33FFFFFF);
    }

    private volatile float      density;
    // Volatile: read from background threads (wallpaper executor) inside
    // wpDrawable() and calcSampleSize(). Without volatile, weak-memory-model
    // CPUs could observe stale zeros and produce a 1px-tall wallpaper bitmap.
    private volatile int        screenW, screenH;
    private volatile boolean    destroyed       = false;
    // Wallpaper-loading guards live inside {@link WallpaperController} now.
    // The icon and app-list executors stay in the activity because their
    // hot-path consumers (CellView icon delivery, package broadcast
    // refresh) live here.
    private final AtomicBoolean appsLoading     = new AtomicBoolean(false);
    /** Set when {@link #loadApps} was asked to run while a scan was already
     *  in flight. That scan may have queried PackageManager before the change
     *  that asked for it (an install right after boot), so one more scan runs
     *  when it finishes. */
    private final AtomicBoolean rescanAfterScan = new AtomicBoolean(false);
    /** Retries left after a scan that found no installed app; see
     *  {@link AppInfo#isFailedScan}. Reset by every good scan. UI thread. */
    private int failedScanRetries = FAILED_SCAN_MAX_RETRIES;
    private static final int  FAILED_SCAN_MAX_RETRIES = 3;
    private static final long FAILED_SCAN_RETRY_MS    = 3000L;
    /** {@link SystemClock#elapsedRealtime} of the last good scan, 0 before
     *  the first. {@link #rescanIfStale} re-runs the scan on resume when it is
     *  older than {@link #SCAN_STALE_MS}, which also catches a missed
     *  broadcast. UI thread. */
    private long lastGoodScanAt = 0L;
    private static final long SCAN_STALE_MS = 4L * 60 * 60 * 1000;

    private PackageManager      pm;
    /** Single shared {@link android.content.SharedPreferences} handle.
     *  Android's {@link Context#getSharedPreferences} caches by name
     *  internally, so every repeated call returns the same instance —
     *  but the call still walks a HashMap inside Context. Caching the
     *  reference once at startup eliminates ~12 redundant lookups
     *  scattered through onCreate / onResume / onPause / loadKeyMap /
     *  loadHiddenApps / saveOrder / saveKeyMap / saveHiddenApps /
     *  applyStoredOrder / showSettingsPanel toggle / initCaches. Each
     *  hit is sub-microsecond; the cumulative saving is below GC
     *  noise but the field also makes the prefs dependency explicit
     *  at the activity level (every helper now reads {@code prefs}
     *  rather than re-resolving a string-keyed lookup). */
    private android.content.SharedPreferences prefs;

    private RecyclingShelfView shelf;
    /** Behind the big clock (round 4): see {@link TextScrim}. */
    private TextScrim clockScrim;

    /**
     * Soft black scrim behind text that sits straight on the wallpaper (the
     * big clock, and the Control Center round-button names, Gabriel
     * 2026-11-23 14:33). Per pixel it darkens the picture only as far as white
     * text needs ({@link TvGlass#scrimAlpha}, the glass's text cap), read
     * from the pre-blurred atlas under the text, so over a dark picture it
     * draws nothing. The alpha fades to 0 over {@link #PAD_DP} outside the
     * text's box, so there is no visible edge. Drawn as the clock's
     * background, past its bounds (root does not clip children).
     */
    private final class TextScrim extends Drawable {
        static final int PAD_DP = 16;      // 32 px soft edge
        static final int STEP_PX = 4;      // one mask pixel per 4 screen px
        private Bitmap mask, maskFor;
        private int maskX = Integer.MIN_VALUE, maskY, maskW, maskH;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF dst = new RectF();
        private final int[] loc = new int[2];

        private final Rect text = new Rect();
        /** Darken the whole view box, not just the text lines: a name
         *  centered in a wider cell is read against the whole cell. */
        private final boolean wholeView;
        /** What already dims the picture under the text (the Control
         *  Center's 0.70x home dim), so only what is still too bright after
         *  it gets darkened. 1 = nothing. */
        private final float dim;

        TextScrim(boolean wholeView, float dim) {
            this.wholeView = wholeView;
            this.dim = dim;
        }

        /** The text's own box inside the view (its laid-out lines), so a
         *  wide view with short centered text darkens only around the text. */
        private void textBox(View v, Rect out) {
            out.set(0, 0, v.getWidth(), v.getHeight());
            if (wholeView || !(v instanceof TextView)) return;
            TextView tv = (TextView) v;
            android.text.Layout layout = tv.getLayout();
            if (layout == null || layout.getLineCount() == 0) return;
            int dx = tv.getTotalPaddingLeft(), dy = tv.getTotalPaddingTop();
            int avail = v.getWidth() - dx - tv.getTotalPaddingRight();
            float l = Float.MAX_VALUE, r = -Float.MAX_VALUE, lw = 0f;
            for (int i = 0; i < layout.getLineCount(); i++) {
                l = Math.min(l, layout.getLineLeft(i));
                r = Math.max(r, layout.getLineRight(i));
                lw = Math.max(lw, layout.getLineWidth(i));
            }
            if (layout.getWidth() > avail) {
                // A single-line TextView lays out on a very wide line and
                // shifts it by gravity when drawing; place the text the same way.
                int g = tv.getGravity() & Gravity.HORIZONTAL_GRAVITY_MASK;
                // Our scrimmed texts are centered or start-aligned.
                l = g == Gravity.CENTER_HORIZONTAL ? (avail - lw) / 2f : 0f;
                r = l + lw;
            }
            out.set(Math.round(l) + dx, layout.getLineTop(0) + dy,
                    Math.round(r) + dx, layout.getLineBottom(layout.getLineCount() - 1) + dy);
        }

        @Override public void draw(Canvas canvas) {
            if (systemWallpaper || GlassPath.hideGlass()) return;
            if (!(getCallback() instanceof View)) return;
            View v = (View) getCallback();
            WallpaperController ctl = wallpaperCtl;
            Bitmap atlas = ctl != null ? ctl.frostedPreview() : null;
            textBox(v, text);
            int w = text.width(), h = text.height();
            if (atlas == null || atlas.isRecycled() || w <= 0 || h <= 0
                    || screenW <= 0 || screenH <= 0) return;
            v.getLocationOnScreen(loc);
            int x = loc[0] + text.left, y = loc[1] + text.top;
            if (atlas != maskFor || x != maskX || y != maskY || w != maskW || h != maskH) {
                rebuild(atlas, x, y, w, h);
            }
            if (mask == null) return;
            int pad = dp(PAD_DP);
            dst.set(text.left - pad, text.top - pad, text.right + pad, text.bottom + pad);
            canvas.drawBitmap(mask, null, dst, paint);
        }

        private void rebuild(Bitmap atlas, int x, int y, int w, int h) {
            maskFor = atlas;
            maskX = x;
            maskY = y;
            maskW = w;
            maskH = h;
            int pad = dp(PAD_DP);
            int bw = w + 2 * pad, bh = h + 2 * pad;
            int mw = Math.max(1, bw / STEP_PX), mh = Math.max(1, bh / STEP_PX);
            int[] r = TvGlass.region(TvGlass.SOURCE_CARD, screenW, screenH);
            int[] lay = WallpaperController.frostedAtlasSize(screenW, screenH);
            float sx = (float) atlas.getWidth() / lay[0], sy = (float) atlas.getHeight() / lay[1];
            int rl = Math.round(r[0] * sx), rt = Math.round(r[1] * sy);
            int rw = Math.max(1, Math.round((r[2] - r[0]) * sx));
            int rh = Math.max(1, Math.round((r[3] - r[1]) * sy));
            // Read only the part of the region the 5x5 windows below can reach.
            int ax0 = Integer.MAX_VALUE, ax1 = Integer.MIN_VALUE;
            for (int i = 0; i < mw; i++) {
                int ax = Math.round((x - pad + (i + 0.5f) * bw / mw) * rw / screenW);
                ax0 = Math.min(ax0, ax);
                ax1 = Math.max(ax1, ax);
            }
            int ay0 = Integer.MAX_VALUE, ay1 = Integer.MIN_VALUE;
            for (int j = 0; j < mh; j++) {
                int ay = Math.round((y - pad + (j + 0.5f) * bh / mh) * rh / screenH);
                ay0 = Math.min(ay0, ay);
                ay1 = Math.max(ay1, ay);
            }
            int sx0 = Math.max(0, Math.min(rw - 1, ax0 - 2));
            int sx1 = Math.max(0, Math.min(rw - 1, ax1 + 2));
            int sy0 = Math.max(0, Math.min(rh - 1, ay0 - 2));
            int sy1 = Math.max(0, Math.min(rh - 1, ay1 + 2));
            int sw = sx1 - sx0 + 1, sh = sy1 - sy0 + 1;
            int[] src = new int[sw * sh];
            atlas.getPixels(src, 0, sw, rl + sx0, rt + sy0, sw, sh);
            int[] out = new int[mw * mh];
            // A short name over a busy picture (bright twigs on dark
            // branches) is read against its brightest part, which the blur
            // averages away: whole-view scrims use the box's strongest
            // alpha everywhere in the box, then the same soft fade.
            float boxAlpha = -1f;
            for (int pass = wholeView ? 0 : 1; pass < 2; pass++) {
            for (int j = 0; j < mh; j++) {
                float syc = y - pad + (j + 0.5f) * bh / mh;
                // Distance outside the text box, for the soft edge.
                float dy = Math.max(0f, Math.max(y - syc, syc - (y + h)));
                for (int i = 0; i < mw; i++) {
                    float sxc = x - pad + (i + 0.5f) * bw / mw;
                    float dx = Math.max(0f, Math.max(x - sxc, sxc - (x + w)));
                    float d = (float) Math.hypot(dx, dy);
                    if (d >= pad) continue;
                    // The brightest atlas pixel in a 5x5 window: the blur
                    // already spreads ~10 px, the 20 px window covers sharp highlights.
                    int ax = Math.round(sxc * rw / screenW), ay = Math.round(syc * rh / screenH);
                    if (pass == 0 && d > 0f) continue;   // the box alone sets boxAlpha
                    float a = 0f;
                    if (pass == 1 && wholeView) {
                        a = Math.max(0f, boxAlpha);
                    } else for (int oy = -2; oy <= 2; oy++) {
                        int yy = Math.max(0, Math.min(rh - 1, ay + oy));
                        for (int ox = -2; ox <= 2; ox++) {
                            int xx = Math.max(0, Math.min(rw - 1, ax + ox));
                            int c = src[(yy - sy0) * sw + (xx - sx0)];
                            a = Math.max(a, TvGlass.scrimAlpha(Math.round(((c >> 16) & 0xff) * dim),
                                    Math.round(((c >> 8) & 0xff) * dim), Math.round((c & 0xff) * dim)));
                        }
                    }
                    if (pass == 0) {
                        boxAlpha = Math.max(boxAlpha, a);
                        continue;
                    }
                    float t = 1f - d / pad;
                    a *= t * t * (3f - 2f * t);   // smoothstep fade outside the box
                    out[j * mw + i] = Math.round(a * 255f) << 24;
                }
            }
            }
            Bitmap old = mask;
            mask = Bitmap.createBitmap(out, mw, mh, Bitmap.Config.ARGB_8888);
            if (old != null && getCallback() instanceof View) {
                ((View) getCallback()).postOnAnimation(old::recycle);
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** The atlas the last whole-tree invalidate was for (S1). */
    private Bitmap lastTreeAtlas;
    /** The home row's plate rim (stretches toward a selected end app). */
    private TvGlassRim homePlateRim;
    /** v1.5.0 pull-down app drawer (vertical recycling grid). Lives directly
     *  above the home shelf in {@link #buildLayout}; GONE until the user
     *  presses DPAD_DOWN on a home cell. */
    private AppDrawer           drawer;
    /** Number of leading visible apps that are "home" apps. {@code -1} until
     *  resolved from {@link #KEY_HOME_COUNT} (or its default) the first time
     *  the app list is known — see {@link #resolveHomeCount(int)}. Always
     *  clamped to {@code [0, min(layoutColumns, visibleCount)]} before use. */
    private int                 homeCount = -1;
    private int layoutColumns = LayoutOptions.DEFAULT_COLUMNS;
    private int cardCornerPercent = LayoutOptions.DEFAULT_CORNER_PERCENT;
    private int appliedLayoutColumns = LayoutOptions.DEFAULT_COLUMNS;
    private int appliedCardCornerPercent = LayoutOptions.DEFAULT_CORNER_PERCENT;
    private boolean focusBorderEnabled = LayoutOptions.DEFAULT_FOCUS_BORDER_ENABLED;
    private int focusBorderColor = LayoutOptions.DEFAULT_FOCUS_COLOR;
    private boolean favoritesBackground = LayoutOptions.DEFAULT_FAVORITES_BACKGROUND;
    private boolean appliedFocusBorderEnabled = LayoutOptions.DEFAULT_FOCUS_BORDER_ENABLED;
    private int appliedFocusBorderColor = LayoutOptions.DEFAULT_FOCUS_COLOR;
    private boolean appliedFavoritesBackground = LayoutOptions.DEFAULT_FAVORITES_BACKGROUND;
    /** Every visible app sits on one scrolling home row and there is no app
     *  drawer. {@link #homeCount} is kept untouched so switching back restores
     *  the row-and-grid split. */
    private boolean singleRow = LayoutOptions.DEFAULT_SINGLE_ROW;
    private boolean appliedSingleRow = LayoutOptions.DEFAULT_SINGLE_ROW;
    /** A single LEFT/RIGHT press past the home row's last app jumps back to
     *  the first (and the other way round). Off stops at the ends. */
    private boolean wrapHomeRow = LayoutOptions.DEFAULT_WRAP_HOME_ROW;
    /** Pressing HOME while already on the home screen opens the app grid. */
    private boolean homeOpensAllApps = LayoutOptions.DEFAULT_HOME_OPENS_ALL_APPS;
    /** All apps order: {@link AppUsage#SORT_CUSTOM} (the saved order, which
     *  Move edits), Recent or Most used. A usage sort only changes what the
     *  grid shows; {@link #appList} and the saved order stay as they are, so
     *  Custom brings the user's order back. */
    private int allAppsSort = AppUsage.SORT_CUSTOM;
    /** Latest numbers from {@link UsageAccess}: null without Usage access,
     *  before the first read, or when nothing uses them. UI thread only. */
    private Map<String, AppUsage.Stat> usage;
    /** Reads usage off the UI thread. One thread and one queue slot: a
     *  refresh asked for while one is waiting would read the same data. */
    private ThreadPoolExecutor usageExecutor;
    /** The usage the single home row is ordered by, or null for the custom
     *  order. It changes only where the order can't move under the user:
     *  before the first key press after Glass comes to the front, when the
     *  sort setting changes, and while Glass is in the background (see
     *  {@link #reorderRow}). Every other rebuild of the row reuses it, so a
     *  background read never reshuffles the row mid-navigation. */
    private Map<String, AppUsage.Stat> rowUsage;
    /** {@link #rowUsage} kept across {@link #recreate()}, so a layout change
     *  doesn't show the custom order until the next read. */
    private static Map<String, AppUsage.Stat> lastRowUsage;
    /** A key went down since Glass last came to the front. */
    private boolean keyPressedSinceFront;
    /** The sort changed; the next usage read may reorder the row even after
     *  key presses. */
    private boolean rowSortChanged;
    /** The app Glass opened last while in front, so {@link #onStop} can move
     *  it to the front of a Recent row before Glass is seen again. Null for
     *  TV inputs and pinned shortcuts, which have no usage data. */
    private String rowLaunchedPkg;
    /** Dark tile behind custom icons that have transparency. Off draws the
     *  logo alone, with no focus shadow box (see {@link #freeFormTiles}). */
    private boolean customIconBackground = LayoutOptions.DEFAULT_CUSTOM_ICON_BACKGROUND;
    private boolean appliedCustomIconBackground = LayoutOptions.DEFAULT_CUSTOM_ICON_BACKGROUND;
    /** Rendered tiles that are a bare logo with no tile behind it. Cells
     *  give these an empty outline so focusing them casts no box shadow.
     *  Weak keys: a tile leaves the set when the banner cache drops it. */
    private final java.util.Set<Bitmap> freeFormTiles = Collections.synchronizedSet(
            Collections.newSetFromMap(new java.util.WeakHashMap<>()));
    private boolean layoutApplyPending = false;
    // Wallpaper rendering uses two stacked ImageViews. wallpaperFront is on
    // top (always visible to the user); wallpaperBack sits below and is the
    // staging slot used during a fade. Roles do NOT swap — the
    // {@link WallpaperController} that drives both views enforces the
    // "front is always front" invariant. The activity holds these as
    // fields only so {@code onDestroy} can clear the references; all
    // bitmap mutation goes through the controller.
    private ImageView          wallpaperFront;
    private ImageView          wallpaperBack;
    private WallpaperController wallpaperCtl;
    private TextView           clockView;
    private View               netBtn;
    /** Live network-type state driving the netBtn glyph. One of
     *  {@link #NET_NONE}, {@link #NET_WIFI}, {@link #NET_ETHERNET}. Updated by
     *  {@link #netCallback} and on resume; UI-thread only. */
    private int                netState = NET_NONE;
    private static final int   NET_NONE     = 0;
    private static final int   NET_WIFI     = 1;
    private static final int   NET_ETHERNET = 2;
    private android.net.ConnectivityManager connMgr = null;
    private android.net.ConnectivityManager.NetworkCallback netCallback = null;
    /** BT status pill (shown only on devices with a Bluetooth radio — see
     *  {@link #hasBluetooth}). Null when the device has no BT feature. */
    private View               btBtn = null;
    /** Live BT state choosing the btBtn icon (connected / on / off). Updated
     *  by {@link #btReceiver} and on resume; UI-thread only. */
    private boolean            btOn        = false;
    private boolean            btConnected = false;
    private android.bluetooth.BluetoothAdapter btAdapter = null;
    /** Bluetooth pages of the settings sheet; built on first open. */
    private BluetoothPages btPages = null;
    /** True once {@link PackageManager#FEATURE_BLUETOOTH} is confirmed; cached
     *  so the per-resume state refresh and the layout gate agree. */
    private boolean            hasBluetooth = false;
    /** ACL + adapter-state receiver that repaints the BT pill live. Null until
     *  registered in {@link #onResume}; unregistered in {@link #onDestroy}. */
    private BroadcastReceiver  btReceiver = null;
    private WallpaperBlurView   favoritesBlurLayer;
    /** Blurred wallpaper behind the settings card; built with the sheet. */
    private WallpaperBlurView   settingsSheetBlurLayer;
    /** Temporary full-screen blur overlay. Legacy TVs keep the cached bitmap
     *  here while the drawer is open; modern TVs use it only during the
     *  sharp↔blur crossfade, then return to direct RenderEffect rendering. */
    private ImageView           drawerBlurLayer;
    private Bitmap              legacyGridBlurBitmap;
    private boolean             legacyGridBlurDirty = true;
    private boolean             legacyGridBlurCapturePending = false;
    private int                 legacyGridBlurCaptureGeneration = 0;
    private int                 drawerBlurTransitionGeneration = 0;
    private RingView           ringView;
    private FrameLayout        root;
    private Toast              currentToast;
    /** Holds the predictive-back callback registered on Android 13+ so
     *  {@link #onDestroy()} can unregister it explicitly. The callback is
     *  the one source of BACK handling on devices that route gestures
     *  through the platform's OnBackInvokedDispatcher (instead of via
     *  {@link #dispatchKeyEvent} / {@link #onBackPressed}). It must mirror
     *  the legacy back-priority chain: settings sheet → context menu /
     *  reorder mode → no-op (the launcher is HOME so it never finishes). */
    private android.window.OnBackInvokedCallback backInvokedCallback;

    // Single Handler on the main looper — was previously two (uiHandler +
    // clockHandler). The clock runnable is the only "named" callback; we
    // use clockTick as the token for removeCallbacks.
    private final Handler uiHandler    = new Handler(Looper.getMainLooper());
    /** The focus glow of the home row and All apps cards, built off the UI
     *  thread. When it is ready, the focused card redraws with it. */
    private final FocusGlow.Cache focusGlows = new FocusGlow.Cache(() -> {
        View f = getCurrentFocus();
        if (f != null) f.invalidate();
    });
    private       boolean clockRunning = false;

    // Clock formatter encapsulates all the per-tick allocation hygiene
    // (Calendar reuse, char[8] digit buffer, SpannableStringBuilder, AM/PM
    // spans). Pulled out of the activity into {@link ClockFormatter} —
    // the activity now only deals with scheduling / TextView wiring.
    private final ClockFormatter clockFmt = new ClockFormatter();

    /** Mirror of {@link #KEY_SHOW_CLOCK} loaded once at startup. The
     *  settings panel toggle writes the pref synchronously and updates
     *  this field + the {@link #clockView} visibility / tick scheduling
     *  in one step. Default {@code true} preserves v1.2.x behaviour for
     *  existing installs. */
    private boolean showClock  = true;
    /** 3-state clock display, cycled by the settings "Clock" row:
     *  FULL = big time + small day/date line; TIME_ONLY = big time only;
     *  OFF = hidden. {@link #showClock} stays as the convenience gate
     *  ({@code clockMode != CLOCK_OFF}) so existing tick/visibility code
     *  is untouched. STATUS = a small time in a tvOS-style glass capsule
     *  with the toolbar buttons, top right (the default). */
    private static final int CLOCK_FULL = 0, CLOCK_TIME_ONLY = 1, CLOCK_OFF = 2,
            CLOCK_STATUS = 3;
    /** Order the settings stepper walks the clock modes in. */
    private static final int[] CLOCK_STEP_ORDER = {
            CLOCK_STATUS, CLOCK_FULL, CLOCK_TIME_ONLY, CLOCK_OFF};
    private int clockMode = CLOCK_STATUS;
    /** Glass capsule behind the toolbar buttons; hosts {@link #clockView}
     *  in {@link #CLOCK_STATUS} mode, hidden otherwise. */
    private StatusBubble statusCapsule;
    private WallpaperBlurView statusCapsuleBlur;
    /** Closes or opens {@link #statusCapsule} for idle mode. */
    private android.animation.ValueAnimator statusIdleAnim;
    /** Network-lost badge inside the bubble (H1B). */
    private ImageView statusBadge;
    /** Width of the toolbar button cluster the capsule wraps. */
    private int statusClusterW;
    /** False while the drawer hides the home chrome. */
    private boolean homeChromeShown = true;
    // Tracks the system 12/24-hour preference; re-detected in startClock()
    // so a change in Settings → Date & time is picked up on the next
    // onResume without a ContentObserver.
    private boolean is24Hour   = false;

    // ── Wallpaper slideshow state (all UI-thread) ────────────────────────
    /** Picked folder tree-URI string, or {@code null} when no folder is set. */
    private String  slideshowFolderUri = null;
    /** Rotation interval in SECONDS: 0 = off, else one of {@link WallpaperModes#CHANGE_STEPS}. */
    private int     slideshowDurationSec = 0;
    /** "Change wallpaper on each restart" toggle (independent of the timer). */
    private boolean slideshowRestart   = false;
    /** Android draws the system wallpaper; the launcher draws none of its own. */
    private boolean systemWallpaper    = false;
    /** Position within the shuffled {@link #slideshowImages}. */
    private int     slideshowIndex     = 0;
    /** Seed for the current pass's shuffle order. Persisted so a restart
     *  rebuilds the same order and carries on from {@link #slideshowIndex}. */
    private long    slideshowSeed      = 0L;
    /** Cached child image document-URI strings for the folder; {@code null}
     *  until enumerated (off the UI thread). Volatile because it is written
     *  on the app executor and read on the UI thread. */
    private volatile String[] slideshowImages = null;
    /** Guards the once-per-process "each restart" image change so returning
     *  from another app doesn't re-roll the wallpaper. */
    private boolean slideshowRestartApplied = false;
    /** Retry counter for MediaStore enumeration failures (e.g., device reboot
     *  when MediaStore isn't ready yet). Capped at
     *  {@link #SLIDESHOW_ENUM_MAX_RETRIES} retries to prevent
     *  infinite loops if MediaStore is genuinely broken. */
    private int slideshowEnumerationRetries = 0;
    /** Foreground-only rotation tick. Re-posted by itself; cancelled in
     *  {@link #onPause} so the slideshow never runs (or wakes the device) in
     *  the background. */
    private final Runnable slideshowTick = new Runnable() {
        @Override public void run() {
            if (destroyed || systemWallpaper) return;
            advanceSlideshow();
            if (slideshowDurationSec > 0 && !uiPaused) {
                uiHandler.postDelayed(this, slideshowDurationSec * 1000L);
            }
        }
    };

    /** Rows shown in the picker: each = {folderKey, displayName, count}. */
    private final java.util.List<String[]> folderPickerData = new ArrayList<>();

    // ── Idle UI hide ──────────────────────────────────────────────────────
    /** Idle-hide timeout options in seconds: Off, 1 min, 2 min, 3 min, 5 min. */
    private static final int[]  IDLE_HIDE_STEPS_SEC = { 0, 60, 120, 180, 300 };
    private static final String KEY_IDLE_HIDE       = "idle_hide_sec";
    /** Default idle-hide timeout when slideshow folder is first picked. */
    private static final int    IDLE_HIDE_DEFAULT_SEC = 120;  // 2 min
    /** Currently configured idle-hide timeout (0 = off). */
    private int     idleHideSec    = 0;
    /** True while the UI is hidden; restored immediately on any key. */
    private boolean idleHideActive = false;
    /** Changes on every timer reset so a completed drawer close cannot hide
     *  the UI after the user has resumed navigating. */
    private int idleHideGeneration = 0;
    /** Single Runnable posted to {@link #uiHandler} after each user action.
     *  Cancelled on key press, onPause, and when slideshow becomes inactive. */
    private final Runnable idleHideTrigger = new Runnable() {
        @Override
        public void run() {
            beginIdleHide(idleHideGeneration);
        }
    };


    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            if (destroyed || !clockRunning) return;
            long now = System.currentTimeMillis();
            tickClock(now);
            // Schedule the next tick for the next minute boundary, with a
            // tiny 50 ms cushion so we land just AFTER :00 rather than just
            // before (avoids a tick firing twice in the same minute on a
            // slightly-fast wall-clock). See {@link ClockFormatter#nextMinuteDelay}.
            uiHandler.postDelayed(this, ClockFormatter.nextMinuteDelay(now));
        }
    };

    /** Refresh the clock TextView. Updates the digits on the minute boundary
     *  with no fade animation — simpler and stabler. The {@link #showClock}
     *  preference gates everything: when off the method short-circuits
     *  before any allocation or canvas-touching work. When on, the
     *  formatter renders with the locale-aware short day-of-week prefix
     *  (the time + date toggle is bundled in v1.3.0 so a single user
     *  preference controls both). */
    private void tickClock(long now) {
        TextView cv = clockView;
        if (cv == null) return;
        if (!showClock) return;
        boolean withDate = (clockMode == CLOCK_FULL);
        if (!clockFmt.shouldRepaint(now, withDate, is24Hour)) return; // no visible change
        cv.setText(clockFmt.format(now, withDate, is24Hour), TextView.BufferType.SPANNABLE);
    }

    // Volatile because these fields are nulled on the UI thread inside
    // {@link #onDestroy} and dereferenced on background workers
    // ({@code iconExecutor} for {@link #iconCache} / {@link #iconDiskCache},
    // {@code appExecutor} for {@link #appExecutor}'s self-reference inside
    // the cache-write runnable). The internal state of each — LruCache is
    // synchronized, IconDiskCache flips its own volatile {@code shuttingDown}
    // flag, ThreadPoolExecutor is documented thread-safe — covers the
    // logical correctness; volatile here covers the visibility of the
    // null assignment so a worker thread doesn't dereference a stale
    // non-null reference after the activity has begun teardown. Same
    // reasoning as the existing {@link #destroyed} volatile.
    private volatile ThreadPoolExecutor       iconExecutor;
    // Wallpaper executor moved into {@link WallpaperController} along with
    // the loading-guard atomic booleans. Only the icon and app-list
    // executors remain here; their hot paths live inside this activity.
    private volatile ExecutorService          appExecutor;
    private volatile LruCache<String, Bitmap> iconCache;
    /** In-memory cache of TV-style banner tiles for the home / drawer
     *  cells. Separate from {@link #iconCache} (which holds the small round
     *  chip icons): tiles are a different shape, size, and source. No disk
     *  cache — tiles regenerate per process (cheap: only the visible cells
     *  are warmed), keeping the icon disk cache untouched. */
    private volatile LruCache<String, Bitmap> bannerCache;
    /** Disk-backed sibling of {@link #iconCache}. Wired through the
     *  {@link LruCache#create(Object)} extension point so a memory-cache
     *  miss transparently falls through to a disk read; freshly-decoded
     *  icons are mirrored to disk via {@link IconDiskCache#writeAsync}
     *  on a background thread. Persists across cold starts so the
     *  shelf renders icons in the very first frame. See {@link
     *  IconDiskCache} javadoc for the full pipeline. */
    private volatile IconDiskCache            iconDiskCache;
    /** Durable source images selected by the user. Unlike IconDiskCache,
     *  these are user data rather than a disposable rendering cache. */
    private volatile CustomIconStore customIconStore;
    /** Package and label awaiting the system image picker's result. */
    private String pendingCustomIconPackage;
    private String pendingCustomIconLabel;

    // v1.5.0: widened from List<RecyclingShelfView.CellView> to List<IconTarget>
    // so the one icon pipeline feeds both the home-row cells and the app
    // drawer cells. See {@link IconTarget}.
    private final ArrayMap<String, List<IconTarget>> iconInflight = new ArrayMap<>();
    /** In-flight banner-tile loads keyed by package. The home / drawer cells
     *  display TV-style banner tiles (see {@link #bannerCache}); this is
     *  the banner counterpart of {@link #iconInflight}. Delivers to the same
     *  {@link IconTarget} cells (their display bitmap is the banner). */
    private final ArrayMap<String, List<IconTarget>> bannerInflight = new ArrayMap<>();
    private final List<AppInfo> appList = new ArrayList<>();
    /** Companion to {@link #appList} keyed by package name for O(1)
     *  {@link #findAppByPackage} lookups, used on every key press and
     *  settings refresh. Single source of truth: the map is
     *  rebuilt atomically inside the same UI block that mutates
     *  {@link #appList}, so the two never diverge mid-frame. */
    private final ArrayMap<String, AppInfo> appByPackage = new ArrayMap<>();

    /** Reusable scratch list for the filtered "visible" view of
     *  {@link #appList} that {@link #applyShelfApps} hands to the
     *  shelf when {@link #hiddenApps} is non-empty. Cleared and
     *  refilled in place on every invocation; the shelf's
     *  {@code setApps} snapshots into its own {@code displayed}
     *  list, so this scratch never leaks references across UI
     *  events. Eliminates one ~50-element ArrayList allocation per
     *  package broadcast / hide-toggle / loadApps reconcile when
     *  the user has any hidden apps configured. UI thread only —
     *  no synchronisation needed. */
    private final ArrayList<AppInfo> visibleScratch = new ArrayList<>();

    private boolean pkgChangedWhilePaused = false;
    /** Packages flagged by {@link #packageReceiver} as REPLACED / CHANGED
     *  whose icons must be re-decoded on the next reconcile. Cleared after
     *  the reconcile consumes it. UI-thread only — no synchronisation. */
    private final ArraySet<String> pendingIconInvalidations = new ArraySet<>();
    /** True between {@link #onPause} and {@link #onResume}. Read by the
     *  package broadcast receiver to decide whether to schedule a
     *  background {@link #loadApps} reconcile or just set
     *  {@link #pkgChangedWhilePaused} and let the next {@code onResume}
     *  fire it.
     *
     *  <p>Pre-1.4.3 the receiver always scheduled the post even while
     *  the user was in another app, burning ~50–250 ms of CPU on a
     *  background PM scan + cell rebuild that no human was looking at.
     *  Each scheduled post also kept the launcher process alive past
     *  the broadcast (the looper's pending message holds a strong
     *  reference to the activity), bumping memory pressure on the OS's
     *  LRU eviction order. Skipping the schedule while paused defers
     *  the same work to {@code onResume}, where the user is actually
     *  looking and the latency is amortised against the resume
     *  animation. The {@code pkgChangedWhilePaused} flag still
     *  triggers the resume-time reconcile so no broadcast is missed.
     *
     *  <p>UI-thread only — no synchronisation needed. */
    private boolean uiPaused = false;
    /** v1.5.x: set in {@link #onPause} when the drawer was open at pause time,
     *  consumed in {@link #onResume}. We DEFER the drawer teardown (restore
     *  shelf + rebuild home row) to resume so that launching an app from the
     *  drawer does not repaint the home screen into the frame the system
     *  snapshots for the launch transition — that repaint was the "home
     *  screen flashes for a few ms before the app opens" bug. Leaving the
     *  drawer as the last-painted surface makes the launch animate from the
     *  drawer (correct context), while a genuine return to the launcher still
     *  lands on a freshly-built home screen. */
    private boolean drawerWasOpenAtPause = false;

    /** Set when Uninstall / App-info is invoked from the OPEN drawer. Both
     *  launch a system screen (so the activity pauses), but unlike an app
     *  launch we want to come back INTO the drawer — mirroring Hide, which
     *  stays in the drawer. When this is true on {@link #onResume} the
     *  deferred teardown keeps the drawer open and re-asserts its focus /
     *  backdrop instead of restoring the home screen. The package-removed
     *  reconcile (loadApps → applyShelfApps → setApps) refreshes the drawer's
     *  list in place. {@link #pendingDrawerFocusIdx} carries the slot the
     *  acted-on app occupied so focus lands sensibly on return. */
    private boolean keepDrawerOpenOnResume = false;
    private int     pendingDrawerFocusIdx  = 0;
    /** Drawer index to re-focus after the post-uninstall reconcile rebuilds the
     *  drawer list (so the selector stays on the uninstalled app's slot — the
     *  app that slid into it — instead of being clamped to the last cell). -1
     *  when idle. Mirrors the in-place refocus the Hide path does directly. */
    private int     pendingDrawerRefocus   = -1;
    /** Package being uninstalled from the drawer, and whether it was a home-row
     *  app, so the reconcile can shrink the home row by one ONLY when the
     *  uninstall actually went through (a cancelled dialog leaves the package
     *  installed → no change). {@code null} when idle. */
    private String  pendingUninstallPkg     = null;
    private boolean pendingUninstallWasHome = false;
    private ViewTreeObserver.OnGlobalLayoutListener focusRestoreListener;
    private final int[]    ringCellLoc      = new int[2];
    private final int[]    ringRootLoc      = new int[2];
    /** Set false by anything that could move the launcher's root view on
     *  screen (configuration change, multi-window resize) and read by
     *  {@link #positionRing} to decide whether {@link #ringRootLoc} is
     *  still valid. The root view of a TV launcher essentially never
     *  moves once attached — its origin stays at (0, 0) of the activity
     *  window for the activity lifetime. Caching the root's screen
     *  coordinates eliminates one full {@link View#getLocationOnScreen}
     *  walk per {@link #positionRing} call (~5 matrix multiplications +
     *  ~5 offset accumulations across the view hierarchy depth). At
     *  60 fps × 150 ms focus animation = ~9 frames per focus event, so
     *  the per-focus saving is ~9 view-tree walks. Invalidated in
     *  {@link #onConfigurationChanged} because that's the only path
     *  that can move the activity window on a TV (HDMI swap, multi-
     *  window enter on tablet, font scale). The window-attached / first
     *  layout cycle is handled implicitly because the cached value is
     *  re-fetched every time {@code rootLocCached} is false.
     *
     *  <p>Not declared {@code volatile} because every read and write
     *  happens on the main UI thread (focus animator update listeners,
     *  {@link Activity#onConfigurationChanged}). */
    private boolean rootLocCached = false;
    private       int      ringLayoutW      = 0;  // RingView box width (landscape banner + margin)
    private       int      ringLayoutH      = 0;  // RingView box height
    private       float    cachedIcyOffset  = 0f;
    /** Runnable that performs the deferred package-broadcast reconcile.
     *
     *  <p>Pre-1.4.3 was a bare {@code this::loadApps} method-reference.
     *  v1.4.3 broadens the body to clear {@link #pkgChangedWhilePaused}
     *  before delegating, so a successful in-foreground reconcile
     *  doesn't leave the flag at {@code true} for the NEXT
     *  {@code onResume} to trip and re-fire {@link #loadApps}
     *  redundantly. The {@link #appsLoading} {@code compareAndSet}
     *  guard would short-circuit the redundant call, but the
     *  short-circuit still allocates the method-reference and walks
     *  the entry path — clearing the flag here is the cleaner fix.
     *
     *  <p>Reused for the {@link #onTrimMemory} 1 s deferred reload
     *  and the {@code RejectedExecutionException} retry path (see
     *  {@link #loadApps}'s catch). Both eventually call
     *  {@link #loadApps}; clearing the flag preemptively is the
     *  correct behaviour for both because they reconcile the in-memory
     *  state with PM regardless of the user's pause / resume cycle.
     *
     *  <p>Held as a single instance so callers can {@code postDelayed}
     *  / {@code removeCallbacks} the same Runnable across multiple
     *  paths without each re-allocating a method-reference. */
    private final Runnable pkgReloadRunnable = () -> {
        pkgChangedWhilePaused = false;
        loadApps();
    };

    private FrameLayout        menuOverlay   = null;
    /** Surface that currently owns the shared reorder context menu — set on
     *  entry to reorder mode by whichever of the home shelf / app drawer is
     *  reordering. See {@link ReorderHost}. */
    private ReorderHost        menuHost      = null;
    private       TextView    menuHide       = null;
    private       TextView    menuChangeIcon = null;
    private       TextView    menuResetIcon  = null;
    private       TextView    menuRename     = null;
    private       TextView    menuUninstall  = null;
    private       TextView    menuAppInfo    = null;
    private       TextView    menuMove       = null;
    private       AlertDialog renameDialog   = null;
    private       EditText    renameInput    = null;
    /** Snapshot of custom-icon presence for the app owning the open menu. */
    private boolean menuHasCustomIcon = false;
    private final int[]    menuCellLoc      = new int[2];
    private final int[]    menuRootLoc      = new int[2];
    private final int[]    menuOverlayLoc   = new int[2];

    // ── Remote-key → app shortcut state ──────────────────────────────────
    // Remote buttons with their own tag on the Remote buttons page: the four
    // colour keys, Menu and Subtitle (the six buttons Button shortcuts
    // offered before any button could be added). Any other button gets the
    // plain button glyph. Which buttons can be remapped is RemoteButtons'.
    static final int[]            SHORTCUT_KEYCODES = {
            KeyEvent.KEYCODE_PROG_RED,
            KeyEvent.KEYCODE_PROG_GREEN,
            KeyEvent.KEYCODE_PROG_YELLOW,
            KeyEvent.KEYCODE_PROG_BLUE,
            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_CAPTIONS,
    };
    // Color tag drawn next to each row label. ARGB. 0 = no colour (the
    // SHORTCUT_GLYPHS slot picks up — Menu and Subtitle render small
    // monochrome glyphs in place of the colour disc).
    private static final int[]    SHORTCUT_TAGS     = {
            0xFFE5484D, 0xFF30A46C, 0xFFF5C518, 0xFF3E63DD, 0, 0,
    };

    /** Shortcut row indicator kind. Parallel to {@link #SHORTCUT_KEYCODES}
     *  / {@link #SHORTCUT_TAGS}. The four
     *  colour rows show {@link #GLYPH_DOT} (a solid colour disc using
     *  the matching {@code SHORTCUT_TAGS} colour); Menu and Subtitle
     *  render small monochrome glyphs ({@link #GLYPH_HAMBURGER} =
     *  three short horizontal lines, {@link #GLYPH_CC} = the standard
     *  closed-captions "CC" badge) so every row has a visual indicator
     *  at the same x-position — symmetric across the slot list, no row
     *  reads as "label only" against the colour rows. v1.3.2 addition. */
    private static final int      GLYPH_DOT       = 0;
    private static final int      GLYPH_HAMBURGER = 1;
    private static final int      GLYPH_CC        = 2;
    private static final int[]    SHORTCUT_GLYPHS = {
            GLYPH_DOT, GLYPH_DOT, GLYPH_DOT, GLYPH_DOT, GLYPH_HAMBURGER, GLYPH_CC,
    };
    // Remote buttons: raw keycode → an app's package name or a RemoteButtons
    // action token. SparseArray fits the small, dense-int-key access pattern
    // with zero autoboxing on every key press.
    private final SparseArray<String> keyMap            = new SparseArray<>();
    /** Glass's home screen is resumed. The Home button service hands it the
     *  remote buttons it catches then (see {@link HomeOverridePlan#takesShortcut}). */
    static volatile boolean inFront;
    /** The resumed home screen, for {@link #runRemoteButtonInFront}. Main thread. */
    private static LauncherActivity front;
    /** The open "Add a button" screen, or null. */
    private RemoteCaptureView remoteCapture;
    /** Whether this is a TCL TV, whose own button codes have names
     *  ({@link RemoteButtons#tclName}). Read once, on first use. */
    private Boolean tclTv;

    // ── Hidden apps ──────────────────────────────────────────────────────
    // Set of packages the user has hidden from the home shelf. Read on
    // every loadApps() to filter the shelf list; written when an app is
    // hidden from its menu or unhidden in settings. Iteration order doesn't
    // matter — we never list this set directly; we only do contains() checks.
    private final ArraySet<String>      hiddenApps        = new ArraySet<>();
    /** User-owned local labels keyed by real package or synthetic TV-input identity. */
    private final ConcurrentHashMap<String, String> customNames = new ConcurrentHashMap<>();

    // Third toolbar icon (next to wifi) that opens the unified settings
    // panel — the v1.3.0 consolidation entry point. Held as a field so
    // focus-chain handlers and onDestroy can reach it.
    private View                        mapperBtnView     = null;

    /** The settings sheet, built the first time the gear is pressed. */
    private SettingsSheet               settingsSheet     = null;
    /** Layout settings changed while the sheet was open; the launcher is
     *  rebuilt once the sheet has finished closing. */
    private boolean                     settingsRecreatePending = false;
    /** Runs once the settings sheet has slid away, for actions that must not
     *  race its close (opening the app grid takes focus). */
    private Runnable                    afterSettingsSheetHidden = null;
    /** An app was unhidden from the Hidden apps page; the home row and grid
     *  are rebuilt once when that page closes. */
    private boolean                     hiddenAppsChanged = false;
    /** Change picture value to restore when the source goes back from
     *  Picture to Slideshow in the same session. */
    private int                         rememberedSlideshowChange = SLIDESHOW_DEFAULT_SEC;

    /** Prevents duplicate local-ADB operations while authorization or package
     *  commands are in flight. */
    private final AtomicBoolean         googleTvSetupRunning = new AtomicBoolean(false);
    private AlertDialog                 googleTvSetupDialog = null;
    private GoogleTvSetup.Status        googleTvSetupStatus = null;

    /** Single shared dim backdrop View added to {@link #root} in
     *  {@link #buildLayout}. The settings sheet and the Bluetooth panel
     *  share it via {@link #ensureOverlayBackdropVisible} /
     *  {@link #dismissOverlayBackdropIfIdle}, so the dim level stays
     *  constant across the entire modal flow. */
    private View                        overlayBackdrop = null;

    private String googleTvHomeStatusLabel() {
        if (googleTvSetupRunning.get()) return getString(R.string.google_tv_status_working);
        GoogleTvSetup.State state = googleTvSetupStatus == null
                ? GoogleTvSetup.State.NOT_CONFIGURED : googleTvSetupStatus.state;
        if (state == GoogleTvSetup.State.ACTIVE) return getString(R.string.google_tv_status_active);
        if (state == GoogleTvSetup.State.PARTIAL) return getString(R.string.google_tv_status_partial);
        return getString(R.string.google_tv_status_not_set);
    }

    /** Hides the selection ring whenever focus moves OUT of any shelf cell.
     *  Single source of truth for "ring should not be visible right now".
     *
     *  Transient-null tolerance: during a cyclic-wrap navigation the
     *  previously-focused cell is recycled (setVisibility(GONE)), which
     *  synchronously clears focus to null and re-fires this listener with
     *  newFocus == null. Hiding the ring on that intermediate event leaves
     *  a one-frame INVISIBLE window before the destination cell's focus
     *  event repositions and re-shows it — visible to the user as a "ring
     *  flickers off when wrapping at the end" glitch. We now skip the null
     *  transition entirely; the next real focus event (either back to a
     *  CellView, or out to a toolbar button) makes the correct decision. */
    private final ViewTreeObserver.OnGlobalFocusChangeListener globalFocusListener =
            (oldFocus, newFocus) -> {
                if (destroyed) return;
                if (newFocus == null) return; // transient — let the next focus event decide
                if (!(newFocus instanceof RecyclingShelfView.CellView)
                        && !(newFocus instanceof AppDrawer.DrawerCell)) {
                    RingView rv = ringView;
                    if (rv != null) rv.setVisibility(View.INVISIBLE);
                }
            };

    /** Refresh the visible clock the moment the device clock advances —
     *  user changed the time manually, crossed a timezone boundary
     *  (flight, train), or DST flipped. Without this receiver the clock
     *  could show the old time for up to 60 seconds (until the next
     *  minute-aligned tick fires). The receiver is registered ONLY while
     *  the launcher is in the foreground (registered in {@link #onResume},
     *  unregistered in {@link #onPause}) — it has no business waking the
     *  process when the user is somewhere else. */
    private final BroadcastReceiver timeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            if (destroyed) return;
            // ACTION_TIME_CHANGED also fires when the user flips Settings →
            // Date & time → "Use 24-hour format", not just on a manual
            // clock/timezone change. startClock() already re-detects this
            // on every onResume, but some TV boxes expose a quick-settings
            // overlay that can flip the toggle WITHOUT pausing the launcher
            // — re-checking here means that case is picked up immediately
            // too, instead of waiting for the next resume.
            boolean detected = DateFormat.is24HourFormat(ctx);
            if (detected != is24Hour) is24Hour = detected;
            // Reset the per-minute idempotency sentinel so the next paint
            // is unconditional, then paint and re-anchor the next tick to
            // the (possibly NEW) minute boundary. tickClock walks through
            // the no-op guard internally; calling it here also covers the
            // "minute boundary in the OLD timezone is 7 minutes off the
            // boundary in the NEW timezone" case where the next scheduled
            // tick would otherwise have fired at the wrong instant.
            //
            // The Calendar backing ClockFormatter captures a TimeZone
            // reference once at construction and never re-queries
            // TimeZone.getDefault() on its own -- only an explicit
            // setTimeZone() call picks up a real zone change (a different
            // Olson ID: the box moved, or a Google TV re-detected
            // location). Routine DST does NOT need this -- it's computed
            // dynamically off the same TimeZone object based on the date,
            // so an existing Calendar already handles a spring-forward /
            // fall-back correctly on its own. Without this call, the
            // reset()+repaint below still fired on a real timezone change
            // but rendered the wrong (old-zone) time.
            clockFmt.setTimeZone(java.util.TimeZone.getDefault());
            clockFmt.reset();
            long now = System.currentTimeMillis();
            tickClock(now);
            if (clockRunning) {
                uiHandler.removeCallbacks(clockTick);
                uiHandler.postDelayed(clockTick, ClockFormatter.nextMinuteDelay(now));
            }
        }
    };
    /** Tracks whether {@link #timeReceiver} is currently registered so the
     *  unregister call in {@link #onPause} is idempotent against the
     *  rare double-resume / double-pause sequences some TV ROMs emit
     *  during fast configuration transitions. */
    private boolean timeReceiverRegistered = false;

    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            String action = intent.getAction();
            // Invalidate per-package caches on REPLACED / CHANGED / REMOVED.
            // PACKAGE_REPLACED  — app upgrade; the icon may have changed.
            // PACKAGE_CHANGED   — components enabled/disabled etc; same.
            // PACKAGE_REMOVED   — uninstall; clean up the disk cache so
            //                     orphan icon files don't accumulate
            //                     (in-memory cache is invalidated for free
            //                     on the next loadApps reconcile).
            // PACKAGE_ADDED is intentionally absent — there's nothing to
            // invalidate (no entry yet); the loadApps reconcile picks up
            // the new package and warms the cache normally.
            if (Intent.ACTION_PACKAGE_REPLACED.equals(action)
                    || Intent.ACTION_PACKAGE_CHANGED.equals(action)
                    || Intent.ACTION_PACKAGE_REMOVED.equals(action)) {
                Uri data = intent.getData();
                if (data != null) {
                    // SSP is documented non-null for "package:" URIs but
                    // malformed broadcasts on stripped-down ROMs have been
                    // observed returning null. Guard before calling cache /
                    // inflight removers — those would NPE on a null key
                    // and bubble up through the BroadcastReceiver, which
                    // the system treats as a misbehaving receiver and may
                    // tear the launcher down.
                    String pkg = data.getSchemeSpecificPart();
                    if (pkg != null) {
                        if (iconCache != null) iconCache.remove(pkg);
                        iconInflight.remove(pkg);
                        // Mirror the invalidation to the banner tile so a
                        // replaced app's tile re-renders too (v1.5.0).
                        if (bannerCache != null) bannerCache.remove(pkg);
                        bannerInflight.remove(pkg);
                        // Flag for icon re-decode on the next reconcile.
                        // The disk delete below is queued on the write
                        // executor; the reconcile's preWarmIcon runs later
                        // so its tryRead misses and re-decodes the fresh icon.
                        pendingIconInvalidations.add(pkg);
                        // Mirror invalidation to the on-disk cache so a
                        // stale icon does not survive a package replace
                        // / uninstall. Best-effort delete on the write
                        // executor; the in-memory cache.remove above
                        // already prevents serving the stale bitmap, so
                        // a delete failure is bounded to one transient
                        // disk read of the stale bytes.
                        IconDiskCache dc = iconDiskCache;
                        if (dc != null) dc.delete(pkg);
                        // A custom icon is user data, not a disposable cache.
                        // Keep it through the REMOVED/ADDED pair emitted by an
                        // app upgrade, but remove it after a real uninstall so
                        // orphan images do not accumulate indefinitely.
                        if (Intent.ACTION_PACKAGE_REMOVED.equals(action)
                                && !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) {
                            CustomIconStore store = customIconStore;
                            if (store != null) store.delete(pkg);
                            if (customNames.remove(pkg) != null) saveCustomNames();
                        }
                    }
                }
            }
            pkgChangedWhilePaused = true;
            // v1.4.3 audit: skip the deferred reconcile while the
            // activity is paused. The {@link #pkgChangedWhilePaused}
            // flag set above triggers the same reconcile in the next
            // {@link #onResume}, so no broadcast is missed — but doing
            // the work now (while no human is looking) costs ~50–250 ms
            // of CPU per broadcast and pins the launcher process in
            // memory past the broadcast (the looper's pending message
            // holds a strong reference to the activity). On a TV ROM
            // that processes 5–10 background package updates per day,
            // this is several seconds of avoidable CPU + several MB of
            // avoidable memory pressure on the system's process LRU.
            // The trade-off is that the user-visible reconcile happens
            // on resume instead of pre-resume; the latency is amortised
            // against the resume animation and bounded by the existing
            // {@code appsLoading} guard.
            if (uiPaused) return;
            RecyclingShelfView s = shelf;
            if (s == null) return;
            s.removeCallbacks(pkgReloadRunnable);
            s.postDelayed(pkgReloadRunnable, 400);
        }
    };

    /** Pinned shortcuts change without a package broadcast (pinned from
     *  another app, unpinned here, disabled by their app), so they reload
     *  the app list through this. Same deferral as {@link #pkgReceiver}:
     *  while paused the reload waits for the next onResume. */
    private final LauncherApps.Callback shortcutCallback = new LauncherApps.Callback() {
        @Override public void onShortcutsChanged(String packageName,
                List<android.content.pm.ShortcutInfo> shortcuts, android.os.UserHandle user) {
            scheduleAppReload();
        }
        // Package changes already arrive through pkgReceiver.
        @Override public void onPackageRemoved(String packageName, android.os.UserHandle user) { }
        @Override public void onPackageAdded(String packageName, android.os.UserHandle user) { }
        @Override public void onPackageChanged(String packageName, android.os.UserHandle user) { }
        @Override public void onPackagesAvailable(String[] packageNames, android.os.UserHandle user,
                boolean replacing) { }
        @Override public void onPackagesUnavailable(String[] packageNames, android.os.UserHandle user,
                boolean replacing) { }
    };

    private void scheduleAppReload() {
        pkgChangedWhilePaused = true;
        if (uiPaused || destroyed) return;
        uiHandler.removeCallbacks(pkgReloadRunnable);
        uiHandler.postDelayed(pkgReloadRunnable, 400);
    }

    /** Remove row for a pinned shortcut: unpin it, then let the reconcile
     *  drop it and, like an uninstall, shrink the home row if it sat there. */
    private void removePinnedShortcut(AppInfo shortcut, boolean wasHome, int drawerRefocus) {
        if (!PinnedShortcuts.unpin(this, shortcut)) {
            showError(getString(R.string.toast_shortcut_not_removed, shortcut.label));
            return;
        }
        pendingUninstallPkg     = shortcut.packageName;
        pendingUninstallWasHome = wasHome;
        pendingDrawerRefocus    = drawerRefocus;
        scheduleAppReload();
    }

    /** Move a shortcut the user just pinned (see
     *  {@link PinnedShortcuts#pendingHomeIdentity}) to the end of the home
     *  row, or to the first grid slot when the row is full. Called after a
     *  reconcile replaced {@link #appList} and before the surfaces rebuild.
     *  No-op until a reconcile actually contains the shortcut. */
    private void placePendingShortcutOnHome() {
        String identity = PinnedShortcuts.pendingHomeIdentity;
        if (identity == null) return;
        AppInfo shortcut = appByPackage.get(identity);
        if (shortcut == null) return;
        PinnedShortcuts.pendingHomeIdentity = null;
        appList.remove(shortcut);
        int visible = countVisible(appList);
        resolveHomeCount(visible);   // homeCount may still be unresolved (-1)
        int homeSlots = splitHomeCount(visible);
        int insertAt = appList.size();
        for (int i = 0, seen = 0, n = appList.size(); i < n; i++) {
            if (hiddenApps.contains(appList.get(i).packageName)) continue;
            if (seen == homeSlots) { insertAt = i; break; }
            seen++;
        }
        appList.add(insertAt, shortcut);
        if (HomeDrawerModel.clampHomeCount(layoutColumns, homeSlots + 1, visible + 1) > homeSlots) {
            homeCount = homeSlots + 1;
            saveHomeCount();
        }
        saveOrder();
    }

    private void applyStoredOrder(List<AppInfo> apps) {
        String raw = prefs.getString(KEY_APP_ORDER, null);
        Map<String, Integer> rank = AppOrder.parse(raw);
        if (rank.isEmpty()) return;
        Collections.sort(apps, (a, b) -> {
            Integer ra = rank.get(a.packageName), rb = rank.get(b.packageName);
            if (ra != null && rb != null) return ra - rb;
            if (ra != null) return -1;
            if (rb != null) return  1;
            // Use the JDK's locale-independent case-insensitive comparator.
            // String.compareToIgnoreCase uses the default Locale and famously
            // mis-orders Turkish "I"/"i" vs ASCII letters — we don't want that
            // for an app launcher whose order should be deterministic across
            // locales.
            return String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label);
        });
    }

    private void saveOrder() {
        if (appList.isEmpty()) return;
        ArrayList<String> pkgs = new ArrayList<>(appList.size());
        for (int i = 0; i < appList.size(); i++) pkgs.add(appList.get(i).packageName);
        prefs.edit()
                .putString(KEY_APP_ORDER, AppOrder.serialize(pkgs)).apply();
        // Mirror the order into the AppListCache so the next cold start
        // renders the shelf in the user's just-saved arrangement instead
        // of the previous order. Without this nudge, the next cold start
        // would render in the OLD cached order for ~200 ms before the
        // PM-scan reconcile detects the order change and re-renders —
        // visible as a transient flicker after every reorder + reboot.
        // Best-effort write on a background thread. A shut-down executor
        // refuses it; the cache then converges on the next reconcile.
        final ArrayList<AppInfo> snapshot = new ArrayList<>(appList);
        final Context appCtx = getApplicationContext();
        try {
            appExecutor.execute(() -> AppListCache.writeFileFromAppInfo(appCtx, snapshot));
        } catch (java.util.concurrent.RejectedExecutionException ignored) { /* shut down */ }
    }

    /** Persist the home/drawer boundary. Cheap and synchronous — written only
     *  when the boundary actually moves (a drawer promote/demote, or the
     *  one-time migration default). See {@link #KEY_HOME_COUNT}. */
    private void saveHomeCount() {
        prefs.edit().putInt(KEY_HOME_COUNT, Math.max(0, homeCount)).apply();
    }

    /** Resolve {@link #homeCount} against the current visible-app count.
     *
     *  <p>First call with a non-empty list reads the persisted value or, when
     *  absent (the v1.5.0 upgrade), falls back to
     *  {@link HomeDrawerModel#defaultHomeCount(int)} — the first
     *  {@link HomeDrawerModel#COLS} of the
     *  user's EXISTING stored order — and writes it back so the migration
     *  default sticks. Later calls only re-clamp in memory (persisting a
     *  shrink, e.g. when the user hides enough apps that the home row no
     *  longer fits).
     *
     *  <p>Deliberately a no-op while {@code visibleCount == 0}: the cold-start
     *  cache pre-paint can momentarily see an empty list, and resolving to 0
     *  there would wrongly stick an empty home row before the authoritative
     *  PM scan ever runs. */
    private void resolveHomeCount(int visibleCount) {
        if (visibleCount <= 0) return;
        if (homeCount < 0) {
            int stored = prefs.getInt(KEY_HOME_COUNT, -1);
            homeCount = (stored < 0)
                    ? HomeDrawerModel.defaultHomeCount(layoutColumns, visibleCount)
                    : HomeDrawerModel.clampHomeCount(layoutColumns, stored, visibleCount);
            if (homeCount < 1) homeCount = 1;   // never strand an empty home row
            saveHomeCount();
        } else {
            int clamped = HomeDrawerModel.clampHomeCount(layoutColumns, homeCount, visibleCount);
            if (clamped < 1) clamped = 1;
            if (clamped != homeCount) { homeCount = clamped; saveHomeCount(); }
        }
    }

    /** The visible app list = {@link #appList} minus {@link #hiddenApps},
     *  preserving order. Returns {@link #appList} directly (no copy) when no
     *  apps are hidden; otherwise fills the reusable {@link #visibleScratch}.
     *  Callers must treat the result as read-only and short-lived — every
     *  {@code setApps} consumer snapshots it into its own {@code displayed}
     *  list, so the scratch never leaks across UI events. */
    private List<AppInfo> buildVisibleList() {
        if (hiddenApps.isEmpty()) return appList;
        ArrayList<AppInfo> v = visibleScratch;
        v.clear();
        v.ensureCapacity(appList.size());
        for (int i = 0, n = appList.size(); i < n; i++) {
            AppInfo a = appList.get(i);
            if (!hiddenApps.contains(a.packageName)) v.add(a);
        }
        return v;
    }

    /** Effective, clamped home-row size for the current visible count. Never
     *  negative; safe to use as a list bound. Enforces a floor of one home app
     *  whenever any app is visible so the home screen always has a cell to
     *  focus (and to press DOWN on to open the drawer) — an empty home row
     *  would otherwise strand the user with no way back into the drawer. */
    private int effectiveHomeCount(int visibleCount) {
        if (visibleCount <= 0) return 0;
        if (singleRow) return visibleCount;
        return splitHomeCount(visibleCount);
    }

    /** Home-row size of the row-and-grid layout, which single-row mode keeps
     *  so the split survives switching back. */
    private int splitHomeCount(int visibleCount) {
        if (visibleCount <= 0) return 0;
        return Math.max(1, HomeDrawerModel.clampHomeCount(layoutColumns, homeCount, visibleCount));
    }

    /** Feed the bottom home row the first {@code hc} visible apps (the shelf
     *  centres a short list and scrolls a long one — unchanged behaviour). */
    private void pushHomeRow(RecyclingShelfView s, List<AppInfo> visible, int hc) {
        if (s == null) return;
        // The single row holds every app, so a usage sort orders all of it,
        // by the usage it last took (rowUsage), never a newer read.
        s.usageSorted = rowUsageSorted();
        if (s.usageSorted) {
            s.setApps(AppUsage.singleRowOrder(visible, a -> a.packageName, rowUsage, allAppsSort));
            return;
        }
        if (hc >= visible.size()) s.setApps(visible);
        else                      s.setApps(visible.subList(0, hc));
    }

    /** Mirror a reordered <em>visible</em> list back into the master
     *  {@link #appList}, keeping every hidden app pinned at its original
     *  absolute slot. The non-hidden slots are refilled, in order, from
     *  {@code newVisible}; {@link #appByPackage} is rebuilt to match. Used by
     *  the drawer's Move mode (whose {@code displayed} list IS the visible
     *  list) so a 2-D reorder updates the persisted order without scrambling
     *  hidden-app placement — the same invariant the shelf's
     *  {@code swapWithNeighbour} maintains for single swaps. */
    private void rebuildAppListFromVisible(List<AppInfo> newVisible) {
        if (hiddenApps.isEmpty()) {
            if (newVisible != appList) { appList.clear(); appList.addAll(newVisible); }
        } else {
            int n = appList.size();
            AppInfo[] result = new AppInfo[n];
            boolean[] hiddenSlot = new boolean[n];
            for (int i = 0; i < n; i++) {
                AppInfo a = appList.get(i);
                if (hiddenApps.contains(a.packageName)) { hiddenSlot[i] = true; result[i] = a; }
            }
            int vi = 0;
            for (int i = 0; i < n; i++) {
                if (!hiddenSlot[i]) {
                    result[i] = (vi < newVisible.size()) ? newVisible.get(vi++) : appList.get(i);
                }
            }
            appList.clear();
            for (AppInfo a : result) appList.add(a);
        }
        appByPackage.clear();
        for (int i = 0, n = appList.size(); i < n; i++) {
            AppInfo a = appList.get(i);
            appByPackage.put(a.packageName, a);
        }
    }

    /** Root-relative center of the artwork in the bottom favorites row. */
    private float homeRowCenterYInRoot(RecyclingShelfView homeShelf) {
        FrameLayout r = root;
        if (homeShelf == null || r == null || !homeShelf.isAttachedToWindow()) {
            return Float.NaN;
        }
        homeShelf.getLocationOnScreen(ringCellLoc);
        if (!rootLocCached) {
            r.getLocationOnScreen(ringRootLoc);
            rootLocCached = true;
        }
        float artworkCenter = At4kHomeLayout.centeredTop(plateHpx, bannerHpx)
                + bannerHpx / 2f;
        return ringCellLoc[1] - ringRootLoc[1] + artworkCenter;
    }

    /** Open the pull-down app drawer, mirroring the current order / home
     *  boundary and landing focus on the same app the user was on in the home
     *  row. No-op if the drawer is already open or there are no apps. */
    private void openDrawer() {
        openDrawer(-1, null);
    }

    /** Hand an in-progress home-row Move over to the drawer: commit the
     *  shelf's order, open the drawer focused on the same app, and continue
     *  the move there with one DOWN step, which drops it into the grid. */
    private void continueMoveInDrawer() {
        RecyclingShelfView s = shelf; AppDrawer d = drawer;
        if (singleRow || s == null || d == null || !s.reorderMode) return;
        // The grid is in a usage order, where Move is off: the app stays in
        // the home row, and a message says why.
        if (allAppsUsageSorted()) {
            showToast(getString(R.string.toast_move_needs_custom));
            return;
        }
        int idx = s.dragIndex;
        final AppInfo app = (idx >= 0 && idx < s.displayed.size()) ? s.displayed.get(idx) : null;
        s.exitReorderMode(true);
        if (app == null) return;
        openDrawer(idx, () -> d.startMove(app, KeyEvent.KEYCODE_DPAD_DOWN));
    }

    /** {@code focusIdx >= 0} focuses that drawer index instead of the cell
     *  under the home favourite; {@code onOpened} runs once the drawer is
     *  laid out and focused. */
    private void openDrawer(int focusIdx, Runnable onOpened) {
        AppDrawer d = drawer; RecyclingShelfView s = shelf;
        if (singleRow || d == null || s == null) return;
        if (d.getVisibility() == View.VISIBLE) return;
        List<AppInfo> visible = buildVisibleList();
        if (visible.isEmpty()) return;
        resetHomeAlpha();   // clear any leftover alpha from an interrupted close-fade
        resolveHomeCount(visible.size());
        int hc = effectiveHomeCount(visible.size());
        d.setApps(allAppsOrder(visible, hc, usage), hc, usage);
        // The drawer's row 0 IS the home favourites row, so the focused home
        // cell maps 1:1 to a drawer index. Pressing DOWN drops the selector
        // into the drawer ONE ROW BELOW the favourite the user was on — the
        // app sitting directly under it (navDown). When the home row is the
        // only row (few apps), navDown returns the same index so focus simply
        // stays on the favourite. Clamp the home index defensively.
        int homeIdx = Math.min(Math.max(0, s.focusedIndex), Math.max(0, hc - 1));
        int focus = focusIdx >= 0
                ? Math.min(focusIdx, visible.size() - 1)
                : HomeDrawerModel.navDown(layoutColumns, homeIdx, visible.size(), hc);
        final float homeRowCenterY = homeRowCenterYInRoot(s);
        // Hide the home shelf while the drawer covers the screen so we never
        // draw both grids at once (the drawer's row 0 already mirrors the home
        // row). INVISIBLE (not GONE) avoids a relayout on open/close.
        s.setVisibility(View.INVISIBLE);
        setHomeChromeVisible(false);
        // Modern TVs blur immediately in hardware. API 26-30 waits one
        // wallpaper-only frame for the tiny PixelCopy blur preview, avoiding
        // the old dark-only fallback without ever blurring app cards.
        prepareLegacyDrawerBlur(() -> {
            if (!destroyed && d.getVisibility() != View.VISIBLE) {
                d.open(focus, homeRowCenterY, onOpened);
            }
        });
    }

    /** Close the drawer, re-derive the home row from the (possibly changed)
     *  order / home boundary, and return focus to the home favourites screen.
     *  Focus lands on the drawer's focused app when it is a home app,
     *  otherwise the nearest home app; when the home row is empty it falls
     *  back to the toolbar so focus is never lost. */
    private void closeDrawer() {
        closeDrawer(null);
    }

    /** Close the drawer and optionally continue only after its fade is gone.
     *  The callback keeps idle mode from leaving the drawer visible while the
     *  Home shelf is hidden underneath it. */
    private void closeDrawer(Runnable afterClose) {
        AppDrawer d = drawer;
        // Leaving the drawer cancels any pending post-uninstall refocus / home
        // shrink so they can't apply to a later, unrelated reconcile.
        pendingDrawerRefocus = -1;
        pendingUninstallPkg  = null;
        if (d == null || d.getVisibility() != View.VISIBLE) return;
        if (d.closing) return;   // a close is already animating — ignore re-triggers (held DPAD-UP)
        final int drawerFocus = d.focusedIndex;
        if (d.reorderMode) d.exitReorderMode(false);
        // Clear the wallpaper blur NOW (not in the close end-callback). If we
        // waited until the slide finished, the translucent veil would fade to
        // zero while the GPU blur was still applied, briefly revealing the bare
        // blurred wallpaper before it snapped sharp — the "second blur" flash.
        // Clearing it up front means the veil fades over an already-sharp
        // wallpaper, and it drops the blur a few frames earlier (cheaper).
        applyDrawerBlur(false);

        // Resolve the destination before starting the fade so close() can
        // reassert it after the drawer becomes GONE. We still restore focus
        // immediately for the cross-fade; the completion callback closes the
        // framework race where a still-visible drawer can reclaim that focus.
        RecyclingShelfView s2 = shelf;
        if (s2 == null || destroyed) {
            d.close(Float.NaN, afterClose);
            return;
        }
        final List<AppInfo> visibleSnapshot = new ArrayList<>(buildVisibleList());
        resolveHomeCount(visibleSnapshot.size());
        final int hc = effectiveHomeCount(visibleSnapshot.size());
        setHomeChromeVisible(true);             // restore toolbar + clock
        s2.setVisibility(View.VISIBLE);         // restore the home shelf hidden on open
        if (hc <= 0 || visibleSnapshot.isEmpty()) {
            d.close(Float.NaN, () -> {
                if (destroyed) return;
                View nb = mapperBtnView;   // H1B: the gear is the only button
                if (nb != null) nb.requestFocus();
                if (afterClose != null) afterClose.run();
            });
            pushHomeRow(s2, visibleSnapshot, hc);   // clears the shelf
            RingView rv = ringView; if (rv != null) rv.setVisibility(View.INVISIBLE);
            View nb = mapperBtnView; if (nb != null) nb.requestFocus();
            return;
        }
        // Land focus on the drawer's app when it is a home app, else the
        // nearest home app. Seed focusedIndex so the shelf's setApps posts
        // its focus request onto the right cell.
        final int homeIdx = (drawerFocus >= 0 && drawerFocus < hc)
                ? drawerFocus : Math.max(0, hc - 1);
        final float homeRowCenterY = homeRowCenterYInRoot(s2);
        d.close(homeRowCenterY, () -> {
            if (!destroyed && shelf == s2) {
                s2.requestFocusOnIndex(homeIdx, true);
            }
            if (afterClose != null) afterClose.run();
        });
        s2.focusedIndex = homeIdx;
        s2.snapNextFocus = true;   // calm, no focus-bounce on return
        // Cross-fade the home surface in as the drawer slides down — mirrors
        // the open animation so the return reads as one smooth motion instead
        // of an instant pop. Set alpha to 0 BEFORE pushHomeRow binds + paints
        // the cells, then animate to opaque over the same window as the
        // drawer's downward fade.
        beginHomeFadeIn();
        pushHomeRow(s2, visibleSnapshot, hc);
    }

    /** Fade the home surface (shelf, clock, selection ring) from transparent
     *  to opaque over {@link #DRAWER_ANIM_MS}, concurrently with the drawer's
     *  downward fade in {@link #closeDrawer}. The small corner toolbar pills
     *  are left to their own idle alpha (they reappear at the screen edge
     *  where an instant restore isn't perceptible); fading the central
     *  content is what removes the "snap". Cheap — a handful of alpha tweens.
     *
     *  The shelf fades WITHOUT a hardware layer. A withLayer() fade flattens
     *  the shelf to a GPU texture sized to the shelf's bounds — but the shelf
     *  is only one cell tall (its height == cellHpx) and the focused tile is
     *  scaled to FOCUS_SCALE, so its banner overflows the shelf's top edge by
     *  ~3 %. The layer clipped that overflow, leaving a thin slice shaved off
     *  the top of the selected icon for the whole return fade. The shelf has
     *  clipChildren=false, so fading without a layer lets the scaled tile draw
     *  past the shelf bounds (into the root) un-clipped. The home row is a
     *  single row of non-overlapping tiles, so a per-child alpha fade is
     *  visually identical to a layered one — and marginally cheaper (no layer
     *  alloc / save-restore). */
    private void beginHomeFadeIn() {
        fadeViewIn(shelf);
        if (showClock) fadeViewIn(clockView);
        fadeViewIn(statusCapsule);   // H1B: shown in every clock mode
        fadeViewIn(ringView);
        // Toolbar pills fade in to their dim idle alpha (0.6 — the rest value
        // their own focus listeners use), so an unfocused pill lands correctly
        // and the corner cluster no longer pops while the centre cross-fades.
        fadeViewIn(btBtn, 0.6f);
        fadeViewIn(netBtn, 0.6f);
        fadeViewIn(mapperBtnView, GEAR_IDLE_ALPHA);
    }

    private void fadeViewIn(View v) {
        fadeViewIn(v, 1f);
    }

    private void fadeViewIn(View v, float to) {
        if (v == null) return;
        v.animate().cancel();
        v.setAlpha(0f);
        v.animate()
                .alpha(to).setDuration(DRAWER_ANIM_MS).setInterpolator(SCROLL_EASE)
                .start();
    }

    /** Snap the home surface (shelf, clock, ring, toolbar pills) back to its
     *  resting opacity and cancel any in-flight fade. Guards against an
     *  interrupted close-fade — the drawer reopened, or an app launched,
     *  mid-fade — leaving any of them stuck semi-transparent. Pills reset to
     *  their dim idle alpha (0.6); the others to fully opaque. Cheap; called
     *  on drawer-open and on the resume-time drawer teardown. */
    private void resetHomeAlpha() {
        RecyclingShelfView s = shelf; if (s != null) { s.animate().cancel(); s.setAlpha(1f); }
        TextView cv = clockView;      if (cv != null) { cv.animate().cancel(); cv.setAlpha(1f); }
        View sc = statusCapsule;      if (sc != null) { sc.animate().cancel(); sc.setAlpha(1f); }
        RingView rv = ringView;       if (rv != null) { rv.animate().cancel(); rv.setAlpha(1f); }
        View bb = btBtn;              if (bb != null) { bb.animate().cancel(); bb.setAlpha(0.6f); }
        View nb = netBtn;             if (nb != null) { nb.animate().cancel(); nb.setAlpha(0.6f); }
        View mb = mapperBtnView;      if (mb != null) { mb.animate().cancel(); mb.setAlpha(GEAR_IDLE_ALPHA); }
    }

    /** Duplicate only drawable state; Bitmap pixels remain shared in GPU memory. */
    private Drawable drawerBlurDrawable() {
        Drawable source = wallpaperFront != null ? wallpaperFront.getDrawable() : null;
        Drawable.ConstantState state = source != null ? source.getConstantState() : null;
        return state != null ? state.newDrawable(getResources()) : null;
    }

    /** Apply the grid wallpaper effect, crossfading only cached/rendered pixels. */
    private void applyDrawerBlur(boolean on) {
        applyDrawerBlur(on, true);
    }

    /**
     * @param animate false for lifecycle restoration where no transition can
     *                be observed (pause/resume/force-hide).
     */
    private void applyDrawerBlur(boolean on, boolean animate) {
        ImageView layer = drawerBlurLayer;
        if (layer == null) return;
        if (systemWallpaper) on = false;   // nothing of ours to blur
        final int generation = ++drawerBlurTransitionGeneration;
        layer.animate().cancel();
        layer.animate().setUpdateListener(null);

        if (GlassPath.liveBlur()) {
            if (!animate) {
                setWallpaperRenderBlur(on);
                layer.setVisibility(View.GONE);
                layer.setAlpha(0f);
                layer.setImageDrawable(null);
                return;
            }

            if (on) {
                setWallpaperRenderBlur(false);
                Drawable source = drawerBlurDrawable();
                if (source == null) {
                    setWallpaperRenderBlur(true);
                    return;
                }
                // The drawable (usually one HARDWARE Bitmap) is shared, not
                // copied. The extra full-screen draw exists for 220 ms only.
                layer.setImageDrawable(source);
                layer.setAlpha(0f);
                layer.setVisibility(View.VISIBLE);
                layer.animate().alpha(1f)
                        .setDuration(DRAWER_ANIM_MS).setInterpolator(SCROLL_EASE)
                        .withEndAction(() -> {
                            if (generation != drawerBlurTransitionGeneration
                                    || destroyed) return;
                            // Return to the original one-layer steady state.
                            setWallpaperRenderBlur(true);
                            layer.setVisibility(View.GONE);
                            layer.setAlpha(0f);
                            layer.setImageDrawable(null);
                        }).start();
            } else {
                if (layer.getVisibility() != View.VISIBLE) {
                    Drawable source = drawerBlurDrawable();
                    if (source == null) {
                        setWallpaperRenderBlur(false);
                        return;
                    }
                    layer.setImageDrawable(source);
                    layer.setAlpha(1f);
                    layer.setVisibility(View.VISIBLE);
                }
                // Reveal the already-sharp wallpaper underneath the temporary
                // blurred copy. No blur radius is recalculated per frame.
                setWallpaperRenderBlur(false);
                layer.animate().alpha(0f)
                        .setDuration(DRAWER_ANIM_MS).setInterpolator(SCROLL_EASE)
                        .withEndAction(() -> {
                            if (generation != drawerBlurTransitionGeneration
                                    || destroyed) return;
                            layer.setVisibility(View.GONE);
                            layer.setAlpha(0f);
                            layer.setImageDrawable(null);
                        }).start();
            }
            return;
        }

        if (on && legacyGridBlurBitmap != null) {
            layer.setImageBitmap(legacyGridBlurBitmap);
            layer.setVisibility(View.VISIBLE);
            if (drawer != null) drawer.invalidate();   // plate fill reads this bitmap
            if (animate) {
                layer.setAlpha(0f);
                layer.animate().alpha(1f)
                        .setDuration(DRAWER_ANIM_MS).setInterpolator(SCROLL_EASE)
                        .start();
            } else {
                layer.setAlpha(1f);
            }
        } else if (!on) {
            if (!animate || layer.getVisibility() != View.VISIBLE) {
                layer.setVisibility(View.GONE);
                layer.setAlpha(0f);
                layer.setImageDrawable(null);
                return;
            }
            layer.animate().alpha(0f)
                    .setDuration(DRAWER_ANIM_MS).setInterpolator(SCROLL_EASE)
                    .withEndAction(() -> {
                        if (generation != drawerBlurTransitionGeneration
                                || destroyed) return;
                        layer.setVisibility(View.GONE);
                        layer.setImageDrawable(null);
                    }).start();
        }
    }

    private void setWallpaperRenderBlur(boolean on) {
        // The SDK check is implied by liveBlur(); spelled out for lint.
        if (!GlassPath.liveBlur()
                || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return;
        RenderEffect effect = null;
        if (on) {
            float radius = dp(24);
            effect = RenderEffect.createColorFilterEffect(
                    LiquidGlass.filter(LiquidGlass.gridMatrix()),
                    RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
        }
        if (wallpaperFront != null) wallpaperFront.setRenderEffect(effect);
        if (wallpaperBack != null) wallpaperBack.setRenderEffect(effect);
    }

    /** Capture wallpaper-only content after home chrome has been hidden, blur
     *  a tiny preview, then reveal the legacy grid. PixelCopy keeps hardware
     *  wallpaper bitmaps readable without a full-resolution CPU copy. The
     *  capture is optional: a bounded watchdog continues without blur when a
     *  legacy compositor never delivers its frame or callback. */
    private void prepareLegacyDrawerBlur(Runnable after) {
        if (systemWallpaper) {
            after.run();
            return;
        }
        if (GlassPath.liveBlur()) {
            applyDrawerBlur(true);
            after.run();
            return;
        }
        if (legacyGridBlurCapturePending) return;
        if (!legacyGridBlurDirty && legacyGridBlurBitmap != null) {
            applyDrawerBlur(true);
            after.run();
            return;
        }

        final ImageView layer = drawerBlurLayer;
        final FrameLayout content = root;
        if (layer == null || content == null || screenW <= 0 || screenH <= 0) {
            after.run();
            return;
        }
        legacyGridBlurCapturePending = true;
        final int captureGeneration = ++legacyGridBlurCaptureGeneration;
        // Opened from Control Center, the shared 0.70x dim is still fading
        // out (140 ms) when this capture runs, and the copy would keep it
        // under the whole grid (grid-check). Nothing modal is open now, so
        // end that fade before the wallpaper-only frame is copied.
        View dim = overlayBackdrop;
        if (dim != null && !anyOverlayLogicallyOpen()) {
            dim.animate().cancel();
            dim.setAlpha(0f);
            dim.setVisibility(View.GONE);
        }
        final boolean[] continued = {false};
        final Runnable continueOnce = () -> {
            if (continued[0] || destroyed) return;
            continued[0] = true;
            after.run();
        };
        uiHandler.postDelayed(() -> {
            if (destroyed
                    || captureGeneration != legacyGridBlurCaptureGeneration
                    || !legacyGridBlurCapturePending) {
                return;
            }
            legacyGridBlurCapturePending = false;
            legacyGridBlurCaptureGeneration++;
            continueOnce.run();
        }, LEGACY_BLUR_CAPTURE_TIMEOUT_MS);
        layer.setVisibility(View.GONE);
        // postOnAnimation runs before traversal. Nesting once allows the first
        // traversal to commit the hidden shelf/chrome, then PixelCopy samples
        // that wallpaper-only frame on the following animation boundary.
        content.postOnAnimation(() -> content.postOnAnimation(() -> {
            if (destroyed
                    || captureGeneration != legacyGridBlurCaptureGeneration
                    || !legacyGridBlurCapturePending) {
                return;
            }
            int previewW = Math.max(120, screenW / 12);
            int previewH = Math.max(68, screenH / 12);
            Bitmap preview;
            try {
                preview = Bitmap.createBitmap(previewW, previewH,
                        Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError error) {
                legacyGridBlurCapturePending = false;
                continueOnce.run();
                return;
            }
            try {
                PixelCopy.request(getWindow(), new Rect(0, 0, screenW, screenH),
                        preview, result -> {
                            if (captureGeneration != legacyGridBlurCaptureGeneration) {
                                preview.recycle();
                                return;
                            }
                            legacyGridBlurCapturePending = false;
                            if (destroyed) {
                                preview.recycle();
                                return;
                            }
                            if (result == PixelCopy.SUCCESS) {
                                // tvOS grid sigma 50-60 px (references/grid
                                // section 2): box r3 x 7 on the 1/12 copy is
                                // sigma 5.3 of its own = about 63 screen px
                                // nominal; fitted on the frames it reads
                                // about 50-60 (the copy itself is aliased).
                                LegacyGridBlur.apply(preview,
                                        GRID_BLUR_BOX_RADIUS, GRID_BLUR_PASSES);
                                applyGridBackdrop(preview);
                                Bitmap old = legacyGridBlurBitmap;
                                legacyGridBlurBitmap = preview;
                                legacyGridBlurDirty = false;
                                if (old != null && old != preview && !old.isRecycled()) {
                                    old.recycle();
                                }
                                applyDrawerBlur(true);
                            } else {
                                preview.recycle();
                            }
                            continueOnce.run();
                        }, uiHandler);
            } catch (RuntimeException error) {
                legacyGridBlurCapturePending = false;
                preview.recycle();
                continueOnce.run();
            }
        }));
    }

    static final int GRID_BLUR_BOX_RADIUS = 3;
    static final int GRID_BLUR_PASSES = 7;

    /** All apps backdrop, tvOS's grid material (references/grid section 2:
     *  gain 0.67, saturation x2, +87). No text-safe darkening: the focused
     *  label brings its own scrim. */
    private void applyGridBackdrop(Bitmap blurred) {
        ImageView layer = drawerBlurLayer;
        if (layer == null || blurred == null || blurred.isRecycled()) return;
        int w = blurred.getWidth(), h = blurred.getHeight();
        int[] px = new int[w * h];
        blurred.getPixels(px, 0, w, 0, 0, w, h);
        TvGlass.bakeGridBackdrop(px, px.length);
        blurred.setPixels(px, 0, w, 0, 0, w, h);
        // The material is in the pixels now; no second color pass.
        layer.setColorFilter(null);
    }

    /** The All apps backdrop as drawn on the API 26-30 path (the plate fill
     *  reads it), or null where there is none. */
    Bitmap gridBackdropBitmap() {
        Bitmap bg = legacyGridBlurBitmap;
        if (GlassPath.liveBlur() || systemWallpaper || bg == null || bg.isRecycled()) return null;
        return bg;
    }

    /** Hide / restore the home "chrome" (toolbar pills + clock) while the
     *  drawer is open. The drawer surface is translucent, so leaving the
     *  sharp toolbar/clock behind it would ghost through the frost. The home
     *  shelf is hidden separately (it owns focus-restore logic). */
    private void setHomeChromeVisible(boolean visible) {
        View bb = btBtn;         if (bb != null) bb.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        View nb = netBtn;        if (nb != null) nb.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        View mb = mapperBtnView; if (mb != null) mb.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        WallpaperBlurView blur = favoritesBlurLayer;
        if (blur != null) blur.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        TextView cv = clockView;
        if (cv != null) cv.setVisibility(visible ? (showClock ? View.VISIBLE : View.GONE) : View.INVISIBLE);
        homeChromeShown = visible;
        FrameLayout capsule = statusCapsule;
        if (capsule != null) {   // H1B: shown in every clock mode
            capsule.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        }
    }

    /** Launch the system uninstall flow for {@code app}. Shared by the drawer
     *  cell's reorder menu; the shelf cell keeps its own copy (which also
     *  manages its reorder teardown). Mirrors the shelf's ACTION_DELETE →
     *  ACTION_UNINSTALL_PACKAGE fallback chain. */
    private boolean doUninstall(AppInfo app) {
        if (app == null || app.isSynthetic()) return false;   // inputs/shortcuts aren't packages
        Uri pkgUri = Uri.fromParts("package", app.packageName, null);
        Intent primary = new Intent(Intent.ACTION_DELETE, pkgUri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (tryStartActivityResolved(primary)) return true;
        @SuppressWarnings("deprecation")
        Intent fallback = new Intent(Intent.ACTION_UNINSTALL_PACKAGE, pkgUri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (tryStartActivityResolved(fallback)) return true;
        showError(getString(R.string.toast_cannot_uninstall, app.label));
        return false;
    }

    /** Open the system "App info" page for {@code app}. Shared by the drawer
     *  cell's reorder menu. Returns whether the system screen was launched. */
    private boolean doAppInfo(AppInfo app) {
        if (app == null || app.isSynthetic()) return false;   // inputs/shortcuts have no App-info page
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", app.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (tryStartActivityResolved(i)) return true;
        showError(getString(R.string.toast_no_app_info));
        return false;
    }

    /** Hide {@code app} from the home shelf and drawer. The app stays
     *  installed and remains available for remote-key shortcuts and in the
     *  Hidden apps settings page (OK opens it, holding OK unhides it). Invoked from the
     *  long-press context menu's "Hide" row on either surface.
     *
     *  <p>Re-filters both grids immediately (single {@link #applyShelfApps}
     *  pass) and keeps D-pad focus on a valid cell: when hiding from the open
     *  drawer the drawer stays open and refocuses near the removed slot; when
     *  hiding from the home shelf focus lands on a remaining home cell (or the
     *  toolbar if the home row is now empty).
     *
     *  @param fromDrawer true if invoked from the drawer (keep it open),
     *                    false if from the home shelf.
     *  @param focusHint  the index the hidden app occupied, used to choose a
     *                    sensible neighbouring cell to refocus. */
    private void hideApp(AppInfo app, boolean fromDrawer, int focusHint) {
        if (app == null) return;
        // Was the hidden app sitting in the home row? Capture BEFORE mutating
        // the hidden set (focusHint is the app's index on its surface: a shelf
        // index is always a home slot; a drawer index is a home slot when it's
        // below the home boundary).
        int oldHc = splitHomeCount(countVisible(appList));
        boolean wasHome = focusHint >= 0 && focusHint < oldHc;
        if (!hiddenApps.add(app.packageName)) return;   // already hidden — no-op
        saveHiddenApps();
        // Shrink the home row by one when a home favourite is hidden, so its
        // slot simply disappears instead of the first drawer app being pulled
        // up to keep the row at its old size. (Drawer apps don't affect it.)
        if (wasHome && homeCount > 1) { homeCount--; saveHomeCount(); }
        RecyclingShelfView s = shelf;
        if (s == null) return;
        applyShelfApps(s);   // rebuilds the home row AND drawer.setApps, both minus hidden
        AppDrawer d = drawer;
        if (fromDrawer && d != null && d.getVisibility() == View.VISIBLE) {
            // applyShelfApps -> drawer.setApps() already posts its own focus
            // request to the drawer's clamped index. Post ours AFTER it (same
            // view queue, enqueued later → runs later → wins) so the selector
            // lands on the slot the hidden app vacated instead of being pulled
            // to the last cell by setApps' stale post.
            final AppDrawer fd = d;
            final int hint = focusHint;
            fd.post(() -> {
                if (fd.getVisibility() != View.VISIBLE) return;
                int n = countVisible(appList);
                if (n > 0) fd.requestFocusOnIndex(Math.max(0, Math.min(hint, n - 1)), true);
            });
        } else {
            int last = s.lastIndex();
            if (last < 0) { View nb = mapperBtnView; if (nb != null) nb.requestFocus(); }
            else          s.requestFocusOnIndex(Math.max(0, Math.min(focusHint, last)), true);
        }
    }

    /** Start {@code intent} only if some activity resolves it. Returns whether
     *  the launch was attempted. Defensive against stripped TV ROMs that lack
     *  a Settings/uninstaller activity. */
    private boolean tryStartActivityResolved(Intent intent) {
        try {
            if (intent.resolveActivity(pm) == null) return false;
            startActivity(intent);
            return true;
        } catch (Exception ignored) { return false; }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        InterFonts.init(this);   // before any view or paint takes a typeface
        // Install the zero-dependency crash sink BEFORE we do anything
        // else that could fault. From this point on any uncaught throwable
        // on any thread gets timestamped and appended to
        // <internalFiles>/crash.log so a remote user can pull a real
        // trace (no Crashlytics / Sentry / etc. — see CrashLogger javadoc).
        CrashLogger.install(this);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        appliedConfig = new Configuration(getResources().getConfiguration());
        DisplayMetrics dm = getResources().getDisplayMetrics();
        density = dm.density; screenW = dm.widthPixels; screenH = dm.heightPixels;
        TvGlassRim.backdrop = rimBackdrop;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        loadLayoutOptions();
        computeTileDims();
        pm = getPackageManager();
        initCaches();
        // User-preference-driven state must be loaded BEFORE the shelf is
        // populated. The v1.4.0 cold-start cache pre-paint inside
        // {@link #loadApps()} calls {@link #applyShelfApps(RecyclingShelfView)}
        // synchronously on this thread, and applyShelfApps reads
        // {@link #hiddenApps} to filter the shelf list. Loading
        // hidden-apps and the keymap AFTER loadApps left the cache pre-
        // paint reading an empty {@code hiddenApps} set, so the shelf
        // rendered every installed app on cold start until either:
        //   • the background PM scan reconciled with {@code changed = true}
        //     (rare — only fires when the cache disagrees with PM), OR
        //   • the user unhid an app in settings, which re-applies the
        //     filtered list to the shelf.
        // The visible symptom: every force-stop / cold-start showed all
        // apps including hidden ones until the user round-tripped the
        // hide manager. Loading hiddenApps and the keymap synchronously
        // BEFORE loadApps closes the window: the very first
        // applyShelfApps call sees the correct hiddenApps set, and the
        // shelf paints with the right filter from frame zero.
        loadKeyMap();
        loadHiddenApps();
        if (systemWallpaper) applySystemWallpaperWindow(true);
        setContentView(buildLayout());
        hideSystemUI();
        loadWallpaper();
        loadApps();
        registerPkgReceiver();
        // The hold-Home panel (drawn by HomeButtonService over other apps)
        // reads the favorites and their artwork from here.
        HoldHomePanel.setSource(this);
        handlePanelRequest(getIntent());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Predictive-back routes BACK gestures here INSTEAD of through
            // dispatchKeyEvent / onBackPressed on supported devices. The
            // callback must mirror the legacy back-priority chain so the
            // user-visible behaviour stays identical regardless of which
            // delivery path the platform chose.
            backInvokedCallback = () -> {
                // 1. Settings sheet open → back one page, or close it.
                SettingsSheet sheet = settingsSheet;
                if (sheet != null && sheet.isShowing()) {
                    sheet.back();
                    return;
                }
                // 2. Context menu / reorder mode open → exit it. The context
                //    menu lives inside reorder mode in this design, so a
                //    single exitReorderMode call hides both.
                RecyclingShelfView s = shelf;
                if (s != null && s.reorderMode) { s.exitReorderMode(false); return; }
                // 3. App drawer open → exit its Move mode, else close it.
                //    Lower priority than the overlays (which can sit on top
                //    of the home screen) but it owns BACK whenever it is
                //    visible. Mirrors the legacy key-event path handled by
                //    the drawer cell's KEYCODE_BACK case.
                AppDrawer dr = drawer;
                if (dr != null && dr.getVisibility() == View.VISIBLE) {
                    if (dr.reorderMode) dr.exitReorderMode(false);
                    else                closeDrawer();
                    return;
                }
                // 4. Otherwise no-op: the launcher is HOME — back from the
                //    home screen should stay home.
            };
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    backInvokedCallback);
        }
    }

    /** Pending saved scroll index — applied as soon as appList is populated.
     *  Kept as field so the cold-start path (where appList is empty in onResume)
     *  doesn't silently drop the user's last-focused position. */
    private int pendingScrollIdx = -1;

    @Override
    protected void onResume() {
        super.onResume();
        inFront = true;
        front = this;
        // The service catches assigned remote buttons over Glass too.
        HomeButtonService.onGlassFrontChanged();
        // Mark resumed BEFORE any of the receiver-touching helpers below
        // so a package broadcast that fires during the resume transition
        // sees us as resumed and schedules its reconcile normally instead
        // of falling into the paused-skip path. See {@link #uiPaused}
        // for the full rationale.
        uiPaused = false;
        hideSystemUI();
        startClock();
        registerTimeReceiver();
        registerNetworkCallback();   // live net-type (wifi/ethernet) for netBtn
        refreshNetState();           // pick up any change while we were away
        registerBtReceiver();        // live BT-state for the btBtn glyph
        refreshBtState();            // pick up any change while we were away
        // Wallpaper slideshow: resume the foreground rotation timer, and (once
        // per process) roll to a new image in "each restart" mode. Both are
        // no-ops when slideshow is off / no folder is set. Done after the
        // instant snapshot has already painted, so cold start stays instant.
        restartSlideshowTimer();
        slideshowRestartAdvanceOnce();
        scheduleIdleHide();
        // Coming back from another app is when usage changed. The single row
        // may take the new read until the first key press.
        keyPressedSinceFront = false;
        rowLaunchedPkg = null;
        refreshUsage();
        // A shortcut pinned while we were paused: reload even if its
        // shortcut-changed callback never arrived.
        if (PinnedShortcuts.pendingHomeIdentity != null) pkgChangedWhilePaused = true;
        if (pkgChangedWhilePaused) { pkgChangedWhilePaused = false; loadApps(); }
        rescanIfStale();
        // v1.5.x: finish the drawer teardown deferred from onPause (see
        // drawerWasOpenAtPause). Done here, not in onPause, so the app-launch
        // transition animates from the drawer instead of a flashed home
        // screen. forceHide also clears the wallpaper blur and restores the
        // toolbar/clock chrome.
        boolean drawerKeptOpen = false;
        if (drawerWasOpenAtPause) {
            drawerWasOpenAtPause = false;
            AppDrawer d2 = drawer;
            if (keepDrawerOpenOnResume && d2 != null && d2.getVisibility() == View.VISIBLE) {
                // Uninstall / App-info was launched from the drawer — keep the
                // drawer open on return (mirrors Hide). Snap it to its resting
                // open state (a close/open tween may have been cancelled mid-
                // flight at pause), re-assert the frosted backdrop, and land
                // focus back on the slot the acted-on app occupied. The
                // package-removed reconcile refreshes the list in place.
                keepDrawerOpenOnResume = false;
                drawerKeptOpen = true;
                d2.animate().cancel();
                d2.setAlpha(1f);
                d2.setTranslationY(0f);
                applyDrawerBlur(true, false);
                setHomeChromeVisible(false);
                RecyclingShelfView sh = shelf;
                if (sh != null) sh.setVisibility(View.INVISIBLE);
                final AppDrawer fd = d2;
                final int hint = pendingDrawerFocusIdx;
                fd.post(() -> {
                    if (fd.getVisibility() != View.VISIBLE) return;
                    int n = countVisible(appList);
                    if (n > 0) fd.requestFocusOnIndex(Math.max(0, Math.min(hint, n - 1)), true);
                });
            } else {
                keepDrawerOpenOnResume = false;
                pendingDrawerRefocus = -1;
                pendingUninstallPkg  = null;
                if (d2 != null) d2.forceHide();
                RecyclingShelfView sh = shelf;
                if (sh != null) {
                    resetHomeAlpha();   // app may have launched mid close-fade — clear leftover alpha
                    sh.setVisibility(View.VISIBLE);
                    List<AppInfo> vis = buildVisibleList();
                    pushHomeRow(sh, vis, effectiveHomeCount(vis.size()));
                }
            }
        }
        // Defensive: the flag is consumed inside the block above whenever the
        // drawer was open at pause (the only way it gets set). Clear it
        // unconditionally so an unpaired set (e.g. the rare ROM where the
        // system dialog never actually paused us) can never carry into a
        // later, unrelated resume and wrongly keep the drawer open.
        keepDrawerOpenOnResume = false;
        RecyclingShelfView s = shelf;
        if (s != null && !drawerKeptOpen) {
            int saved = prefs.getInt(KEY_SCROLL_IDX, 0);
            if (!appList.isEmpty()) {
                // Clamp against the shelf's currently-displayed size so a
                // saved index that points past the end of the filtered
                // (hide-apps) view doesn't get misread as a wrap target by
                // requestFocusOnIndex during the upcoming restore.
                s.focusedIndex = Math.min(saved, s.lastIndex());
            } else {
                // Cold start: apps haven't loaded yet. Stash the index;
                // loadApps's UI callback will apply it once the shelf is populated.
                pendingScrollIdx = saved;
            }
            // Dedupe — onResume can fire twice without an intervening onPause
            // during fast configuration transitions on some TV ROMs.
            if (focusRestoreListener != null) {
                ViewTreeObserver vto0 = s.getViewTreeObserver();
                if (vto0.isAlive()) vto0.removeOnGlobalLayoutListener(focusRestoreListener);
                focusRestoreListener = null;
            }
            focusRestoreListener = new ViewTreeObserver.OnGlobalLayoutListener() {
                @Override public void onGlobalLayout() {
                    ViewTreeObserver vto = s.getViewTreeObserver();
                    if (vto.isAlive()) vto.removeOnGlobalLayoutListener(this);
                    focusRestoreListener = null;
                    // Skip when appList was empty in onResume (pendingScrollIdx was
                    // set). loadApps will call requestFocusOnIndex once the shelf is
                    // populated; firing here would snap to focusedIndex=0 first → flash.
                    if (!destroyed && pendingScrollIdx < 0) s.requestFocusOnIndex(s.focusedIndex);
                }
            };
            ViewTreeObserver vto = s.getViewTreeObserver();
            if (vto.isAlive()) vto.addOnGlobalLayoutListener(focusRestoreListener);
        }
        FrameLayout r = root;
        if (r != null) {
            ViewTreeObserver rvto = r.getViewTreeObserver();
            if (rvto.isAlive()) {
                // Dedupe — onResume can fire twice on some TV ROMs without an
                // intervening onPause during fast configuration transitions.
                // ViewTreeObserver does NOT dedupe the same listener instance,
                // so a second registration would leak a strong reference to
                // this activity through the lambda's outer-this capture and
                // only one of the two would be removed by onPause.
                rvto.removeOnGlobalFocusChangeListener(globalFocusListener);
                rvto.addOnGlobalFocusChangeListener(globalFocusListener);
            }
        }
    }

    /** HOME while we are already in front arrives here (singleTask). Same
     *  test Launcher3 uses: we held window focus and the intent did not bring
     *  us to the front from another app. Posted so it runs after the
     *  onResume that some Android versions deliver alongside the intent. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // A hold-Home panel button: open what it names, not "Home opens all apps".
        if (handlePanelRequest(intent)) return;
        boolean alreadyOnHome = hasWindowFocus()
                && (intent.getFlags() & Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) == 0
                && Intent.ACTION_MAIN.equals(intent.getAction())
                && intent.hasCategory(Intent.CATEGORY_HOME);
        if (alreadyOnHome) uiHandler.post(this::homePressedOnHome);
    }

    /** Home while Glass is already in front (audit F7). Anything open on top
     *  of the home row closes (Hold OK menu, Control Center, All apps, a move,
     *  idle mode) and focus goes to the home row. Only a press on the home
     *  row itself opens All apps, and only with "Home opens all apps" on. */
    private void homePressedOnHome() {
        RecyclingShelfView s = shelf; AppDrawer d = drawer; FrameLayout m = menuOverlay;
        if (destroyed || s == null) return;
        boolean closed = false;
        if (m != null && m.getVisibility() == View.VISIBLE) { hideContextMenu(); closed = true; }
        SettingsSheet cc = settingsSheet;
        if (cc != null && cc.isShowing()) { hideSettingsPanel(); closed = true; }
        if (d != null && d.getVisibility() == View.VISIBLE) {
            closeDrawer();   // puts focus on the home row itself
            scheduleIdleHide();
            return;
        }
        if (s.reorderMode) { s.exitReorderMode(false); closed = true; }
        if (idleHideActive) { cancelAndRestoreIdleHide(); closed = true; }
        scheduleIdleHide();
        if (!closed && s.hasFocus()) {
            if (homeOpensAllApps) openAllAppsFromHomePress();
            return;
        }
        s.post(() -> {
            if (!destroyed && s.getVisibility() == View.VISIBLE)
                s.requestFocusOnIndex(Math.max(0, s.focusedIndex));
        });
    }

    /** Open what a hold-Home panel button asked for ({@link HoldHomePanel#EXTRA_OPEN}):
     *  the Control Center, its Inputs page, or the Bluetooth page. Posted so it
     *  runs after the onResume that brings Glass forward. The extra is removed
     *  so a recreate doesn't open it again. Unknown values are ignored.
     *  @return whether the intent carried a request. */
    private boolean handlePanelRequest(Intent intent) {
        if (intent == null) return false;
        String what = intent.getStringExtra(HoldHomePanel.EXTRA_OPEN);
        if (what == null) return false;
        intent.removeExtra(HoldHomePanel.EXTRA_OPEN);
        uiHandler.post(() -> {
            if (destroyed) return;
            switch (what) {
                case HoldHomePanel.OPEN_CONTROL_CENTER:
                    showControlCenter();
                    break;
                case HoldHomePanel.OPEN_BLUETOOTH:
                    onBtPillPressed();
                    break;
                case HoldHomePanel.OPEN_INPUTS:
                    openInputs();
                    break;
                case HoldHomePanel.OPEN_ALL_APPS:
                    openAllAppsFromRemoteButton();
                    break;
                default:
                    break;
            }
        });
        return true;
    }

    // ---------------------------------------------- HoldHomePanel.Source

    @Override public List<AppInfo> panelApps() {
        List<AppInfo> visible = buildVisibleList();
        return AppUsage.barApps(visible, effectiveHomeCount(visible.size()),
                HoldHomePanelModel.MAX_FAVORITES, a -> a.packageName, usage, barApps());
    }

    @Override public void panelPrefetch() {
        refreshUsage();
    }

    /** The hold-Home bar's apps setting: Recent (default), Favorites or Most
     *  used. Recent and Most used show favorites until Usage access is on. */
    private int barApps() {
        return AppUsage.sanitizeBar(prefs.getInt(AppUsage.KEY_BAR_APPS, AppUsage.BAR_RECENT));
    }

    @Override public Bitmap panelBanner(AppInfo app, IconTarget target) {
        Bitmap cached = bannerCache != null ? bannerCache.get(app.packageName) : null;
        if (cached != null && !cached.isRecycled()) return cached;
        loadBannerAsync(app, target);
        return null;
    }

    @Override public boolean panelArtIsBare(Bitmap art) {
        return art != null && freeFormTiles.contains(art);
    }

    @Override public boolean panelHasInputs() {
        return !tvInputApps().isEmpty();
    }

    @Override public boolean panelHasBluetooth() {
        return hasBluetooth;
    }

    @Override public boolean panelBluetoothOn() {
        return hasBluetooth && isBtOn();
    }

    @Override public void panelLaunch(AppInfo app) {
        launchApp(app);
    }

    /** Open the app grid on the selected favourite (row 0 of the grid is the
     *  home row). Skipped in single-row mode, which has no grid, and while
     *  anything else is on screen. */
    private void openAllAppsFromHomePress() {
        RecyclingShelfView s = shelf; AppDrawer d = drawer;
        if (destroyed || singleRow || s == null || d == null || s.reorderMode
                || idleHideActive || anyOverlayLogicallyOpen()
                || d.getVisibility() == View.VISIBLE) return;
        if (focusRestoreListener != null) {
            // onResume queued a focus restore onto the shelf; the grid owns focus now.
            ViewTreeObserver vto = s.getViewTreeObserver();
            if (vto.isAlive()) vto.removeOnGlobalLayoutListener(focusRestoreListener);
            focusRestoreListener = null;
        }
        openDrawer(Math.max(0, s.focusedIndex), null);
    }

    /** Glass is out of sight. A single row sorted by Recent moves the app
     *  Glass just opened to the front now, so the row is already in its new
     *  order when Home brings Glass back. */
    @Override
    protected void onStop() {
        super.onStop();
        String pkg = rowLaunchedPkg;
        rowLaunchedPkg = null;
        if (pkg != null && rowUsageSorted()
                && AppUsage.sanitizeSort(allAppsSort) == AppUsage.SORT_RECENT) {
            reorderRow(AppUsage.withUse(rowUsage, pkg, System.currentTimeMillis()), pkg);
        }
        trimWhileHidden();   // after the reorder, so the row it keeps is the new one
    }

    @Override
    protected void onPause() {
        super.onPause();
        inFront = false;
        if (front == this) front = null;
        HomeButtonService.onGlassFrontChanged();
        // "Add a button" only listens while Glass is in front.
        closeRemoteCapture();
        // Mark paused FIRST so a package broadcast that fires during the
        // pause transition takes the paused-skip path. The order pairs
        // with {@link #onResume}'s "set false first" so the receiver
        // never observes a stale value during a tight resume / pause
        // race. See {@link #uiPaused} for the full rationale.
        uiPaused = true;
        stopClock();
        unregisterTimeReceiver();
        unregisterNetworkCallback();   // onResume registers again and refreshes
        unregisterBtReceiver();
        uiHandler.removeCallbacks(slideshowTick);   // stop slideshow rotation while backgrounded
        cancelAndRestoreIdleHide();                 // restore UI instantly, cancel timer
        // v1.5.x: if the drawer is open when we pause, persist any in-progress
        // move, but DO NOT restore the home shelf here. Repainting the home
        // screen now puts it into the frame the system snapshots for the
        // app-launch transition, so launching an app from the drawer flashed
        // the home screen for a few frames before the app appeared. Instead we
        // record that the drawer was open and finish the teardown in onResume
        // — the launch then animates from the drawer (correct context), and a
        // real return to the launcher still rebuilds a fresh home screen.
        AppDrawer d = drawer;
        if (d != null && d.getVisibility() == View.VISIBLE) {
            if (d.reorderMode) d.exitReorderMode(true);   // persist the move
            d.animate().cancel();                          // stop any in-flight open/close tween
            drawerWasOpenAtPause = true;
        }
        FrameLayout r = root;
        if (r != null) {
            ViewTreeObserver rvto = r.getViewTreeObserver();
            if (rvto.isAlive()) rvto.removeOnGlobalFocusChangeListener(globalFocusListener);
        }
        RecyclingShelfView s = shelf;
        if (s != null) {
            if (s.reorderMode) s.exitReorderMode(false);
            prefs.edit().putInt(KEY_SCROLL_IDX, s.focusedIndex).apply();
            if (focusRestoreListener != null) {
                ViewTreeObserver vto = s.getViewTreeObserver();
                if (vto.isAlive()) vto.removeOnGlobalLayoutListener(focusRestoreListener);
                focusRestoreListener = null;
            }
        }
    }

    private static void invalidateTree(View v) {
        if (v == null) return;
        v.invalidate();
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) invalidateTree(g.getChildAt(i));
        }
    }

    /** Colored glass edges read the same frosted atlas the glass draws. */
    private final TvGlassRim.Backdrop rimBackdrop = new TvGlassRim.Backdrop() {
        @Override public Bitmap atlas() {
            WallpaperController c = wallpaperCtl;
            return systemWallpaper || c == null ? null : c.frostedPreview();
        }
        @Override public int screenW() { return screenW; }
        @Override public int screenH() { return screenH; }
        @Override public int[] atlasLayoutSize() {
            return WallpaperController.frostedAtlasSize(screenW, screenH);
        }
    };

    @Override
    protected void onDestroy() {
        if (TvGlassRim.backdrop == rimBackdrop) TvGlassRim.backdrop = null;
        HoldHomePanel.clearSource(this);
        if (front == this) front = null;
        destroyed = true;
        stopClock();
        uiHandler.removeCallbacksAndMessages(null);
        unregisterPkgReceiver();
        unregisterTimeReceiver();
        unregisterNetworkCallback();
        unregisterBtReceiver();
        // Cancel any in-flight toast. Toast.makeText(this, ...) holds a
        // strong reference to the activity through its TN binder on older
        // ROMs; without an explicit cancel a 3.5 s "long" toast in flight
        // when the user navigates away pins the destroyed activity until
        // the system clears the queue.
        if (currentToast != null) { currentToast.cancel(); currentToast = null; }
        // Unregister the predictive-back callback (Android 13+). Conventionally
        // safe to skip because the dispatcher is owned by the activity, but
        // unregistering explicitly avoids any chance of a stale callback
        // surviving across a partial recreate.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && backInvokedCallback != null) {
            try { getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backInvokedCallback); }
            catch (Throwable ignored) { /* best-effort */ }
            backInvokedCallback = null;
        }
        // Parallel shutdown of every executor the launcher owns.
        //
        // Pre-1.4.x serialised the four shutdowns: each one called
        // {@code shutdown()} + {@code awaitTermination(300, MS)} +
        // {@code shutdownNow()} in turn, so the worst-case wall-clock
        // cost was 4 × 300 ms = 1.2 seconds of UI-thread block at
        // {@code onDestroy} — visible to the user as a stutter when
        // navigating from the launcher into another activity. Now we:
        //   1. Phase 1 — call {@code shutdown()} on every executor up
        //      front (non-blocking; flips internal "shutting down" flags
        //      so future submits are rejected).
        //   2. Phase 2 — share a single 300 ms deadline across every
        //      {@code awaitTermination} call, decrementing the remaining
        //      budget as each one elapses. Total cap stays 300 ms
        //      regardless of how many executors are involved.
        //   3. Phase 3 — force-stop any survivors with {@code shutdownNow}
        //      and release the wallpaper bitmaps last (so a runnable
        //      from an in-flight cross-fade — which short-circuits on
        //      {@code destroyed} anyway — has already run by then).
        if (iconExecutor   != null) try { iconExecutor.shutdown(); } catch (Throwable ignored) { /* best-effort */ }
        if (appExecutor    != null) try { appExecutor .shutdown(); } catch (Throwable ignored) { /* best-effort */ }
        if (usageExecutor  != null) try { usageExecutor.shutdownNow(); } catch (Throwable ignored) { /* best-effort */ }
        if (iconDiskCache  != null) iconDiskCache.beginShutdown();
        if (wallpaperCtl   != null) wallpaperCtl .beginShutdown();
        long deadlineNs = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(300);
        awaitOrSkip(iconExecutor,  deadlineNs);
        awaitOrSkip(appExecutor,   deadlineNs);
        if (iconDiskCache != null) iconDiskCache.awaitShutdown(remainingMs(deadlineNs));
        if (wallpaperCtl  != null) wallpaperCtl .awaitShutdown(remainingMs(deadlineNs));
        // Phase 3 — force-stop survivors and release wallpaper bitmaps.
        if (iconExecutor != null) try { iconExecutor.shutdownNow(); } catch (Throwable ignored) { /* best-effort */ }
        if (appExecutor  != null) try { appExecutor .shutdownNow(); } catch (Throwable ignored) { /* best-effort */ }
        if (iconDiskCache != null) iconDiskCache = null;
        customIconStore = null;
        pendingCustomIconPackage = null;
        pendingCustomIconLabel = null;
        AlertDialog activeSetupDialog = googleTvSetupDialog;
        googleTvSetupDialog = null;
        if (activeSetupDialog != null && activeSetupDialog.isShowing()) {
            activeSetupDialog.dismiss();
        }
        AlertDialog activeRenameDialog = renameDialog;
        renameDialog = null;
        renameInput = null;
        if (activeRenameDialog != null && activeRenameDialog.isShowing()) {
            activeRenameDialog.dismiss();
        }
        if (iconCache != null) iconCache.evictAll();
        if (bannerCache != null) bannerCache.evictAll();
        iconInflight.clear();
        bannerInflight.clear();
        pendingIconInvalidations.clear();
        // Drop any deferred package-reload runnable that may still be
        // queued on the shelf's looper. The shelf field gets nulled below
        // and {@link #loadApps()} short-circuits on {@code destroyed}, so
        // this is hygiene rather than a hard correctness fix — but a
        // strayed runnable holds an implicit reference to the activity
        // (it's a method-reference: this::loadApps) until the looper
        // drains it, which on a slow ROM can be several hundred ms after
        // the user navigates away.
        RecyclingShelfView sd = shelf;
        if (sd != null) sd.removeCallbacks(pkgReloadRunnable);
        // Wallpaper teardown — controller recycles its own bitmaps and
        // clears the ImageView drawables. Keeps the activity from having
        // to know about wallpaper memory hygiene at all.
        if (wallpaperCtl != null) { wallpaperCtl.releaseBitmaps(); wallpaperCtl = null; }
        if (drawerBlurLayer != null) {
            drawerBlurLayer.animate().cancel();
            drawerBlurLayer.setImageDrawable(null);
        }
        if (legacyGridBlurBitmap != null && !legacyGridBlurBitmap.isRecycled()) {
            legacyGridBlurBitmap.recycle();
        }
        legacyGridBlurBitmap = null;
        drawerBlurLayer = null;
        legacyGridBlurCapturePending = false;
        wallpaperFront = null; wallpaperBack = null; clockView = null; shelf = null;
        if (statusIdleAnim != null) statusIdleAnim.cancel();
        statusIdleAnim = null;
        statusCapsule = null; statusCapsuleBlur = null;
        drawer = null;
        netBtn = null; favoritesBlurLayer = null; ringView = null; root = null;
        if (btPages != null) btPages.destroy();
        btPages = null;
        btBtn = null; btAdapter = null;
        mapperBtnView = null;
        settingsSheet = null;
        settingsSheetBlurLayer = null;
        afterSettingsSheetHidden = null;
        menuOverlay = null; menuHide = null; menuChangeIcon = null; menuResetIcon = null;
        menuRename = null; menuUninstall = null; menuAppInfo = null; menuMove = null;
        super.onDestroy();
    }

    /** Await a single executor up to the shared deadline. No-op when
     *  {@code ex} is null. Used by {@link #onDestroy} to spread one
     *  300 ms wall-clock budget across multiple executors. */
    private static void awaitOrSkip(ExecutorService ex, long deadlineNs) {
        if (ex == null) return;
        long ms = remainingMs(deadlineNs);
        if (ms <= 0) return;
        try { ex.awaitTermination(ms, TimeUnit.MILLISECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** Milliseconds remaining until {@code deadlineNs}. Clamped to zero
     *  so callers don't pass a negative timeout to {@code awaitTermination}
     *  (which is documented to wait forever on negative input). */
    private static long remainingMs(long deadlineNs) {
        long ns = deadlineNs - System.nanoTime();
        return ns <= 0 ? 0 : TimeUnit.NANOSECONDS.toMillis(ns);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (iconCache == null) return;
        if      (level >= TRIM_MEMORY_COMPLETE)   {
            iconCache.evictAll(); iconInflight.clear();
            if (bannerCache != null) bannerCache.evictAll();
            bannerInflight.clear();
            RecyclingShelfView sv = shelf;
            if (sv != null) {
                sv.setApps(Collections.emptyList());
                for (int i = 0; i < sv.pool.size(); i++) sv.pool.get(i).iconBitmap = null;
            }
            appList.clear();
            // Mirror appList's clear so findAppByPackage doesn't return a
            // stale AppInfo whose backing identity the user just trimmed.
            // The next loadApps() (1 s post) repopulates both atomically.
            appByPackage.clear();
            // Reuse the cached {@link #pkgReloadRunnable} instead of a
            // fresh {@code this::loadApps} method-reference. Same effect
            // (clears the changed-while-paused flag and runs loadApps),
            // saves one Runnable allocation, and lets a future
            // {@code uiHandler.removeCallbacks(pkgReloadRunnable)} call
            // cancel this delayed reload alongside any pending receiver
            // post.
            uiHandler.postDelayed(pkgReloadRunnable, 1000);
        }
        // MODERATE / BACKGROUND: trim the in-memory bitmap cache only.
        // The {@code iconInflight} map is intentionally left untouched —
        // clearing it while executor tasks still hold the captured
        // {@code waiters} list orphans those tasks: the next bind for the
        // same package re-inserts a fresh waiters list and the executor
        // ends up running TWO concurrent decodes for the same icon, both
        // of which call {@code iconCache.put} and write to the disk cache.
        // The natural completion path
        // ({@code iconInflight.remove(key)} inside the executor's UI body)
        // drains the map without any extra bookkeeping.
        else if (level >= TRIM_MEMORY_MODERATE)   { iconCache.trimToSize(iconCache.maxSize() / 2);
            if (bannerCache != null) bannerCache.trimToSize(bannerCache.maxSize() / 2); }
        else if (level >= TRIM_MEMORY_BACKGROUND) { iconCache.trimToSize(iconCache.maxSize() * 3 / 4);
            if (bannerCache != null) bannerCache.trimToSize(bannerCache.maxSize() * 3 / 4); }
        // No UI_HIDDEN case: onStop calls trimWhileHidden, see there.
    }

    /** Glass just left the screen (onStop). Give back what is quick to
     *  rebuild: the round icons (only the settings lists use them, and they
     *  reload from the disk cache) and every banner tile except the home
     *  row's. The wallpaper and glass atlas stay, so the return to Home is
     *  instant.
     *  <p>This runs from onStop, not on TRIM_MEMORY_UI_HIDDEN: while the Home
     *  button service is bound, Glass's process stays in the bound
     *  foreground service state with another app in front, and
     *  ActivityManager never sends UI_HIDDEN (seen on the API 34 emulator:
     *  pendingUiClean stays true). The service also keeps the process
     *  alive, so the higher trim levels may never come either. */
    private void trimWhileHidden() {
        LruCache<String, Bitmap> icons = iconCache;
        if (icons != null) icons.evictAll();
        trimBannersToHomeRow();
    }

    /** Drop every cached banner tile that the home row is not showing. */
    private void trimBannersToHomeRow() {
        LruCache<String, Bitmap> cache = bannerCache;
        if (cache == null) return;
        ArraySet<String> keep = new ArraySet<>();
        RecyclingShelfView sv = shelf;
        if (sv != null) {
            for (int i = 0, n = sv.displayed.size(); i < n; i++) keep.add(sv.displayed.get(i).packageName);
        }
        for (String key : cache.snapshot().keySet()) {
            if (!keep.contains(key)) cache.remove(key);
        }
    }

    @Override public void onWindowFocusChanged(boolean h) { super.onWindowFocusChanged(h); if (h) hideSystemUI(); }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        // Safety net: any touch during an active reorder session should back
        // out of reorder mode rather than leak through to whatever's
        // underneath (e.g. the shelf's own scroll handling). This used to be
        // gated on the menu's visibility, since the menu was visible for the
        // entire reorder session. It no longer is — the menu hides itself
        // once the user starts moving the app with D-pad L/R — so the gate
        // is now reorderMode itself. While the menu IS visible, a tap inside
        // its bounds is still treated as a normal click on its buttons,
        // exactly as before; everywhere else (including the entire screen
        // once the menu's hidden) backs out.
        RecyclingShelfView s0 = shelf;
        AppDrawer d0 = drawer;
        boolean shelfReorder  = s0 != null && s0.reorderMode;
        boolean drawerReorder = d0 != null && d0.getVisibility() == View.VISIBLE && d0.reorderMode;
        if (ev.getAction() == MotionEvent.ACTION_DOWN && (shelfReorder || drawerReorder)) {
            boolean inside = false;
            if (menuOverlay != null && menuOverlay.getVisibility() == View.VISIBLE) {
                int mw = menuOverlay.getWidth();
                int mh = menuOverlay.getHeight();
                // Fall back to measured size if layout hasn't run yet (first show)
                if (mw == 0) mw = menuOverlay.getMeasuredWidth();
                if (mh == 0) mh = menuOverlay.getMeasuredHeight();
                if (mw > 0 && mh > 0) {
                    int[] loc = menuOverlayLoc;
                    menuOverlay.getLocationOnScreen(loc);
                    float tx = ev.getRawX(), ty = ev.getRawY();
                    inside = tx >= loc[0] && tx <= loc[0] + mw
                          && ty >= loc[1] && ty <= loc[1] + mh;
                }
            }
            if (!inside) {
                if (shelfReorder) s0.exitReorderMode(false);
                else              d0.exitReorderMode(false);
                return true; // consume the event
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override @SuppressWarnings("deprecation")
    public void onBackPressed() {
        SettingsSheet sheet = settingsSheet;
        if (sheet != null && sheet.isShowing()) {
            sheet.back(); return;
        }
        // v1.5.0: drawer open → exit its Move mode, else close the drawer.
        AppDrawer d = drawer;
        if (d != null && d.getVisibility() == View.VISIBLE) {
            if (d.reorderMode) d.exitReorderMode(false);
            else              closeDrawer();
            return;
        }
        RecyclingShelfView s = shelf;
        if (s != null && s.reorderMode) { s.exitReorderMode(false); return; }
        // No-op for HOME launcher: back from the home screen should stay home.
        // Calling super would let the platform finish() the activity which on
        // some TV ROMs flashes the system home picker.
    }

    /** The configuration the views were built for; see {@link #onConfigurationChanged}. */
    private Configuration appliedConfig;

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Audit F8: menu rows and other text are set once in buildLayout, so a
        // language or text-direction change rebuilds the activity. onPause
        // saves the focused index and any drawer move before the rebuild.
        int diff = appliedConfig != null ? appliedConfig.diff(newConfig) : 0;
        appliedConfig = new Configuration(newConfig);
        if ((diff & (ActivityInfo.CONFIG_LOCALE | ActivityInfo.CONFIG_LAYOUT_DIRECTION)) != 0) {
            recreate();
            return;
        }
        final int oldTileW = tileWpx, oldBannerH = bannerHpx;
        // Refresh display metrics. The activity declares configChanges so it
        // survives DPI/screen-size changes (HDMI swap on TV, system font scale
        // change, multi-window enter on tablet). Without this refresh, dp(...)
        // and the background wallpaper sizing would silently keep stale values.
        DisplayMetrics dm = getResources().getDisplayMetrics();
        density = dm.density;
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        computeTileDims();   // re-fit the selected column count to the new screen width
        // Pooled home and All apps cells copy the tile size in their
        // constructors, so a new size needs new cells. A density change
        // already recreates (density isn't in configChanges); a resolution
        // change at the same density lands here.
        if (tileWpx != oldTileW || bannerHpx != oldBannerH) {
            recreate();
            return;
        }
        // Forward the new screen size into the wallpaper controller so its
        // next decode caps to the new dimensions (e.g. HDMI swap on TV
        // changes both screenW and screenH).
        if (wallpaperCtl != null) wallpaperCtl.onConfigurationChanged(screenW, screenH);
        // Invalidate the cached root location — a configuration change
        // is the one path that can move the activity window on screen
        // (HDMI swap on TV, font scale on tablet, multi-window enter).
        // The next {@link #positionRing} call will refresh against the
        // new geometry. See {@link #rootLocCached} for the rationale.
        rootLocCached = false;
        // Drop the per-AppInfo ellipsised-label memo. A density / font-scale
        // change moves each cell's label width budget, so a string truncated
        // against the old metrics could now be too short or too long. Clearing
        // forces the next bind of each app to recompute against the new
        // density. Visible cells keep their current text until they are
        // re-bound (e.g. by the next scroll) — identical to the pre-1.4.5
        // per-cell behaviour, just now coordinated through the shared memo.
        // UI-thread only, so no synchronisation against the icon workers.
        for (int i = 0, n = appList.size(); i < n; i++) appList.get(i).displayLabel = null;
        // Evict the in-memory icon cache. A density change moves
        // dp(ICON_DP), so cached bitmaps are now the WRONG pixel size
        // for the new cells. The IconDiskCache is keyed by pixel size
        // and self-invalidates, but iconCache holds old-size bitmaps
        // under the same package key — CellView.bind would draw them
        // mis-scaled (centred via iconBitmap.getWidth()/2) until they
        // happened to be evicted. Drop them all so the next bind
        // re-decodes at the new size via the disk fast-path. Also clear
        // any in-flight loads keyed to the old size so their delivery
        // doesn't paint a stale-resolution bitmap.
        LruCache<String, Bitmap> ic = iconCache;
        if (ic != null) ic.evictAll();
        iconInflight.clear();
        // Banners are sized in px too — drop them on a density change so the
        // next bind re-renders at the new size.
        LruCache<String, Bitmap> bc = bannerCache;
        if (bc != null) bc.evictAll();
        bannerInflight.clear();
        TextView cv = clockView;
        if (cv != null) {
            // Force-refresh: ClockFormatter's "last shown minute" sentinel
            // is reset so tickClock paints unconditionally (the per-minute
            // idempotency guard would otherwise skip the redraw).
            clockFmt.reset();
            cv.setAlpha(1f);
            tickClock(System.currentTimeMillis());
        }
    }

    private View buildLayout() {
        root = new FrameLayout(this);
        root.setLayoutParams(new ViewGroup.LayoutParams(MATCH, MATCH));
        root.setBackgroundColor(systemWallpaper ? Color.TRANSPARENT : Color.BLACK);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);

        wallpaperBack = new ImageView(this);
        wallpaperBack.setLayoutParams(new FrameLayout.LayoutParams(MATCH, MATCH));
        wallpaperBack.setScaleType(ImageView.ScaleType.CENTER_CROP);
        // No persistent hardware layer here. Earlier versions forced
        // LAYER_TYPE_HARDWARE so the cross-fade alpha animation got an
        // offscreen FBO — but that allocates a screen-sized GPU buffer
        // (~8 MB at 1080p, ~32 MB at 4K) for both ImageViews continuously,
        // for the sole benefit of a 200 ms transition. An ImageView is a
        // leaf with a single drawable: alpha applies directly via the
        // BitmapDrawable's paint, so software/none-layer alpha is just
        // as fast and frees ~16 MB / ~64 MB of GPU memory for everything
        // else (icon textures, app thumbnails, system overlays).
        wallpaperBack.setLayerType(View.LAYER_TYPE_NONE, null);
        wallpaperBack.setAlpha(0f);
        // Stack order: BACK is added first (drawn below), FRONT on top. We
        // cross-fade by raising BACK's alpha to 1 then swapping references
        // so the new wallpaper becomes the FRONT for the next change.
        root.addView(wallpaperBack);

        wallpaperFront = new ImageView(this);
        wallpaperFront.setLayoutParams(new FrameLayout.LayoutParams(MATCH, MATCH));
        wallpaperFront.setScaleType(ImageView.ScaleType.CENTER_CROP);
        // See LAYER_TYPE_NONE rationale on wallpaperBack above.
        wallpaperFront.setLayerType(View.LAYER_TYPE_NONE, null);
        root.addView(wallpaperFront);

        // Stand up the wallpaper subsystem now that both ImageViews are
        // attached. {@link WallpaperController} owns its own background
        // executor and loading-guard atomic flags; the activity only calls
        // its small lifecycle / interaction surface.
        wallpaperCtl = new WallpaperController(
                this,
                prefs,
                KEY_WP_URI,
                wallpaperFront, wallpaperBack,
                screenW, screenH,
                FOCUS_EASE,
                this::showToast);
        // Cold-start snapshot pre-paint. Synchronous on the UI thread —
        // we are still inside buildLayout (called from setContentView,
        // before any vsync), so a ~30-50 ms decode is invisible to the
        // user and makes the wallpaper appear in the very first frame.
        // {@link #loadWallpaper()} called later in onCreate is then a
        // no-op (the controller's loadStored short-circuits when the
        // snapshot pre-painted) — no second decode, no flicker.
        if (systemWallpaper) {
            wallpaperFront.setVisibility(View.GONE);
            wallpaperBack.setVisibility(View.GONE);
            wallpaperCtl.suspend();
        } else {
            wallpaperCtl.loadSnapshotSync();
        }

        drawerBlurLayer = new ImageView(this);
        drawerBlurLayer.setScaleType(GlassPath.liveBlur()
                ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_XY);
        if (GlassPath.liveBlur()) {
            float radius = dp(24);
            drawerBlurLayer.setRenderEffect(RenderEffect.createBlurEffect(
                    radius, radius, Shader.TileMode.CLAMP));
        }
        // Vivid but dimmed backdrop for the all apps grid (LiquidGlass).
        drawerBlurLayer.setColorFilter(LiquidGlass.filter(GlassPath.liveBlur()
                ? LiquidGlass.gridMatrix() : TvGlass.matrix(TvGlass.GRID, 1f)));
        drawerBlurLayer.setAlpha(0f);
        drawerBlurLayer.setVisibility(View.GONE);
        drawerBlurLayer.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(drawerBlurLayer, new FrameLayout.LayoutParams(MATCH, MATCH));

        final int favoritesMarginH = rowLayout.plateLeft;
        final int favoritesBottom = rowLayout.homePlateBottomMargin;
        if (favoritesBackground) {
            favoritesBlurLayer = new WallpaperBlurView(
                    this,
                    favoritesMarginH,
                    Math.max(0, screenH - favoritesBottom - plateHpx));
            FrameLayout.LayoutParams blurLp = new FrameLayout.LayoutParams(MATCH, plateHpx);
            blurLp.gravity = Gravity.BOTTOM;
            blurLp.setMargins(favoritesMarginH, 0, favoritesMarginH, favoritesBottom);
            favoritesBlurLayer.setLayoutParams(blurLp);
            root.addView(favoritesBlurLayer);
        } else {
            favoritesBlurLayer = null;
        }
        // Debug-only reference capture: the bare wallpaper, exactly as the
        // wallpaper view draws it, over every other view (GlassPath).
        final Drawable bareWallpaper = GlassPath.hideGlass() ? new Drawable() {
            @Override public void draw(Canvas canvas) {
                for (ImageView iv : new ImageView[] {wallpaperBack, wallpaperFront}) {
                    if (iv == null || iv.getVisibility() != View.VISIBLE
                            || iv.getAlpha() <= 0f || iv.getDrawable() == null) continue;
                    int save = canvas.save();
                    canvas.concat(iv.getImageMatrix());
                    iv.getDrawable().draw(canvas);
                    canvas.restoreToCount(save);
                }
            }
            @Override public void setAlpha(int alpha) { }
            @Override public void setColorFilter(android.graphics.ColorFilter cf) { }
            @Override public int getOpacity() { return PixelFormat.OPAQUE; }
        } : null;
        if (bareWallpaper != null) {
            bareWallpaper.setBounds(0, 0, screenW, screenH);
            root.getOverlay().add(bareWallpaper);
        }
        wallpaperCtl.setFrameInvalidator(() -> {
            if (bareWallpaper != null) bareWallpaper.invalidateSelf();
            WallpaperBlurView favorites = favoritesBlurLayer;
            if (favorites != null) favorites.invalidate();
            WallpaperBlurView sheetBlur = settingsSheetBlurLayer;
            if (sheetBlur != null) sheetBlur.invalidate();
            WallpaperBlurView capsuleBlur = statusCapsuleBlur;
            if (capsuleBlur != null) capsuleBlur.invalidate();
            // The first picture can arrive while the card is open on the
            // solid panel; switch it to glass then.
            SettingsSheet sheet = settingsSheet;
            if (sheet != null) sheet.updateSurface();
            legacyGridBlurDirty = true;
            // Colored rims (TvGlassRim) and the per-tile blur views sample
            // the atlas too. Re-record every view, but only when the atlas
            // itself changed: this runs on every cross-fade frame, and the
            // atlas changes once per picture.
            WallpaperController ctl = wallpaperCtl;
            Bitmap atlas = ctl != null ? ctl.frostedPreview() : null;
            if (atlas != lastTreeAtlas) {
                lastTreeAtlas = atlas;
                invalidateTree(root);
            }
        });

        shelf = new RecyclingShelfView(this);
        shelf.setId(R.id.favorites_bar);
        FrameLayout.LayoutParams shelfLp = new FrameLayout.LayoutParams(MATCH, plateHpx);
        shelfLp.gravity = Gravity.BOTTOM;
        shelfLp.setMargins(favoritesMarginH, 0, favoritesMarginH, favoritesBottom);
        shelf.setLayoutParams(shelfLp);
        if (favoritesBackground) {
            // The home row's rim is the only one that stretches (X7).
            homePlateRim = new TvGlassRim(TvGlass.RIM_PLATE, favoritesPlateRadius());
            shelf.setBackground(homePlateRim);
        } else {
            homePlateRim = null;
        }
        shelf.setContentDescription(getString(R.string.cd_app_shelf));
        shelf.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        root.addView(shelf);

        clockView = new TextView(this);
        // v1.4.9: the rounded "pill" plate is gone — the clock floats directly
        // over the wallpaper as bare digits for a bigger, more minimal look. A
        // soft drop shadow restores legibility on bright wallpapers (the job
        // the plate used to do).
        clockView.setShadowLayer(dp(6), 0, dp(2), 0xB3000000);
        // No plate → only a small inset so the digits don't kiss the screen
        // edge. The day/date line sits directly beneath the time.
        clockView.setPadding(dp(2), 0, dp(2), 0);
        clockView.setIncludeFontPadding(false);
        // Centre both lines so the day/date line sits centred directly under
        // the time (left-alignment read as "off to the side"). Small positive
        // inter-line gap so the second line sits cleanly below the time rather
        // than riding up into its descenders.
        clockView.setGravity(Gravity.CENTER_HORIZONTAL);
        clockView.setLineSpacing(dp(2), 1.0f);
        clockView.setContentDescription(getString(R.string.cd_clock));
        clockView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        FrameLayout.LayoutParams clkLp = new FrameLayout.LayoutParams(WRAP, WRAP);
        clkLp.gravity = Gravity.TOP | Gravity.START;
        // Mirror the toolbar's MARG_E (dp 16) on the start side, and use
        // the same MARG_T (dp 14) on top, so the left-edge clock and the
        // right-edge toolbar are visually symmetric.
        clkLp.setMarginStart(dp(16));
        clkLp.topMargin = dp(14);
        clockView.setLayoutParams(clkLp);
        clockView.setTextColor(Color.WHITE);
        // Bigger, more modern clock now that the plate is gone (was 22 sp in a
        // pill, then 38 sp). 44 sp in a light weight reads as a clean, modern
        // time; the day/date line below renders at 0.40x via ClockFormatter.
        clockView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 44);
        // sans-serif-light: a thinner, more modern face than medium, which
        // suits the larger plate-less digits.
        clockView.setTypeface(InterFonts.light());
        clockView.setLetterSpacing(0.01f);
        // If the user has the clock off, hide it before the first paint so
        // cold start never flashes a visible-then-hidden clock. {@link
        // #startClock} also enforces this on every resume, but doing it here
        // avoids the one-frame visibility flicker on slow-laying-out ROMs.
        if (!showClock) clockView.setVisibility(View.GONE);
        root.addView(clockView);

        // tvOS-style status capsule behind the top-right buttons. Below the
        // overlay backdrop and the buttons in z-order, like the clock.
        statusCapsule = buildStatusCapsule();
        root.addView(statusCapsule);
        applyClockPlacement();

        // BTN_SZ is a semantic glyph hint passed to the button factory. The
        // factories don't read it directly (they size from getWidth /
        // getHeight), but it keeps the signature.
        //
        // Color philosophy is unchanged: dark glass idle plate, frosted
        // near-white focused plate, hairline white rim, glyph inverts on
        // focus. See ToolbarStyle.makeBgIdlePaint / makeBgFocusPaint /
        // makeRimPaint — every paint factory remains untouched, so the
        // visual vocabulary is identical, just smaller.
        final int BTN_SZ      = dp(22);

        // Shared dim backdrop for the settings sheet and the Bluetooth panel.
        // Added to root z-order BEFORE the toolbar pills so both modal
        // overlays can sit above it (their show* methods bring themselves
        // to front, putting them above the backdrop). GONE by default —
        // the backdrop only exists during a modal flow.
        //
        // One shared backdrop avoids the v1.3.0 initial-design dim flicker
        // where transitioning settings → keymap fade-out a 0x33-black
        // backdrop while fading in another 0x33-black backdrop on top of
        // it, briefly compositing ~0x5C and reading as "the wallpaper just
        // went darker for half a second". With one persistent backdrop the
        // dim level stays constant across the entire modal flow regardless
        // of how the user navigates between the two surfaces.
        overlayBackdrop = new View(this);
        // tvOS dims the home to 0.70x behind Control Center (sim2).
        overlayBackdrop.setBackgroundColor(GlassPath.hideGlass() ? 0 : 0x4D000000);
        overlayBackdrop.setVisibility(View.GONE);
        overlayBackdrop.setAlpha(0f);
        // Clickable so taps on the dim region don't pass through to the
        // shelf cells underneath. The active overlay's onTouchEvent
        // handles tap-outside-the-card dismissal; the backdrop just
        // absorbs everything else.
        overlayBackdrop.setClickable(true);
        root.addView(overlayBackdrop, new FrameLayout.LayoutParams(MATCH, MATCH));

        // H1B: one gear button inside the clock bubble, 48 px round, 6 px
        // from the bubble's right end. The network and Bluetooth buttons are
        // gone (Bluetooth lives in Control Center); netBtn and btBtn stay
        // null, and every caller already checks them for null. UP from the
        // home row lands on the gear.
        hasBluetooth = getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_BLUETOOTH);

        View mpLocal = buildMapperBtn(BTN_SZ);
        mapperBtnView = mpLocal;
        int gearSz = dp(HomeGlass.GEAR_DP);
        FrameLayout.LayoutParams mpLp = new FrameLayout.LayoutParams(gearSz, gearSz);
        mpLp.gravity = Gravity.TOP | Gravity.END;
        mpLp.topMargin = dp(HomeGlass.BUBBLE_TOP_DP)
                + (dp(HomeGlass.BUBBLE_HEIGHT_DP) - gearSz) / 2;
        mpLp.setMarginEnd(dp(HomeGlass.BUBBLE_END_DP + HomeGlass.GEAR_INSET_DP));
        mpLocal.setLayoutParams(mpLp);
        // Debug builds only (the release HomeDebug returns null): a message
        // for the H4B captures.
        final String debugMsg = HomeDebug.startupMessage();
        // Debug only (release returns null); a leading "!" shows it as an error.
        if (debugMsg != null) uiHandler.postDelayed(() -> {
            if (debugMsg.startsWith("!")) showError(debugMsg.substring(1));
            else showToast(debugMsg);
        }, 1500);
        mpLocal.setContentDescription(getString(R.string.cd_settings));
        root.addView(mpLocal);

        // v1.5.0 pull-down app drawer. Added to the z-order ABOVE the
        // wallpaper / shelf / clock / toolbar so that when it is shown its own
        // scrim cleanly covers them, but BELOW the ring (added next) so the
        // focus halo still draws over the drawer's cells. GONE until the user
        // presses DPAD_DOWN on a home cell; the lazy context-menu overlay
        // (added last, on first reorder) stays above everything including the
        // ring, exactly as on the home shelf.
        drawer = new AppDrawer(this);
        drawer.setId(R.id.at4k_home_grid);
        drawer.setLayoutParams(new FrameLayout.LayoutParams(MATCH, MATCH));
        drawer.setVisibility(View.GONE);
        drawer.setContentDescription(getString(R.string.cd_app_drawer));
        drawer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        root.addView(drawer);

        // Optional focus border. It sits above both the favorites shelf and
        // drawer, tracks the scaled card every animation frame, and uses the
        // persisted high-contrast color. The shadow and 1.10x expansion remain
        // active when this border is disabled.
        cachedIcyOffset = bannerHpx / 2f;
        if (focusBorderEnabled) {
            int stroke = dp(RING_STROKE_DP);
            int margin = dp(4);
            ringLayoutW = tileWpx + stroke + margin * 2;
            ringLayoutH = bannerHpx + stroke + margin * 2;
            ringView = new RingView(this, stroke, tileWpx, bannerHpx,
                    tileCornerPx, focusBorderColor);
            ringView.setLayoutParams(new FrameLayout.LayoutParams(ringLayoutW, ringLayoutH));
            ringView.setVisibility(View.INVISIBLE);
            ringView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            root.addView(ringView);
        } else {
            ringLayoutW = 0;
            ringLayoutH = 0;
            ringView = null;
        }

        // The reorder-mode context menu overlay (~10 views, 3 paint
        // backgrounds, 3 click listeners) is built lazily on first
        // {@link RecyclingShelfView#enterReorderMode} entry. The overlay
        // is only visible while the user is rearranging icons — a
        // workflow that fires 0× on the cold-start path and 0× for
        // users who never long-press a shelf cell. Pre-building it
        // costs ~5-15 ms of cold-start view-tree work for a feature
        // most users never touch. See {@link #ensureMenuOverlay}.

        return root;
    }

    /** Build the reorder-mode context menu overlay on first use and add
     *  it to the root view tree. Subsequent calls are no-ops — the overlay
     *  is reused across every reorder session for the lifetime of the
     *  activity.
     *
     *  <p>Deferred from {@link #buildLayout()} so cold-start does not pay
     *  for the ~10 view allocations + 3 click-listener wiring of a feature
     *  most users never trigger. The pattern matches the existing lazy
     *  init for {@link #buildKeymapOverlay()}.
     *
     *  <p>Pre-condition for safe operation of {@link #showContextMenu(View)},
     *  {@link #hideContextMenu()}, {@link #updateMenuHighlight()} — those
     *  three already null-guard their entry, so a missed call here would
     *  produce a silent no-op rather than an NPE. The single unique
     *  call site is {@link RecyclingShelfView#enterReorderMode(int)},
     *  which is the only path that transitions the activity into a state
     *  where the overlay must be visible. */
    private void ensureMenuOverlay() {
        if (menuOverlay != null) return;
        FrameLayout r = root;
        if (r == null) return;

        menuOverlay = new FrameLayout(this) {
            @Override public boolean onTouchEvent(MotionEvent ev) {
                // Consume — prevents tap-through to shelf. Dismiss handled by dispatchTouchEvent.
                return true;
            }
        };
        FrameLayout.LayoutParams menuLp = new FrameLayout.LayoutParams(WRAP, WRAP);
        menuLp.gravity = Gravity.TOP | Gravity.START;
        menuOverlay.setLayoutParams(menuLp);
        menuOverlay.setVisibility(View.GONE);
        menuOverlay.setClipChildren(false);
        menuOverlay.setClipToPadding(false);

        android.widget.LinearLayout menuCol = new android.widget.LinearLayout(this);
        menuCol.setOrientation(android.widget.LinearLayout.VERTICAL);
        menuCol.setGravity(Gravity.CENTER_HORIZONTAL);
        // Shared edge-glass slate: rounded panel fill with a bright upper
        // rim/sheen fading to a quiet lower edge, plus standard padding and
        // elevation. Same primitive as the settings card, built by
        // EdgeGlassStyle so the two surfaces cannot drift apart.
        EdgeGlassStyle.applyPanel(menuCol, density);
        if (!systemWallpaper) {
            // tvOS context-menu glass (fallback without the lens, see TvGlass
            // MENU): the blurred wallpaper behind the menu plus a bright rim.
            menuCol.setBackground(new MenuGlassDrawable(
                    EdgeGlassStyle.dp(density, EdgeGlassStyle.PANEL_RADIUS_DP)));
            menuCol.setElevation(0f);
        }

        // Each menu item gets its OWN GradientDrawable as background so the
        // selected highlight is a rounded pill (not a flat rectangle, which
        // is what the previous setBackgroundColor call produced — and what
        // looked clipped against the card's rounded outer corner).
        // updateMenuHighlight just mutates the colour on these existing
        // drawables; the rounded shape is fixed at construction time.
        final int itemRadius = EdgeGlassStyle.dp(density, EdgeGlassStyle.ROW_RADIUS_DP);

        menuHide = new TextView(this);
        menuHide.setText(R.string.menu_hide);
        menuHide.setTextColor(Color.WHITE);
        menuHide.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        menuHide.setTypeface(InterFonts.medium());
        menuHide.setGravity(Gravity.CENTER);
        menuHide.setPadding(dp(20), dp(11), dp(20), dp(11));
        menuHide.setClickable(true);
        menuHide.setFocusable(false);
        menuHide.setContentDescription(getString(R.string.cd_hide_app));
        android.graphics.drawable.GradientDrawable hBg =
                new android.graphics.drawable.GradientDrawable();
        hBg.setCornerRadius(itemRadius);
        hBg.setColor(Color.TRANSPARENT);
        menuHide.setBackground(hBg);
        menuHide.setOnClickListener(v -> {
            ReorderHost h = menuHost;
            if (h != null) h.onMenuHide();
        });

        menuChangeIcon = new TextView(this);
        menuChangeIcon.setText(R.string.menu_change_icon);
        menuChangeIcon.setTextColor(Color.WHITE);
        menuChangeIcon.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        menuChangeIcon.setTypeface(InterFonts.medium());
        menuChangeIcon.setGravity(Gravity.CENTER);
        menuChangeIcon.setPadding(dp(20), dp(11), dp(20), dp(11));
        menuChangeIcon.setClickable(true);
        menuChangeIcon.setFocusable(false);
        menuChangeIcon.setContentDescription(getString(R.string.cd_change_app_icon));
        android.graphics.drawable.GradientDrawable cBg =
                new android.graphics.drawable.GradientDrawable();
        cBg.setCornerRadius(itemRadius);
        cBg.setColor(Color.TRANSPARENT);
        menuChangeIcon.setBackground(cBg);
        menuChangeIcon.setOnClickListener(v -> {
            ReorderHost h = menuHost;
            if (h != null) h.onMenuChangeIcon();
        });

        menuResetIcon = new TextView(this);
        menuResetIcon.setText(R.string.menu_reset_icon);
        menuResetIcon.setTextColor(Color.WHITE);
        menuResetIcon.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        menuResetIcon.setTypeface(InterFonts.medium());
        menuResetIcon.setGravity(Gravity.CENTER);
        menuResetIcon.setPadding(dp(20), dp(11), dp(20), dp(11));
        menuResetIcon.setClickable(true);
        menuResetIcon.setFocusable(false);
        menuResetIcon.setContentDescription(getString(R.string.cd_reset_app_icon));
        android.graphics.drawable.GradientDrawable rBg =
                new android.graphics.drawable.GradientDrawable();
        rBg.setCornerRadius(itemRadius);
        rBg.setColor(Color.TRANSPARENT);
        menuResetIcon.setBackground(rBg);
        menuResetIcon.setOnClickListener(v -> {
            ReorderHost h = menuHost;
            if (h != null) h.onMenuResetIcon();
        });

        menuRename = new TextView(this);
        menuRename.setText(R.string.menu_rename);
        menuRename.setTextColor(Color.WHITE);
        menuRename.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        menuRename.setTypeface(InterFonts.medium());
        menuRename.setGravity(Gravity.CENTER);
        menuRename.setPadding(dp(20), dp(11), dp(20), dp(11));
        menuRename.setClickable(true);
        menuRename.setFocusable(false);
        menuRename.setContentDescription(getString(R.string.cd_rename_app));
        android.graphics.drawable.GradientDrawable nBg =
                new android.graphics.drawable.GradientDrawable();
        nBg.setCornerRadius(itemRadius);
        nBg.setColor(Color.TRANSPARENT);
        menuRename.setBackground(nBg);
        menuRename.setOnClickListener(v -> {
            ReorderHost h = menuHost;
            if (h != null) h.onMenuRename();
        });

        menuUninstall = new TextView(this);
        menuUninstall.setText(R.string.menu_uninstall);
        menuUninstall.setTextColor(0xFFFF6B6B);
        menuUninstall.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        menuUninstall.setTypeface(InterFonts.medium());
        menuUninstall.setGravity(Gravity.CENTER);
        menuUninstall.setPadding(dp(20), dp(11), dp(20), dp(11));
        menuUninstall.setClickable(true);
        menuUninstall.setFocusable(false);
        menuUninstall.setContentDescription(getString(R.string.cd_uninstall_app));
        android.graphics.drawable.GradientDrawable uBg =
                new android.graphics.drawable.GradientDrawable();
        uBg.setCornerRadius(itemRadius);
        uBg.setColor(Color.TRANSPARENT);
        menuUninstall.setBackground(uBg);
        menuUninstall.setOnClickListener(v -> {
            ReorderHost h = menuHost;
            if (h != null) h.onMenuUninstall();
        });

        menuAppInfo = new TextView(this);
        menuAppInfo.setText(R.string.menu_app_info);
        menuAppInfo.setTextColor(Color.WHITE);
        menuAppInfo.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        menuAppInfo.setTypeface(InterFonts.medium());
        menuAppInfo.setGravity(Gravity.CENTER);
        menuAppInfo.setPadding(dp(20), dp(11), dp(20), dp(11));
        menuAppInfo.setClickable(true);
        menuAppInfo.setFocusable(false);
        menuAppInfo.setContentDescription(getString(R.string.cd_open_app_info));
        android.graphics.drawable.GradientDrawable iBg =
                new android.graphics.drawable.GradientDrawable();
        iBg.setCornerRadius(itemRadius);
        iBg.setColor(Color.TRANSPARENT);
        menuAppInfo.setBackground(iBg);
        menuAppInfo.setOnClickListener(v -> {
            ReorderHost h = menuHost;
            if (h != null) h.onMenuAppInfo();
        });

        menuMove = new TextView(this);
        menuMove.setText(R.string.menu_move);
        menuMove.setTextColor(Color.WHITE);
        menuMove.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        menuMove.setTypeface(InterFonts.medium());
        menuMove.setGravity(Gravity.CENTER);
        menuMove.setPadding(dp(20), dp(11), dp(20), dp(11));
        menuMove.setClickable(true);
        menuMove.setFocusable(false);
        menuMove.setContentDescription(getString(R.string.cd_move_app_position));
        android.graphics.drawable.GradientDrawable mBg =
                new android.graphics.drawable.GradientDrawable();
        mBg.setCornerRadius(itemRadius);
        mBg.setColor(Color.TRANSPARENT);
        menuMove.setBackground(mBg);
        menuMove.setOnClickListener(v -> {
            ReorderHost h = menuHost;
            if (h != null) h.onMenuMove();
        });

        // Dividers removed — the rounded-pill selection state is enough to
        // separate items visually, and removing them gives a cleaner
        // menu with no horizontal noise.
        //
        // Adaptive width: each item fills the column (MATCH_PARENT) and the
        // column wraps its widest label, floored at MENU_MIN_WIDTH_DP. This
        // replaces the old hard dp(140) per-item width so a long localized
        // label ("Change icon") is no longer clipped and a short menu is no
        // longer padded with dead space. Screen-edge clamping happens in
        // showContextMenu via measured width.
        menuCol.setMinimumWidth(EdgeGlassStyle.dp(density, EdgeGlassStyle.MENU_MIN_WIDTH_DP));
        final int rowGap = EdgeGlassStyle.dp(density, EdgeGlassStyle.ROW_GAP_DP);
        final int MP = android.widget.LinearLayout.LayoutParams.MATCH_PARENT;
        android.widget.LinearLayout.LayoutParams itemLp0 =
                new android.widget.LinearLayout.LayoutParams(MP, WRAP);
        itemLp0.bottomMargin = rowGap;
        android.widget.LinearLayout.LayoutParams itemLpChange =
                new android.widget.LinearLayout.LayoutParams(MP, WRAP);
        itemLpChange.bottomMargin = rowGap;
        android.widget.LinearLayout.LayoutParams itemLpReset =
                new android.widget.LinearLayout.LayoutParams(MP, WRAP);
        itemLpReset.bottomMargin = rowGap;
        android.widget.LinearLayout.LayoutParams itemLpRename =
                new android.widget.LinearLayout.LayoutParams(MP, WRAP);
        itemLpRename.bottomMargin = rowGap;
        android.widget.LinearLayout.LayoutParams itemLp =
                new android.widget.LinearLayout.LayoutParams(MP, WRAP);
        itemLp.bottomMargin = rowGap;
        menuCol.addView(menuHide, itemLp0);
        menuCol.addView(menuChangeIcon, itemLpChange);
        menuCol.addView(menuResetIcon, itemLpReset);
        menuCol.addView(menuRename, itemLpRename);
        android.widget.LinearLayout.LayoutParams itemLp2 =
                new android.widget.LinearLayout.LayoutParams(MP, WRAP);
        itemLp2.bottomMargin = rowGap;
        // App info above Uninstall, so the red row is the last app action.
        menuCol.addView(menuAppInfo,   itemLp2);
        menuCol.addView(menuUninstall, itemLp);
        menuCol.addView(menuMove,      new android.widget.LinearLayout.LayoutParams(MP, WRAP));

        menuOverlay.addView(menuCol, new FrameLayout.LayoutParams(WRAP, WRAP));
        r.addView(menuOverlay);
    }

    void showContextMenu(View cell) {
        if (menuOverlay == null || menuHide == null || menuChangeIcon == null
                || menuResetIcon == null || menuRename == null || menuUninstall == null
                || menuAppInfo == null || menuMove == null) return;
        // TV inputs and pinned shortcuts support the same local icon and name
        // customization as apps. Neither is an installed package, so App info
        // is hidden; an input can't be removed, a shortcut's Uninstall row
        // becomes Remove (unpin).
        ReorderHost host = menuHost;
        boolean inputMode = host != null && host.menuAppIsInput();
        boolean shortcutMode = host != null && host.menuAppIsShortcut();
        menuHasCustomIcon = host != null && host.menuAppHasCustomIcon();
        menuChangeIcon.setVisibility(View.VISIBLE);
        menuResetIcon.setVisibility(menuHasCustomIcon ? View.VISIBLE : View.GONE);
        menuRename.setVisibility(View.VISIBLE);
        menuUninstall.setVisibility(inputMode ? View.GONE : View.VISIBLE);
        menuUninstall.setText(shortcutMode ? R.string.menu_remove_shortcut : R.string.menu_uninstall);
        paintUninstall(false);
        menuUninstall.setContentDescription(getString(
                shortcutMode ? R.string.cd_remove_shortcut : R.string.cd_uninstall_app));
        menuAppInfo.setVisibility(inputMode || shortcutMode ? View.GONE : View.VISIBLE);
        menuMove.setVisibility(host == null || host.menuAllowsMove() ? View.VISIBLE : View.GONE);
        cell.getLocationOnScreen(menuCellLoc);
        FrameLayout r = root; if (r == null) return;
        r.getLocationOnScreen(menuRootLoc);
        // Anchor to the cell's LAYOUT centre (where it ends up after the
        // reorder-swap slide), not its current visual centre. The slide sets
        // translationX = slidePx and animates back to 0 — getLocationOnScreen
        // returns the post-translation visual position. If we anchored there,
        // the menu would stick at the OLD cell position while the cell slides
        // into the NEW one, ending up offset to one side of the moving icon.
        // By subtracting translationX we anchor to the destination so the
        // cell glides INTO the menu and they remain aligned.
        // Scale is also applied around the centre pivot, so the layout centre
        // = visual_top_left + width * scaleX / 2 (positionRing uses the same
        // formula for the focus halo).
        float sx = cell.getScaleX();
        float tx = cell.getTranslationX();
        float ty = cell.getTranslationY();
        int cellCx    = (menuCellLoc[0] - menuRootLoc[0])
                      + Math.round(cell.getWidth() * sx / 2f)
                      - Math.round(tx);
        int cellRelY  = (menuCellLoc[1] - menuRootLoc[1])
                      - Math.round(ty);   // cell visual top in root coords, un-translated

        int rW = r.getWidth()  > 0 ? r.getWidth()  : screenW;
        int rH = r.getHeight() > 0 ? r.getHeight() : screenH;
        menuOverlay.measure(
                View.MeasureSpec.makeMeasureSpec(rW, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(rH, View.MeasureSpec.AT_MOST));
        int mw = menuOverlay.getMeasuredWidth();
        int mh = menuOverlay.getMeasuredHeight();

        int iconTopInRoot = cellRelY + (int)(cachedIcyOffset - bannerHpx / 2f);
        int iconBotInRoot = iconTopInRoot + bannerHpx;

        // Prefer above the icon; fall back to below if it would clip the top
        int menuY = iconTopInRoot - dp(6) - mh;
        boolean menuAbove = true;
        if (menuY < dp(8)) {
            menuY = iconBotInRoot + dp(6);
            menuAbove = false;
        }
        // Clamp so it never escapes the bottom either
        menuY = Math.min(menuY, r.getHeight() - mh - dp(8));
        menuY = Math.max(menuY, dp(8));

        int menuX = cellCx - mw / 2;
        menuX = Math.max(dp(8), Math.min(menuX, r.getWidth() - mw - dp(8)));

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) menuOverlay.getLayoutParams();
        lp.leftMargin = menuX; lp.topMargin = menuY;
        // LEFT, not START: menuX is a screen x, and in a right-to-left
        // language START is the right edge, which ignores leftMargin (F10).
        //noinspection RtlHardcoded
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        menuOverlay.setLayoutParams(lp);

        // Pivot: anchor the scale-up at the edge facing the icon so the menu
        // appears to "pop out" of the focused cell rather than inflate from
        // its own centre. Pivot X tracks the icon's horizontal centre relative
        // to the overlay so off-centre menus (clamped to screen edge) still
        // grow toward the right place.
        float pivotX = (cellCx - menuX);
        pivotX = Math.max(0f, Math.min(pivotX, mw));
        menuOverlay.setPivotX(pivotX);
        menuOverlay.setPivotY(menuAbove ? mh : 0f);

        boolean wasVisible = menuOverlay.getVisibility() == View.VISIBLE;
        menuOverlay.animate().cancel();
        menuOverlay.setVisibility(View.VISIBLE);
        if (!wasVisible) {
            menuOverlay.setAlpha(0f);
            menuOverlay.setScaleX(0.9f);
            menuOverlay.setScaleY(0.9f);
            menuOverlay.animate()
                    .alpha(1f)
                    .scaleX(1f).scaleY(1f)
                    .setDuration(150)
                    .setInterpolator(MENU_IN)
                    .withLayer()
                    .start();
        } else {
            // Already visible (e.g. re-anchored after a reorder swap) — just
            // make sure the transform is at rest.
            menuOverlay.setAlpha(1f);
            menuOverlay.setScaleX(1f);
            menuOverlay.setScaleY(1f);
        }
        updateMenuHighlight();
    }

    void hideContextMenu() {
        if (menuOverlay == null) return;
        if (menuOverlay.getVisibility() != View.VISIBLE) return;
        final FrameLayout fm = menuOverlay;
        fm.animate().cancel();
        fm.animate()
                .alpha(0f)
                .scaleX(0.9f).scaleY(0.9f)
                .setDuration(90)
                .setInterpolator(MENU_OUT)
                .withLayer()
                .withEndAction(() -> {
                    if (fm != menuOverlay) return;
                    // Guard against the cancellation race: showContextMenu
                    // cancels the in-flight fade-out, which on some Android
                    // versions still runs withEndAction. Only commit GONE if
                    // the fade actually reached its near-zero target.
                    if (fm.getAlpha() > 0.05f) return;
                    fm.setVisibility(View.GONE);
                    // Reset transform so the next show() starts from a known state.
                    fm.setAlpha(1f);
                    fm.setScaleX(1f);
                    fm.setScaleY(1f);
                })
                .start();
    }

    /** Context-menu rows in top→bottom visual order. {@link #menuNavSel} walks
     *  these, skipping rows {@link #showContextMenu} hid, so UP/DOWN
     *  navigation lives in one place instead of in both cell key handlers. */
    private static final int[] MENU_ROWS = {
            RecyclingShelfView.MENU_HIDE, RecyclingShelfView.MENU_CHANGE_ICON,
            RecyclingShelfView.MENU_RESET_ICON, RecyclingShelfView.MENU_RENAME,
            RecyclingShelfView.MENU_APP_INFO, RecyclingShelfView.MENU_UNINSTALL,
            RecyclingShelfView.MENU_MOVE };

    private View menuRowView(int row) {
        switch (row) {
            case RecyclingShelfView.MENU_HIDE:        return menuHide;
            case RecyclingShelfView.MENU_CHANGE_ICON: return menuChangeIcon;
            case RecyclingShelfView.MENU_RESET_ICON:  return menuResetIcon;
            case RecyclingShelfView.MENU_RENAME:      return menuRename;
            case RecyclingShelfView.MENU_UNINSTALL:   return menuUninstall;
            case RecyclingShelfView.MENU_APP_INFO:    return menuAppInfo;
            case RecyclingShelfView.MENU_MOVE:        return menuMove;
            default:                                  return null;
        }
    }

    /** Next visible menu selection, wrapping from the last row to the first
     *  and back. */
    private int menuNavSel(int cur, int dir) {
        int idx = 0;
        for (int i = 0; i < MENU_ROWS.length; i++) if (MENU_ROWS[i] == cur) { idx = i; break; }
        for (int step = 0; step < MENU_ROWS.length; step++) {
            idx = Math.floorMod(idx + dir, MENU_ROWS.length);
            View row = menuRowView(MENU_ROWS[idx]);
            if (row != null && row.getVisibility() == View.VISIBLE) return MENU_ROWS[idx];
        }
        return cur;
    }

    /** First selection when Move is hidden: the row above Move, but never
     *  Uninstall, so one OK on a fresh menu can't start an uninstall. */
    private int menuStartWithoutMove() {
        int sel = menuNavSel(RecyclingShelfView.MENU_MOVE, -1);
        if (sel == RecyclingShelfView.MENU_UNINSTALL) {
            int above = menuNavSel(sel, -1);
            if (above != RecyclingShelfView.MENU_MOVE) sel = above;
        }
        return sel;
    }

    void updateMenuHighlight() {
        ReorderHost h = menuHost; if (h == null) return;
        if (menuHide == null || menuChangeIcon == null || menuResetIcon == null
                || menuRename == null || menuUninstall == null
                || menuAppInfo == null || menuMove == null) return;
        int sel = h.menuSelection();
        // Bright frosted-white pill for the selected item, mirroring the
        // toolbar buttons & keymap rows. The selected item's text inverts
        // to dark for contrast; Uninstall keeps its red identity.
        final int hlWhite = EdgeGlassStyle.SELECTED_PILL;
        setMenuItemBg(menuHide,       sel == RecyclingShelfView.MENU_HIDE        ? hlWhite : EdgeGlassStyle.ROW_IDLE_BG);
        setMenuItemBg(menuChangeIcon, sel == RecyclingShelfView.MENU_CHANGE_ICON ? hlWhite : EdgeGlassStyle.ROW_IDLE_BG);
        setMenuItemBg(menuResetIcon,  sel == RecyclingShelfView.MENU_RESET_ICON  ? hlWhite : EdgeGlassStyle.ROW_IDLE_BG);
        setMenuItemBg(menuRename,     sel == RecyclingShelfView.MENU_RENAME      ? hlWhite : EdgeGlassStyle.ROW_IDLE_BG);
        setMenuItemBg(menuUninstall,  sel == RecyclingShelfView.MENU_UNINSTALL   ? hlWhite : EdgeGlassStyle.ROW_IDLE_BG);
        setMenuItemBg(menuAppInfo,    sel == RecyclingShelfView.MENU_APP_INFO    ? hlWhite : EdgeGlassStyle.ROW_IDLE_BG);
        setMenuItemBg(menuMove,       sel == RecyclingShelfView.MENU_MOVE        ? hlWhite : EdgeGlassStyle.ROW_IDLE_BG);
        menuHide      .setTextColor(sel == RecyclingShelfView.MENU_HIDE        ? EdgeGlassStyle.SELECTED_TEXT : 0xCCFFFFFF);
        menuChangeIcon.setTextColor(sel == RecyclingShelfView.MENU_CHANGE_ICON ? EdgeGlassStyle.SELECTED_TEXT : 0xCCFFFFFF);
        menuResetIcon .setTextColor(sel == RecyclingShelfView.MENU_RESET_ICON  ? EdgeGlassStyle.SELECTED_TEXT : 0xCCFFFFFF);
        menuRename    .setTextColor(sel == RecyclingShelfView.MENU_RENAME      ? EdgeGlassStyle.SELECTED_TEXT : 0xCCFFFFFF);
        paintUninstall(sel == RecyclingShelfView.MENU_UNINSTALL);
        menuAppInfo   .setTextColor(sel == RecyclingShelfView.MENU_APP_INFO    ? EdgeGlassStyle.SELECTED_TEXT : 0xCCFFFFFF);
        menuMove      .setTextColor(sel == RecyclingShelfView.MENU_MOVE        ? EdgeGlassStyle.SELECTED_TEXT : 0xCCFFFFFF);
    }

    /** Uninstall keeps its red identity on the leading glyph only; the
     *  words use the menu's text palette (white idle, dark on the selected
     *  pill), so the menu fill is capped by white text alone (TvGlass). */
    private void paintUninstall(boolean selected) {
        TextView v = menuUninstall;
        if (v == null) return;
        CharSequence t = v.getText();
        if (t == null || t.length() == 0) return;
        android.text.SpannableString s = new android.text.SpannableString(t.toString());
        s.setSpan(new android.text.style.ForegroundColorSpan(selected
                        ? EdgeGlassStyle.DESTRUCTIVE_SEL : EdgeGlassStyle.DESTRUCTIVE_IDLE),
                0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        v.setText(s);
        v.setTextColor(selected ? EdgeGlassStyle.SELECTED_TEXT : TvGlass.MENU_TEXT);
    }

    /** Updates the colour of an item's existing rounded GradientDrawable
     *  background WITHOUT replacing it (which is what setBackgroundColor
     *  would do, losing the corner radius). Falls back to a fresh rounded
     *  drawable if the item somehow lost its background. */
    private void setMenuItemBg(TextView tv, int color) {
        android.graphics.drawable.Drawable d = tv.getBackground();
        if (d instanceof android.graphics.drawable.GradientDrawable) {
            ((android.graphics.drawable.GradientDrawable) d).setColor(color);
            return;
        }
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(EdgeGlassStyle.rowRadiusPx(density));
        g.setColor(color);
        tv.setBackground(g);
    }

    private View buildNetBtn(int sz) {
        View v = new View(this) {
            // Network status pill, using Material Symbols Rounded icons:
            //   • Wi-Fi connected  → "wifi"
            //   • not connected    → "wifi_off" (the slashed mark)
            //   • Ethernet         → "settings_ethernet"
            // Short-press opens network settings.
            //
            // Colour rule: no plate when idle (the mark floats over the
            // wallpaper, whole-view alpha lowered); on focus the frosted-white
            // plate + rim returns as the selection indicator and the mark
            // inverts to dark.
            private final Paint bgFocus = makeBgFocusPaint();
            private final Paint rim     = makeRimPaint();
            private final android.graphics.drawable.Drawable icWifi    = loadPillIcon(R.drawable.ic_net_wifi);
            private final android.graphics.drawable.Drawable icWifiOff = loadPillIcon(R.drawable.ic_net_wifi_off);
            private final android.graphics.drawable.Drawable icEth     = loadPillIcon(R.drawable.ic_net_ethernet);
            @Override protected void onDraw(Canvas c) {
                int w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                boolean focused = isFocused();
                float scale = focused ? 1f : 0.86f;
                float cx = w / 2f, cy = h / 2f;
                float r = Math.min(cx, cy) * scale;
                if (focused) {
                    c.drawCircle(cx, cy, r, bgFocus);
                    c.drawCircle(cx, cy, r - rim.getStrokeWidth() / 2f, rim);
                }
                android.graphics.drawable.Drawable ic =
                        netState == NET_ETHERNET ? icEth
                        : netState == NET_WIFI   ? icWifi
                        : icWifiOff;
                drawPillIcon(c, ic, cx, cy, r, focused);
            }
        };
        applyPillStyle(v);
        v.setOnClickListener(view -> openNetSettings());
        // Short-press → WiFi / network settings. (The long-press → Bluetooth
        // shortcut was removed in v1.5.x: it was unreliable across TV ROMs —
        // the accessory-pairing activity name varies and many boxes resolved
        // none of them — so it read as a dead gesture. WiFi long-press is now
        // unbound.)
        v.setAlpha(0.6f);   // dimmed when idle; brightens to full on focus
        v.setOnFocusChangeListener((view, f) -> {
            view.animate().cancel();
            view.animate().scaleX(f ? BTN_FOCUS_SCALE : 1f).scaleY(f ? BTN_FOCUS_SCALE : 1f)
                    .alpha(f ? 1f : 0.6f)
                    .setDuration(100).setInterpolator(FOCUS_EASE).start();
            view.invalidate();
        });
        v.setOnKeyListener((view, kc, ev) -> {
            if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
            switch (kc) {
                // DPAD_CENTER / ENTER / BUTTON_A intentionally NOT
                // intercepted here. Letting them fall through preserves
                // the platform's short-click on key UP. Long-press is
                // unbound (see comment above) so there is no
                // OnLongClickListener to compete with.
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    // WiFi is the leftmost-in-cluster button now (v1.3.3
                    // swap). Its DOWN lands on the FIRST shelf cell so
                    // the d-pad model "below me is the cell visually
                    // under me" stays consistent — first cell sits
                    // furthest left, gear pill is at the right edge.
                    RecyclingShelfView sd = shelf;
                    if (sd != null) sd.requestFocusOnIndex(0);
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    // With the BT pill present it is WiFi's left neighbour;
                    // land on it. Without it (BT-less box) WiFi is the
                    // leftmost pill and LEFT wraps to the last shelf cell —
                    // symmetric with the gear's RIGHT-wraps-to-first behaviour.
                    View btLeft = btBtn;
                    if (btLeft != null) { btLeft.requestFocus(); return true; }
                    RecyclingShelfView sl = shelf;
                    if (sl != null) sl.requestFocusOnIndex(sl.lastIndex());
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    // Gear is the only neighbour to the right.
                    View mb = mapperBtnView;
                    if (mb != null) { mb.requestFocus(); return true; }
                    RecyclingShelfView sr = shelf;
                    if (sr != null) sr.requestFocusOnIndex(0);
                    return true;
                default: return false;
            }
        });
        return v;
    }

    /** BT status pill — the leftmost toolbar pill, present only on
     *  devices with a Bluetooth radio. Same look and focus behaviour as
     *  {@link #buildNetBtn}. Icons are Material Symbols Rounded:
     *  "bluetooth_connected" when a device is connected, "bluetooth" when the
     *  adapter is on with nothing connected, "bluetooth_disabled" when it is
     *  off. OK opens the Bluetooth page of the settings sheet
     *  ({@link #onBtPillPressed}), which lists and pairs devices
     *  ({@link BluetoothPages}). */
    private View buildBtBtn(int sz) {
        View v = new View(this) {
            private final Paint bgFocus = makeBgFocusPaint();
            private final Paint rim     = makeRimPaint();
            private final android.graphics.drawable.Drawable icBt     = loadPillIcon(R.drawable.ic_bt);
            private final android.graphics.drawable.Drawable icBtConn = loadPillIcon(R.drawable.ic_bt_connected);
            private final android.graphics.drawable.Drawable icBtOff  = loadPillIcon(R.drawable.ic_bt_off);
            @Override protected void onDraw(Canvas c) {
                int w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                boolean focused = isFocused();
                float scale = focused ? 1f : 0.86f;
                float cx = w / 2f, cy = h / 2f;
                float r = Math.min(cx, cy) * scale;
                if (focused) {
                    c.drawCircle(cx, cy, r, bgFocus);
                    c.drawCircle(cx, cy, r - rim.getStrokeWidth() / 2f, rim);
                }
                android.graphics.drawable.Drawable ic =
                        !btOn       ? icBtOff
                        : btConnected ? icBtConn
                        : icBt;
                drawPillIcon(c, ic, cx, cy, r, focused);
            }
        };
        applyPillStyle(v);
        v.setOnClickListener(view -> {
            view.playSoundEffect(SoundEffectConstants.CLICK);
            onBtPillPressed();
        });
        v.setAlpha(0.6f);   // dimmed when idle; brightens to full on focus
        v.setOnFocusChangeListener((view, f) -> {
            view.animate().cancel();
            view.animate().scaleX(f ? BTN_FOCUS_SCALE : 1f).scaleY(f ? BTN_FOCUS_SCALE : 1f)
                    .alpha(f ? 1f : 0.6f)
                    .setDuration(100).setInterpolator(FOCUS_EASE).start();
            view.invalidate();
        });
        v.setOnKeyListener((view, kc, ev) -> {
            if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
            switch (kc) {
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    // Leftmost pill → first shelf cell (the cell visually below
                    // it), consistent with the WiFi pill's old DOWN target.
                    RecyclingShelfView sd = shelf;
                    if (sd != null) sd.requestFocusOnIndex(0);
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    // Leftmost in the cluster — wrap to the last shelf cell,
                    // the role the WiFi pill held before BT was inserted.
                    RecyclingShelfView sl = shelf;
                    if (sl != null) sl.requestFocusOnIndex(sl.lastIndex());
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    // WiFi is BT's right neighbour.
                    View nb = netBtn; if (nb != null) { nb.requestFocus(); return true; }
                    RecyclingShelfView sr = shelf;
                    if (sr != null) sr.requestFocusOnIndex(0);
                    return true;
                default: return false;
            }
        });
        return v;
    }

    /** Third toolbar pill — opens the unified settings panel (which
     *  hosts hide-apps / button-shortcuts / wallpaper / system-settings /
     *  show-clock toggle as a vertical row list). Matches the netBtn glass
     *  aesthetic exactly: dark idle plate, frosted-white focused plate,
     *  glyph inverts on focus. The icon is a gear (universal "settings"
     *  symbol). Drawn entirely with Canvas primitives — zero new
     *  resources.
     *
     *  <p>Long-press opens system Settings directly (the most common
     *  destination from the panel). Short-press opens the panel as the
     *  discoverable, full-menu entry point. */
    private View buildMapperBtn(int sz) {
        View v = new View(this) {
            // The fill paint owns one Paint instance reused across every
            // gear draw — no per-frame allocation. The bg / rim paints
            // are factory-built (shared style with the rest of the
            // toolbar pills) and untouched by drawGearGlyph.
            private final Paint fill      = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint bgFocus   = makeBgFocusPaint();
            private final Paint rim       = makeRimPaint();
            @Override protected void onDraw(Canvas c) {
                int w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                boolean focused = isFocused();
                float scale = focused ? 1f : 0.86f;
                float cx = w / 2f, cy = h / 2f;
                float r = Math.min(cx, cy) * scale;

                // Minimal look: no plate when idle — the gear floats over the
                // wallpaper, full white (GEAR_IDLE_ALPHA, H1B). On
                // focus the frosted-white plate + rim returns as the selection
                // indicator and the gear inverts to dark.
                if (focused) {
                    c.drawCircle(cx, cy, r, bgFocus);
                    c.drawCircle(cx, cy, r - rim.getStrokeWidth() / 2f, rim);
                    ToolbarStyle.drawGearGlyph(c, cx, cy, r,
                            ToolbarStyle.SYMBOL_FOCUSED, bgFocus.getColor(), fill);
                } else {
                    // Idle: a soft dark shadow first so the white cog stays
                    // visible on light / white wallpapers, then the white cog
                    // with a real punched-through centre (CLEAR).
                    float sh = Math.max(1f, density) * 1.5f;
                    ToolbarStyle.drawGearGlyph(c, cx, cy + sh, r,
                            0x59000000, 0x59000000, fill);
                    ToolbarStyle.drawGearGlyph(c, cx, cy, r,
                            ToolbarStyle.SYMBOL_IDLE, 0x00000000, fill);
                }
            }
        };
        applyPillStyle(v);
        v.setOnClickListener(view -> {
            view.playSoundEffect(SoundEffectConstants.CLICK);
            showSettingsPanel();
        });
        // Long-press → general system Settings. The most common
        // destination from the panel and the muscle-memory shortcut
        // moved over from the WiFi pill in v1.3.0. Discoverable via the
        // standard "press and hold" gesture (TV remote: hold
        // DPAD_CENTER; touch: long-press). The short click still opens
        // the unified settings panel — long-press is purely an
        // additional shortcut.
        v.setOnLongClickListener(view -> {
            view.playSoundEffect(SoundEffectConstants.CLICK);
            openSystemSettings();
            return true;
        });
        v.setAlpha(GEAR_IDLE_ALPHA);   // white when idle, as the H1B picture
        v.setOnFocusChangeListener((view, f) -> {
            view.animate().cancel();
            view.animate().scaleX(f ? BTN_FOCUS_SCALE : 1f).scaleY(f ? BTN_FOCUS_SCALE : 1f)
                    .alpha(f ? 1f : GEAR_IDLE_ALPHA)
                    .setDuration(100).setInterpolator(FOCUS_EASE).start();
            view.invalidate();
        });
        v.setOnKeyListener((view, kc, ev) -> {
            if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
            switch (kc) {
                // DPAD_CENTER / ENTER / BUTTON_A intentionally NOT
                // intercepted — letting them fall through preserves the
                // platform's long-press detection (which fires our
                // OnLongClickListener after the system long-press
                // timeout) while still triggering the short
                // OnClickListener on key UP.
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    // Gear is the rightmost button now (v1.3.3 swap).
                    // Down lands on the LAST shelf cell so the d-pad
                    // model "below me is the cell visually under me"
                    // stays consistent — last cell sits at the right
                    // edge, WiFi pill is one stride further left.
                    RecyclingShelfView s = shelf;
                    if (s != null) s.requestFocusOnIndex(s.lastIndex());
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    // WiFi is the only neighbour to the left.
                    View nb = netBtn; if (nb != null) nb.requestFocus(); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    // Rightmost in the toolbar cluster — wrap to the
                    // first shelf cell. Symmetric with the WiFi pill's
                    // LEFT-wraps-to-last-shelf-cell behaviour.
                    RecyclingShelfView sr = shelf;
                    if (sr != null) sr.requestFocusOnIndex(0);
                    return true;
                default: return false;
            }
        });
        return v;
    }

    private android.graphics.drawable.Drawable loadPillIcon(int resId) {
        try {
            android.graphics.drawable.Drawable d = getDrawable(resId);
            return d != null ? d.mutate() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Draw a toolbar-pill icon centred on (cx,cy), sized to the pill radius.
     *  Idle: the same soft drop shadow the gear uses, then white. Focused: dark,
     *  over the frosted plate. */
    private void drawPillIcon(Canvas c, android.graphics.drawable.Drawable d,
                              float cx, float cy, float r, boolean focused) {
        if (d == null) return;
        int half = Math.round(r * 0.62f);
        int l = Math.round(cx) - half, t = Math.round(cy) - half;
        d.setBounds(l, t, l + 2 * half, t + 2 * half);
        if (!focused) {
            float sh = Math.max(1f, density) * 1.5f;
            c.save();
            c.translate(0f, sh);
            d.setTint(0x59000000);
            d.draw(c);
            c.restore();
            d.setTint(ToolbarStyle.SYMBOL_IDLE);
        } else {
            d.setTint(ToolbarStyle.SYMBOL_FOCUSED);
        }
        d.draw(c);
    }

    /** Common toolbar-pill setup is centralised in {@link ToolbarStyle}.
     *  This wrapper exists only so the button-construction call sites
     *  (which call {@code applyPillStyle(v)} unqualified) stay tidy. The
     *  body is a one-liner forwarding to the shared helper. */
    private void applyPillStyle(View v) {
        ToolbarStyle.applyPillStyle(v);
    }

    /** Idle button background — dark glass that reads on any wallpaper. */
    private Paint makeBgIdlePaint() {
        return ToolbarStyle.makeBgIdlePaint();
    }

    /** Focused button background — frosted near-white that lifts the symbol
     *  via inversion. This is the "selected pill" effect. */
    private Paint makeBgFocusPaint() {
        return ToolbarStyle.makeBgFocusPaint();
    }

    /** Hairline inner rim that defines the glass plate edge in any state.
     *  Stroke width is 1 dp scaled by the activity's cached density. */
    private Paint makeRimPaint() {
        return ToolbarStyle.makeRimPaint(density);
    }

    private void openNetSettings() {
        String[] actions = { Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS };
        for (String a : actions) {
            if (startUsable(new Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return;
        }
        showError(getString(R.string.toast_no_network_settings));
    }

    /** Android TV's Settings app (AOSP TvSettings, Android 14 included) has no
     *  handler for {@link Settings#ACTION_BLUETOOTH_SETTINGS}; its Bluetooth
     *  pairing screen is reached via CONNECT_INPUT instead. Some ROMs alias the
     *  Bluetooth action onto the main Settings activity, so it only counts when
     *  it resolves somewhere other than plain Settings. */
    private static final String ACTION_TV_CONNECT_INPUT =
            "com.google.android.intent.action.CONNECT_INPUT";

    private void openBtSettings() {
        java.util.List<Intent> chain = new java.util.ArrayList<>();
        if (hasBtSettingsScreen()) chain.add(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        chain.add(new Intent(ACTION_TV_CONNECT_INPUT));
        chain.add(new Intent(Settings.ACTION_SETTINGS));
        launchFirst(chain);
    }

    /** True when the Bluetooth settings action leads to its own screen, not
     *  the Settings home page or the TV pairing screen the panel already
     *  offers through Pair new device. */
    private boolean hasBtSettingsScreen() {
        PackageManager pm = getPackageManager();
        ComponentName bt = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS).resolveActivity(pm);
        if (bt == null) return false;
        return !bt.equals(new Intent(Settings.ACTION_SETTINGS).resolveActivity(pm))
                && !bt.equals(new Intent(ACTION_TV_CONNECT_INPUT).resolveActivity(pm));
    }

    private static final String TV_SETTINGS_PKG = "com.android.tv.settings";
    private static final ComponentName TV_ACCESSORY_PAGE = new ComponentName(TV_SETTINGS_PKG,
            TV_SETTINGS_PKG + ".accessories.BluetoothAccessoryActivity");

    /** Android TV Settings' own page for one paired device (rename, unpair,
     *  battery). Its sub-screens load the icon id we pass from Settings' own
     *  resources and crash on 0, so the page only counts when that id
     *  resolves. */
    private boolean hasDeviceSettingsScreen() {
        ActivityInfo ai;
        try {
            ai = getPackageManager().getActivityInfo(TV_ACCESSORY_PAGE, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
        if (!ai.exported || !ai.enabled) return false;
        if (ai.permission != null
                && checkSelfPermission(ai.permission) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return tvSettingsDeviceIcon() != 0;
    }

    @android.annotation.SuppressLint("DiscouragedApi")
    private int tvSettingsDeviceIcon() {
        try {
            Resources r = getPackageManager().getResourcesForApplication(TV_SETTINGS_PKG);
            for (String n : new String[] { "ic_bluetooth", "ic_qs_bluetooth_not_connected" }) {
                int id = r.getIdentifier(n, "drawable", TV_SETTINGS_PKG);
                if (id != 0) return id;
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    private void openDeviceSettings(android.bluetooth.BluetoothDevice device, String name) {
        Intent i = new Intent()
                .setComponent(TV_ACCESSORY_PAGE)
                .putExtra("accessory_address", device.getAddress())
                .putExtra("accessory_name", name)
                .putExtra("accessory_icon_res", tvSettingsDeviceIcon())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (Exception e) {
            openSystemSettings();
        }
    }

    /** System pairing screen, used where the panel can't scan itself
     *  (Android 11 and older, or Nearby devices denied). */
    private void openBtPairing() {
        java.util.List<Intent> chain = new java.util.ArrayList<>();
        chain.add(new Intent(ACTION_TV_CONNECT_INPUT));
        chain.add(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        chain.add(new Intent(Settings.ACTION_SETTINGS));
        launchFirst(chain);
    }

    private void launchFirst(java.util.List<Intent> chain) {
        for (Intent i : chain) {
            if (startUsable(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return;
        }
        showError(getString(R.string.toast_no_bluetooth_settings));
    }

    /** Open the device's general system Settings. Bound to the WiFi
     *  pill's long-press so the most-needed-second-tier shortcut is
     *  one gesture away from the most-used first-tier shortcut. Falls
     *  back to a toast if the device has no Settings activity (very
     *  unusual, mostly stripped Android Auto / kiosk ROMs). */
    private void openSystemSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
            showError(getString(R.string.toast_no_settings));
        }
    }

    /** Register a default-network callback so the WiFi pill glyph tracks
     *  connect / disconnect live. Idempotent. ACCESS_NETWORK_STATE (a normal
     *  install-time permission) gates this; on a denial / stripped ROM the
     *  try/catch leaves the glyph in its last (default outline) state. */
    private void registerNetworkCallback() {
        if (netCallback != null) return;
        try {
            connMgr = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (connMgr == null) return;
            netCallback = new android.net.ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(android.net.Network n) { postNetRefresh(); }
                @Override public void onLost(android.net.Network n) { postNetRefresh(); }
                @Override public void onCapabilitiesChanged(
                        android.net.Network n, android.net.NetworkCapabilities caps) { postNetRefresh(); }
            };
            connMgr.registerDefaultNetworkCallback(netCallback);
        } catch (Exception ignored) { netCallback = null; }
    }

    private void unregisterNetworkCallback() {
        if (connMgr != null && netCallback != null) {
            try { connMgr.unregisterNetworkCallback(netCallback); } catch (Exception ignored) { }
        }
        netCallback = null;
    }

    private void postNetRefresh() { uiHandler.post(this::refreshNetState); }

    /** Recompute network-type state; repaint the pill only on a change. */
    private void refreshNetState() {
        int s = computeNetState();
        if (s != netState) {
            netState = s;
            View nb = netBtn;
            if (nb != null) nb.invalidate();
            updateStatusBubble();
            refreshControlCenter();
        }
    }

    /** Classify the active network as Ethernet, Wi-Fi, or none. Ethernet is
     *  checked first so a wired TV box shows the port glyph even if a Wi-Fi
     *  radio is also up; falls back to Wi-Fi, then none. A cellular / other
     *  transport reads as {@link #NET_NONE} (this launcher's pill speaks only
     *  Wi-Fi / Ethernet, which covers the TV domain). */
    private int computeNetState() {
        try {
            android.net.ConnectivityManager cm = (connMgr != null) ? connMgr
                    : (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return NET_NONE;
            android.net.Network n = cm.getActiveNetwork();
            if (n == null) return NET_NONE;
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null) return NET_NONE;
            if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))
                return NET_ETHERNET;
            if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI))
                return NET_WIFI;
            return NET_NONE;
        } catch (Exception e) {
            return NET_NONE;
        }
    }

    /** Register the ACL + adapter-state receiver so the BT pill tracks
     *  connect / disconnect / power live. No-op when the device has no BT
     *  radio or the pill was not built. Idempotent. BLUETOOTH_CONNECT (API 31+)
     *  / BLUETOOTH (≤30) gates the reads; on a denial / stripped ROM the
     *  try/catch leaves the glyph in its last state. */
    private void registerBtReceiver() {
        if (!hasBluetooth || btReceiver != null) return;
        if (btAdapter() == null) return;
        try {
            btReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context ctx, Intent it) { postBtRefresh(); }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED);
            f.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED);
            f.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED);
            f.addAction(android.bluetooth.BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED);
            f.addAction(android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
            f.addAction(android.bluetooth.BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                f.addAction(android.bluetooth.BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                registerReceiver(btReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else
                registerReceiver(btReceiver, f);
        } catch (SecurityException | IllegalStateException e) {
            btReceiver = null;
        }
    }

    private void unregisterBtReceiver() {
        if (btReceiver != null) {
            try { unregisterReceiver(btReceiver); } catch (Exception ignored) { }
        }
        btReceiver = null;
    }

    private void postBtRefresh() { uiHandler.post(this::refreshBtState); }

    /** Recompute BT power + connection state; repaint the pill only on a change. */
    private void refreshBtState() {
        if (!hasBluetooth) return;
        boolean on = isBtOn();
        boolean conn = on && isBtDeviceConnected();
        if (on != btOn || conn != btConnected) {
            btOn = on;
            btConnected = conn;
            View b = btBtn;
            if (b != null) b.invalidate();
            refreshControlCenter();
        }
    }

    private android.bluetooth.BluetoothAdapter btAdapter() {
        if (btAdapter == null) {
            android.bluetooth.BluetoothManager bm =
                    getSystemService(android.bluetooth.BluetoothManager.class);
            btAdapter = (bm != null) ? bm.getAdapter() : null;
        }
        return btAdapter;
    }

    private boolean isBtOn() {
        android.bluetooth.BluetoothAdapter a = btAdapter();
        if (a == null) return false;
        try {
            return a.isEnabled();
        } catch (SecurityException e) {
            return false;
        }
    }

    /** True when an audio device (headset, A2DP, or LE Audio on API 33+) is
     *  connected. BT remotes and controllers are not counted, so on a TV that
     *  pairs its remote over Bluetooth the pill does not read "connected" all
     *  the time. A state read only: no scan, no bonding. */
    private boolean isBtDeviceConnected() {
        android.bluetooth.BluetoothAdapter a = btAdapter();
        if (a == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                        != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        int[] profiles = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                ? new int[] { android.bluetooth.BluetoothProfile.HEADSET,
                              android.bluetooth.BluetoothProfile.A2DP,
                              android.bluetooth.BluetoothProfile.LE_AUDIO }
                : new int[] { android.bluetooth.BluetoothProfile.HEADSET,
                              android.bluetooth.BluetoothProfile.A2DP };
        try {
            for (int p : profiles) {
                if (a.getProfileConnectionState(p)
                        == android.bluetooth.BluetoothAdapter.STATE_CONNECTED) {
                    return true;
                }
            }
        } catch (RuntimeException e) {
            return false;
        }
        return false;
    }

    /** Bluetooth pill press, and the Control Center's Bluetooth tile, open
     *  the Bluetooth page of the settings sheet. On Android 12+ the page needs
     *  the Nearby devices permission (connect + scan, one prompt), so a press
     *  without it asks first and opens the page once the user answers. */
    private void onBtPillPressed() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                        != PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN)
                        != PackageManager.PERMISSION_GRANTED)) {
            try {
                requestPermissions(new String[] {
                        android.Manifest.permission.BLUETOOTH_CONNECT,
                        android.Manifest.permission.BLUETOOTH_SCAN }, REQ_PERM_BT);
                return;
            } catch (RuntimeException ignored) {
            }
        }
        showBtPage();
    }

    /** Open the settings sheet on the Bluetooth page, over the Control
     *  Center so Back lands there. */
    private void showBtPage() {
        if (destroyed || root == null) return;
        showSettingsPanel();
        SettingsSheet sheet = settingsSheet;
        if (sheet == null || !sheet.isShowing()) return;
        if (BluetoothPages.PAGE_LIST.equals(sheet.pageId())) return;
        if (btPages == null) {
            btPages = new BluetoothPages(this, new BluetoothPages.Host() {
                @Override public SettingsSheet sheet() { return settingsSheet; }
                @Override public void closeSheet() { hideSettingsPanel(); }
                @Override public void openBtSettings() { LauncherActivity.this.openBtSettings(); }
                @Override public void openBtPairing() { LauncherActivity.this.openBtPairing(); }
                @Override public boolean hasBtSettingsScreen() {
                    return LauncherActivity.this.hasBtSettingsScreen();
                }
                @Override public boolean hasDeviceSettingsScreen() {
                    return LauncherActivity.this.hasDeviceSettingsScreen();
                }
                @Override public void openDeviceSettings(
                        android.bluetooth.BluetoothDevice device, String name) {
                    LauncherActivity.this.openDeviceSettings(device, name);
                }
                @Override public void openSystemSettings() {
                    LauncherActivity.this.openSystemSettings();
                }
                @Override public void refreshPill() { refreshBtState(); }
                @Override public void toast(String text) { showToast(text); }
                @Override public void error(String text) { showError(text); }
            });
        }
        sheet.push(btPages.listPage());
    }

    /** Draws only the wallpaper pixels behind it, blurred: the favorites
     *  plate and the settings card use it. Android 12+ blurs the surface in
     *  hardware; API 26–30 draws the tiny pre-blurred preview retained by
     *  WallpaperController. Views above it (app cards, settings rows) stay
     *  sharp. */
    @android.annotation.SuppressLint("NewApi")
    private final class WallpaperBlurView extends View {
        /** Where this view sits on screen, so it draws the wallpaper pixels
         *  that are behind it. */
        private float sourceLeft;
        private float sourceTop;
        /** Re-read {@link #sourceLeft}/{@link #sourceTop} from layout. */
        private final boolean trackLayoutPosition;
        private final float cornerRadius;
        private final Paint legacyPreviewPaint = new Paint(
                Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Rect legacyPreviewSource = new Rect();
        private final RectF legacyPreviewTarget = new RectF();
        private final float blurRadius;
        /** TvGlass material index, or -1 for a caller-set matrix. */
        private int surface = -1;
        /** Extra darken currently applied for text contrast (1 = tvOS fit). */
        float textScale = 1f;
        private Bitmap scaledFor;
        private final Rect scaledRect = new Rect();
        /** Px drawn past the left / right edge (X7 stretch; 0 = off). The
         *  parent must not clip children (root does not). Pre-blurred path
         *  only; the debug live path ignores it. */
        private int stretchLeft, stretchRight;

        void setStretch(int left, int right) {
            if (left == stretchLeft && right == stretchRight) return;
            stretchLeft = Math.max(0, left);
            stretchRight = Math.max(0, right);
            invalidateOutline();
            invalidate();
        }

        /** Favorites plate: a fixed spot on screen. */
        WallpaperBlurView(Context context, float sourceLeft, float sourceTop) {
            this(context, sourceLeft, sourceTop, false, favoritesPlateRadius(),
                    TvGlass.LIVE_BLUR_RADIUS_PX[TvGlass.SOURCE_COARSE]);
            setSurface(TvGlass.PLATE);
        }

        /** Use a TvGlass material: its blur source, gain and offset, plus the
         *  text-contrast darken, recomputed whenever the backdrop changes. */
        void setSurface(int s) {
            surface = s;
            scaledFor = null;
            textScale = 1f;
            setGlassMatrix(TvGlass.matrix(s, 1f));
        }

        /** Find the brightest backdrop pixel under this view in its atlas
         *  region and darken just enough for the surface's text. */
        /** Text surfaces: the material baked per pixel into a small copy of
         *  the source region, capped only where the backdrop is too bright
         *  for the surface's text (TvGlass.textSafeFill). Rebuilt when the
         *  wallpaper or the view's spot changes. Returns null for surfaces
         *  without text (the plate), which keep the plain ColorMatrix. */
        private Bitmap baked;

        private Bitmap updateBaked(Bitmap atlas, Rect src) {
            if (surface < 0 || TvGlass.MATERIALS[surface].textAlpha == 0) return null;
            if (atlas == scaledFor && src.equals(scaledRect) && baked != null) return baked;
            scaledFor = atlas;
            scaledRect.set(src);
            int w = src.width(), h = src.height();
            if (w <= 0 || h <= 0) return null;
            int[] px = new int[w * h];
            atlas.getPixels(px, 0, w, src.left, src.top, w, h);
            float[] stats = TvGlass.bake(surface, px, px.length);
            textScale = stats[0];
            Bitmap old = baked;
            if (old == null || old.getWidth() != w || old.getHeight() != h) {
                baked = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                if (old != null) {
                    final Bitmap dead = old;
                    postOnAnimation(dead::recycle);
                }
            }
            baked.setPixels(px, 0, w, 0, 0, w, h);
            return baked;
        }

        private final Paint bakedPaint = new Paint(
                Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);

        /** Recolor the blurred wallpaper (see {@link LiquidGlass}). One
         *  ColorFilter on the bitmap paint on API 26-30, one extra
         *  RenderEffect stage after the blur on API 31+. */
        void setGlassMatrix(float[] matrix) {
            android.graphics.ColorFilter filter = matrix != null ? LiquidGlass.filter(matrix) : null;
            if (GlassPath.liveBlur()) {
                RenderEffect blur = RenderEffect.createBlurEffect(
                        blurRadius, blurRadius, Shader.TileMode.CLAMP);
                setRenderEffect(filter != null
                        ? RenderEffect.createColorFilterEffect(filter, blur) : blur);
            } else {
                legacyPreviewPaint.setColorFilter(filter);
                invalidate();
            }
        }

        /** {@code trackLayoutPosition}: draw whatever is behind the view
         *  wherever layout puts it (the settings card). Slide animations move
         *  the blurred image along with the card, which is fine for 200 ms. */
        WallpaperBlurView(Context context, float sourceLeft, float sourceTop,
                                  boolean trackLayoutPosition, float cornerRadius, float blurRadius) {
            super(context);
            this.sourceLeft = sourceLeft;
            this.sourceTop = sourceTop;
            this.trackLayoutPosition = trackLayoutPosition;
            this.cornerRadius = cornerRadius;
            this.blurRadius = blurRadius;
            setWillNotDraw(false);
            setClipToOutline(true);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    int width = view.getWidth();
                    int height = view.getHeight();
                    if (width <= 0 || height <= 0) outline.setEmpty();
                    else outline.setRoundRect(-stretchLeft, 0, width + stretchRight,
                            height, cornerRadius);
                }
            });
            if (GlassPath.liveBlur()) {
                setRenderEffect(RenderEffect.createBlurEffect(
                        blurRadius, blurRadius, Shader.TileMode.CLAMP));
            }
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            if (!trackLayoutPosition) return;
            float left = 0f, top = 0f;
            View v = this;
            while (v != null && v != root) {
                left += v.getLeft();
                top += v.getTop();
                v = v.getParent() instanceof View ? (View) v.getParent() : null;
            }
            if (left != sourceLeft || top != sourceTop) {
                sourceLeft = left;
                sourceTop = top;
                invalidate();
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            if (systemWallpaper || GlassPath.hideGlass()) return;
            if (GlassPath.liveBlur()) {
                drawWallpaperSource(canvas, wallpaperBack);
                drawWallpaperSource(canvas, wallpaperFront);
            } else {
                drawLegacyPreview(canvas);
            }
        }

        private void drawLegacyPreview(Canvas canvas) {
            WallpaperController controller = wallpaperCtl;
            Bitmap preview = controller != null ? controller.frostedPreview() : null;
            // Stretch: draw a wider box starting stretchLeft px further left.
            int width = getWidth() + stretchLeft + stretchRight;
            int height = getHeight();
            float sourceLeft = this.sourceLeft - stretchLeft;
            if (preview == null || preview.isRecycled()
                    || getWidth() <= 0 || height <= 0 || screenW <= 0 || screenH <= 0) return;
            int source = surface >= 0 ? TvGlass.MATERIALS[surface].source : TvGlass.SOURCE_COARSE;
            // Region of the atlas for this blur strength, scaled with the
            // atlas if a configuration change resized it.
            int[] r = TvGlass.region(source, screenW, screenH);
            int[] a = WallpaperController.frostedAtlasSize(screenW, screenH);
            float sx = (float) preview.getWidth() / a[0], sy = (float) preview.getHeight() / a[1];
            float rl = r[0] * sx, rt = r[1] * sy;
            float rw = (r[2] - r[0]) * sx, rh = (r[3] - r[1]) * sy;
            float fl = rl + sourceLeft * rw / screenW;
            float ft = rt + sourceTop * rh / screenH;
            float fr = rl + (sourceLeft + width) * rw / screenW;
            float fb = rt + (sourceTop + height) * rh / screenH;
            int left = Math.max(Math.round(rl), Math.min(Math.round(rl + rw) - 1, (int) Math.floor(fl)));
            int top = Math.max(Math.round(rt), Math.min(Math.round(rt + rh) - 1, (int) Math.floor(ft)));
            int right = Math.max(left + 1, Math.min(Math.round(rl + rw), (int) Math.ceil(fr)));
            int bottom = Math.max(top + 1, Math.min(Math.round(rt + rh), (int) Math.ceil(fb)));
            Bitmap text = updateBaked(preview, legacyPreviewSourceFor(left, top, right, bottom));
            // Map the whole-pixel source rect so the fractional view edges
            // land exactly on screen (no 1-preview-pixel drift).
            legacyPreviewSource.set(left, top, right, bottom);
            float pxPerSrcX = width / (fr - fl), pxPerSrcY = height / (fb - ft);
            legacyPreviewTarget.set((left - fl) * pxPerSrcX, (top - ft) * pxPerSrcY,
                    width + (right - fr) * pxPerSrcX, height + (bottom - fb) * pxPerSrcY);
            legacyPreviewTarget.offset(-stretchLeft, 0f);
            if (text != null) {
                canvas.drawBitmap(text, null, legacyPreviewTarget, bakedPaint);
            } else {
                canvas.drawBitmap(preview, legacyPreviewSource,
                        legacyPreviewTarget, legacyPreviewPaint);
            }
        }

        private final Rect textScaleRect = new Rect();

        private Rect legacyPreviewSourceFor(int l, int t, int r, int b) {
            textScaleRect.set(l, t, r, b);
            return textScaleRect;
        }

        private void drawWallpaperSource(Canvas canvas, ImageView source) {
            if (source == null || source.getAlpha() <= 0f) return;
            Drawable drawable = source.getDrawable();
            if (drawable == null) return;
            int originalAlpha = drawable.getAlpha();
            int compositeAlpha = Math.round(originalAlpha * source.getAlpha());
            if (compositeAlpha <= 0) return;
            int save = canvas.save();
            try {
                canvas.translate(-sourceLeft, -sourceTop);
                canvas.concat(source.getImageMatrix());
                drawable.setAlpha(compositeAlpha);
                drawable.draw(canvas);
            } finally {
                drawable.setAlpha(originalAlpha);
                canvas.restoreToCount(save);
            }
        }

        @Override public boolean hasOverlappingRendering() { return false; }
    }

    /** Context-menu glass on the API 26-30 path: the CARD-strength blurred
     *  wallpaper under the menu's on-screen position, through the TvGlass
     *  MENU material (contrast-capped), then the menu rim. Falls back to the
     *  opaque slate when there is no blurred wallpaper (system wallpaper,
     *  first run) or on the live path (round 3 builds that one).
     *  shortcut: tvOS lenses (refracts and magnifies) what is behind the
     *  menu; no lens here, see design/material/SPEC.md. */
    private final class MenuGlassDrawable extends Drawable {
        private final float radius;
        private final Drawable slate;
        private final TvGlassRim rim;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG
                | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final android.graphics.Path clip = new android.graphics.Path();
        private final RectF bounds = new RectF();
        private final Rect src = new Rect();
        private final RectF dst = new RectF();
        private final int[] loc = new int[2];
        private Bitmap scaledFor;
        private Bitmap baked;
        private final Rect scaledRect = new Rect();

        MenuGlassDrawable(float radius) {
            this.radius = radius;
            this.slate = EdgeGlassStyle.makePanelBackground(density);
            this.rim = new TvGlassRim(TvGlass.RIM_MENU, radius);
        }

        @Override protected void onBoundsChange(Rect b) {
            super.onBoundsChange(b);
            slate.setBounds(b);
            rim.setBounds(b);
            bounds.set(b);
            clip.reset();
            clip.addRoundRect(bounds, radius, radius, android.graphics.Path.Direction.CW);
        }

        @Override public void draw(Canvas canvas) {
            WallpaperController controller = wallpaperCtl;
            Bitmap atlas = controller != null ? controller.frostedPreview() : null;
            Callback cb = getCallback();
            Rect b = getBounds();
            if (systemWallpaper || GlassPath.liveBlur() || atlas == null || atlas.isRecycled()
                    || !(cb instanceof View) || b.isEmpty() || screenW <= 0 || screenH <= 0) {
                if (!GlassPath.hideGlass()) slate.draw(canvas);
                return;
            }
            if (GlassPath.hideGlass()) return;
            View v = (View) cb;
            unscaledLocationOnScreen(v, loc);
            int[] r = TvGlass.region(TvGlass.MATERIALS[TvGlass.MENU].source, screenW, screenH);
            float rw = r[2] - r[0], rh = r[3] - r[1];
            // On-screen box of the drawable (the view may be scaled while it
            // pops in; sample what is under its unscaled box, so the pop-in
            // bakes once).
            float fl = r[0] + (loc[0] + b.left) * rw / screenW;
            float ft = r[1] + (loc[1] + b.top) * rh / screenH;
            float fr = r[0] + (loc[0] + b.right) * rw / screenW;
            float fb = r[1] + (loc[1] + b.bottom) * rh / screenH;
            int left = Math.max(r[0], (int) Math.floor(fl));
            int top = Math.max(r[1], (int) Math.floor(ft));
            int right = Math.min(r[2], Math.max(left + 1, (int) Math.ceil(fr)));
            int bottom = Math.min(r[3], Math.max(top + 1, (int) Math.ceil(fb)));
            src.set(left, top, right, bottom);
            if (atlas != scaledFor || !src.equals(scaledRect) || baked == null) {
                scaledFor = atlas;
                scaledRect.set(src);
                int w = src.width(), h = src.height();
                int[] px = new int[w * h];
                atlas.getPixels(px, 0, w, src.left, src.top, w, h);
                TvGlass.bake(TvGlass.MENU, px, px.length);
                if (baked == null || baked.getWidth() != w || baked.getHeight() != h) {
                    baked = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                }
                baked.setPixels(px, 0, w, 0, 0, w, h);
            }
            float sx = (b.right - b.left) / (fr - fl), sy = (b.bottom - b.top) / (fb - ft);
            dst.set(b.left + (left - fl) * sx, b.top + (top - ft) * sy,
                    b.right + (right - fr) * sx, b.bottom + (bottom - fb) * sy);
            int save = canvas.save();
            try {
                canvas.clipPath(clip);
                canvas.drawBitmap(baked, null, dst, paint);
            } finally {
                canvas.restoreToCount(save);
            }
            rim.draw(canvas);
        }

        @Override public void getOutline(Outline outline) {
            Rect b = getBounds();
            if (b.isEmpty()) outline.setEmpty();
            else outline.setRoundRect(b, radius);
        }

        /** Like {@link View#getLocationOnScreen} without any view's scale or
         *  translation: the layout position (less parent scroll) plus the
         *  window's own offset. Equal to it once the pop-in has finished. */
        private void unscaledLocationOnScreen(View v, int[] out) {
            int x = 0, y = 0;
            View p = v;
            while (true) {
                x += p.getLeft();
                y += p.getTop();
                if (!(p.getParent() instanceof View)) break;
                View parent = (View) p.getParent();
                x -= parent.getScrollX();
                y -= parent.getScrollY();
                p = parent;
            }
            p.getLocationOnScreen(out);   // the window's offset; the decor view is never scaled
            out[0] += x - p.getLeft();
            out[1] += y - p.getTop();
        }

        @Override public boolean getPadding(Rect padding) { return slate.getPadding(padding); }
        @Override public void setAlpha(int alpha) { slate.setAlpha(alpha); paint.setAlpha(alpha); rim.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    final class RecyclingShelfView extends ViewGroup implements ReorderHost {

        private static final int BUFFER = 4;

        private final ArrayList<CellView>   pool     = new ArrayList<>(8);
        private final SparseArray<CellView> attached = new SparseArray<>();
        private final OverScroller scroller;
        private VelocityTracker velTracker;
        private float lastTouchX;
        private int   scrollX     = 0;
        private int   totalW      = 0;
        private int   centerX     = 0;
        private boolean needsRefill = false;
        // sidePad — half-stride gutter on each side of every cell (cellW + 2*sidePad = stride)
        // edgePad — buffer kept between the focused cell and the viewport edge
        //           when ensureVisible scrolls (PerRowLayout.scrollEdge, two
        //           gaps). Both are read once per shelf from rowLayout.
        private final int cellW, cellH, stride, sidePad, edgePad;

        // Source of truth for what the shelf is rendering RIGHT NOW. The
        // outer appList is the master inventory of every installed
        // launchable app; the shelf may show a filtered subset (hide-apps
        // feature). bindCell, fillVisible, requestFocusOnIndex, etc. all
        // read from this list — never from the outer appList directly.
        // Mismatching the two was the cause of the "hide app function not
        // working" regression: setApps used to update the bookkeeping
        // (totalW, focusedIndex) from the filtered list while bindCell
        // still rendered apps from the unfiltered appList, so cells got
        // counted but rendered the wrong identities.
        private final ArrayList<AppInfo>   displayed = new ArrayList<>();

        int focusedIndex = 0;

        /** One-shot: when true, the next focus posted by {@link #setApps} uses
         *  the snap (no-bounce) path. Set by {@code closeDrawer} so returning
         *  to the home row is a calm, subtle transition rather than a spring. */
        boolean snapNextFocus = false;

        boolean reorderMode   = false;
        int     dragIndex     = -1;

        // True once the user has confirmed "Move" from the menu (OK on the
        // Move row). Only then does LEFT/RIGHT reorder the app. Reset on every
        // enter/exit. The menu is hidden while moving so it doesn't sit over
        // the sliding icon.
        boolean menuDismissedForMove = false;
        boolean moveActive = false;   // stage 2: LEFT/RIGHT perform the move
        /** The single row shows a usage order. Move is off then, since a
         *  swap would save the order on screen as the custom order. */
        boolean usageSorted;

        // True while a programmatic D-pad-held navigation is being processed.
        // Triggers two short-circuits in CellView.onFocusChange:
        //   • scale snaps to its target (no animator) — avoids the ~50 ms
        //     thrash where each held-key event cancels the previous bounce
        //     and leaves cells stuck at intermediate scales.
        //   • the redundant ensureVisible() is skipped — requestFocusOnIndex
        //     already ran ensureVisibleSync().
        // Set/cleared synchronously around requestFocus(), so it accurately
        // tags the focus callback that fires inside requestFocus().
        boolean fastNav = false;

        // True only while setApps() is tearing down the previously-attached
        // cells (the setVisibility(GONE) loop). Hiding a cell that currently
        // holds real platform focus can make the platform hand focus to
        // another still-attached cell as a side effect of that visibility
        // change — not a real user navigation. CellView's focus listener
        // checks this flag and no-ops entirely while it's set, so that kind
        // of transient, platform-driven focus churn can never overwrite
        // focusedIndex with something other than what setApps() itself
        // decided. See setApps()'s keepIdx for the rest of the story — this
        // is the fix for the "focus lands correctly on resume, then snaps to
        // the last home-row cell" bug.
        boolean rebuildingApps = false;

        // Ticket counter for setApps(). Cold start can call setApps() twice
        // in quick succession -- once from the cache fast-path, again when
        // the background PM-scan reconcile lands -- and each call posts its
        // own requestFocusOnIndex() for the following frame. If the FIRST
        // call's posted work runs after the SECOND call has already replaced
        // displayed/focusedIndex, it would briefly refocus using its own,
        // now-stale targetIdx before the second (correct) posted call runs
        // right behind it and corrects it -- a small, fast focus/ring
        // flicker distinct from (and on top of) the rebuildingApps race
        // above. Each setApps() call takes the next ticket and stamps its
        // posted lambda with it; the lambda checks the ticket is still
        // current before doing anything, so a superseded call's posted work
        // is simply dropped instead of briefly acting on stale data.
        int setAppsGen = 0;

        // Values are identifiers only. ensureMenuOverlay and menuNavSel define
        // the visible order: Hide, Change icon, optional Reset icon,
        // Rename, App info, Uninstall, Move.
        private static final int MENU_UNINSTALL   = 0;
        private static final int MENU_APP_INFO    = 1;
        private static final int MENU_MOVE        = 2;
        // MENU_HIDE sits at the TOP of the context menu (above icon actions
        // and destructive/system actions).
        private static final int MENU_HIDE        = 3;
        private static final int MENU_CHANGE_ICON = 4;
        private static final int MENU_RESET_ICON  = 5;
        private static final int MENU_RENAME      = 6;
        int menuSelection = MENU_MOVE;

        // X7: the home plate grows toward a selected end app (tvOS 11 px).
        private int stretchL, stretchR;
        private android.animation.ValueAnimator stretchAnim;
        private final Runnable stretchUpdate = this::updatePlateStretch;

        /** Re-read focus on the next frame (a focus move fires loss, then
         *  gain) and animate the plate to its stretch. */
        void schedulePlateStretch() {
            removeCallbacks(stretchUpdate);
            post(stretchUpdate);
        }

        private void updatePlateStretch() {
            TvGlassRim rim = homePlateRim;
            if (this != shelf || rim == null) return;
            int px = Math.round(TvGlass.PLATE_STRETCH_PX_AT_2X * density / 2f);
            int[] t = TvGlass.plateStretch(focusedIndex, displayed.size(),
                    findFocus() instanceof CellView, px);
            if (stretchAnim != null) stretchAnim.cancel();
            final int l0 = stretchL, r0 = stretchR;
            if (l0 == t[0] && r0 == t[1]) return;
            stretchAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
            stretchAnim.setDuration(FOCUS_DUR_MS);
            stretchAnim.setInterpolator(FOCUS_EASE);
            stretchAnim.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                applyPlateStretch(Math.round(l0 + (t[0] - l0) * f),
                        Math.round(r0 + (t[1] - r0) * f));
            });
            stretchAnim.start();
        }

        /** One glow mask for every cell (they share the card size), or null
         *  while it is being built for a new card size or corner setting. */
        FocusGlow focusGlow() {
            return focusGlows.get(tileWpx, bannerHpx, tileCornerPx, FOCUS_SCALE);
        }

        // Any focus move in the window: into, within or out of the row (a
        // move out does not call clearChildFocus on this view).
        private final ViewTreeObserver.OnGlobalFocusChangeListener stretchFocus =
                (oldFocus, newFocus) -> schedulePlateStretch();

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            getViewTreeObserver().addOnGlobalFocusChangeListener(stretchFocus);
        }



        private void applyPlateStretch(int l, int r) {
            stretchL = l;
            stretchR = r;
            TvGlassRim rim = homePlateRim;
            if (rim != null) rim.setStretch(l, r);
            WallpaperBlurView blur = favoritesBlurLayer;
            if (blur != null) blur.setStretch(l, r);
        }

        RecyclingShelfView(Context ctx) {
            super(ctx);
            // Pass SCROLL_EASE so startScroll() honours our Material-style
            // ease-in-out curve. Fling deceleration uses the framework's
            // own SplineOverScroller and is unaffected by this interpolator —
            // exactly the right split: programmatic d-pad scrolls feel
            // premium, touch-fling keeps native physics.
            scroller = new OverScroller(ctx, SCROLL_EASE);
            cellW   = tileWpx;
            cellH   = plateHpx;
            sidePad = rowLayout.gap / 2;
            edgePad = rowLayout.scrollEdge();
            stride  = rowLayout.stride();
            setFocusable(false);
            setClipChildren(false);
            setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        }

        // ── ReorderHost (shared context menu) ────────────────────────────
        @Override public int menuSelection() { return menuSelection; }
        @Override public boolean menuAppIsInput() {
            return dragIndex >= 0 && dragIndex < displayed.size()
                    && displayed.get(dragIndex).tvInputId != null;
        }
        @Override public boolean menuAppIsShortcut() {
            return dragIndex >= 0 && dragIndex < displayed.size()
                    && displayed.get(dragIndex).shortcutId != null;
        }
        /** The home row moves unless it is a single row in a usage order; the
         *  grid's usage order leaves the favorites row as is. */
        @Override public boolean menuAllowsMove() { return !usageSorted; }
        @Override public boolean menuAppHasCustomIcon() {
            AppInfo app = (dragIndex >= 0 && dragIndex < displayed.size())
                    ? displayed.get(dragIndex) : null;
            CustomIconStore store = LauncherActivity.this.customIconStore;
            return app != null && store != null && store.has(app.packageName);
        }
        @Override public void onMenuHide() {
            if (!reorderMode) return;
            menuSelection = MENU_HIDE;
            int idx = dragIndex;
            AppInfo app = (idx >= 0 && idx < displayed.size()) ? displayed.get(idx) : null;
            exitReorderMode(false);
            LauncherActivity.this.hideApp(app, false, idx);
        }
        @Override public void onMenuUninstall() {
            if (!reorderMode) return;
            menuSelection = MENU_UNINSTALL;
            CellView cv = attached.get(dragIndex);
            if (cv != null) cv.triggerUninstall(); else exitReorderMode(false);
        }
        @Override public void onMenuAppInfo() {
            if (!reorderMode) return;
            menuSelection = MENU_APP_INFO;
            CellView cv = attached.get(dragIndex);
            if (cv != null) cv.triggerAppInfo(); else exitReorderMode(false);
        }
        @Override public void onMenuChangeIcon() {
            if (!reorderMode) return;
            menuSelection = MENU_CHANGE_ICON;
            AppInfo app = (dragIndex >= 0 && dragIndex < displayed.size())
                    ? displayed.get(dragIndex) : null;
            exitReorderMode(false);
            LauncherActivity.this.openCustomIconPicker(app);
        }
        @Override public void onMenuResetIcon() {
            if (!reorderMode) return;
            menuSelection = MENU_RESET_ICON;
            AppInfo app = (dragIndex >= 0 && dragIndex < displayed.size())
                    ? displayed.get(dragIndex) : null;
            exitReorderMode(false);
            LauncherActivity.this.resetCustomIcon(app);
        }
        @Override public void onMenuRename() {
            if (!reorderMode) return;
            menuSelection = MENU_RENAME;
            int idx = dragIndex;
            AppInfo app = (idx >= 0 && idx < displayed.size()) ? displayed.get(idx) : null;
            exitReorderMode(false);
            LauncherActivity.this.showRenameDialog(app, false, idx);
        }
        @Override public void onMenuMove() {
            if (!reorderMode || usageSorted) return;
            menuSelection = MENU_MOVE;
            LauncherActivity.this.updateMenuHighlight();
            enterActiveMove();   // "Move" confirm → start moving (LEFT/RIGHT)
        }

        void enterReorderMode(int idx) {
            if (reorderMode) return;
            reorderMode   = true;
            dragIndex     = idx;
            menuSelection = MENU_MOVE;
            menuDismissedForMove = false;
            moveActive    = false;
            LauncherActivity.this.menuHost = this;   // shelf owns the shared menu now
            syncReorderVisuals();
            // Lazy-init the context menu overlay on first entry. Cold start
            // does not pay for this overlay's view-tree construction; users
            // who never long-press a shelf cell never trigger it.
            LauncherActivity.this.ensureMenuOverlay();
            CellView cv = attached.get(idx);
            if (cv != null) {
                LauncherActivity.this.showContextMenu(cv);
                if (usageSorted) {
                    // Move is hidden; start on the row above it instead.
                    menuSelection = LauncherActivity.this.menuStartWithoutMove();
                    LauncherActivity.this.updateMenuHighlight();
                }
            }
            // The attached cells are already laid out and alpha changes are
            // batched until the next traversal. post() therefore runs after
            // the synchronized dim state and stable cell coordinates commit.
            post(LauncherActivity.this::updateRingAfterMove);
        }

        void exitReorderMode(boolean persist) {
            if (!reorderMode) return;
            reorderMode = false;
            dragIndex   = -1;
            menuDismissedForMove = false;
            moveActive  = false;
            hideContextMenu();
            if (persist) saveOrder();
            syncReorderVisuals();
            // syncReorderVisuals() requests focus on focusedIndex. Post an
            // explicit reposition so the ring remains aligned even when the
            // platform reports that the same cell already owned focus.
            final int idx = focusedIndex;
            post(() -> {
                CellView cv = attached.get(idx);
                if (cv != null && cv.isAttachedToWindow() && cv.getWidth() > 0)
                    LauncherActivity.this.positionRing(cv);
            });
        }

        /** Stage-2 entry from the menu's "Move" row: hide the menu so it
         *  doesn't sit over the sliding icon; LEFT/RIGHT now reorder the app.
         *  OK or BACK commits. */
        private void enterActiveMove() {
            if (usageSorted) return;
            moveActive = true;
            menuDismissedForMove = true;
            hideContextMenu();
            CellView cv = attached.get(dragIndex);
            if (cv != null) LauncherActivity.this.positionRing(cv);
        }

        void swapWithNeighbour(int targetIdx) {
            if (targetIdx < 0 || targetIdx >= displayed.size() || targetIdx == dragIndex) return;
            // Capture the from/to so the post-swap slide animation knows the
            // visual delta between each cell's old and new screen positions.
            int oldDragIdx = dragIndex;
            // Swap in displayed (the rendered ordering). We then mirror the
            // swap into the master appList — but ONLY for the two AppInfo
            // identities involved, leaving any hidden apps that sit between
            // them in their original positions. This keeps the persisted
            // order in sync with what the user actually rearranged without
            // scrambling hidden-app placement.
            AppInfo movedApp     = displayed.get(oldDragIdx);
            AppInfo neighbourApp = displayed.get(targetIdx);
            Collections.swap(displayed, oldDragIdx, targetIdx);
            int aMaster = -1, bMaster = -1;
            for (int i = 0, n = appList.size(); i < n; i++) {
                AppInfo a = appList.get(i);
                if      (a == movedApp)     aMaster = i;
                else if (a == neighbourApp) bMaster = i;
                if (aMaster >= 0 && bMaster >= 0) break;
            }
            if (aMaster >= 0 && bMaster >= 0 && aMaster != bMaster) {
                Collections.swap(appList, aMaster, bMaster);
            }
            dragIndex    = targetIdx;
            focusedIndex = dragIndex;
            ensureVisibleSync(dragIndex);   // sync scroll — swap-slide animates cleanly off final layout
            rebindAll();                    // bindCell → layout() — cell positions final now

            // Slide animation: the cell now occupying targetIdx (showing the
            // dragged app) appears to glide FROM its old visual position to
            // the new one. The displaced neighbour, now at oldDragIdx, glides
            // the opposite way. Implementation trick: rebindAll() has already
            // placed both cells at their FINAL layout positions, so we offset
            // them via translationX (which doesn't affect layout) and animate
            // that offset back to zero.
            int slidePx = (oldDragIdx - targetIdx) * stride;
            CellView movedCell     = attached.get(targetIdx);
            CellView neighbourCell = attached.get(oldDragIdx);
            if (movedCell != null) {
                movedCell.animate().cancel();
                movedCell.setTranslationX(slidePx);
                movedCell.animate()
                        .translationX(0f)
                        .setDuration(140)
                        .setInterpolator(REORDER_EASE)
                        // Per-frame ring track: the dragged cell carries the
                        // selection ring, so the halo follows the slide.
                        .setUpdateListener(anim -> {
                            if (movedCell.isAttachedToWindow())
                                LauncherActivity.this.positionRing(movedCell);
                        })
                        .start();
            }
            if (neighbourCell != null) {
                neighbourCell.animate().cancel();
                neighbourCell.setTranslationX(-slidePx);
                neighbourCell.animate()
                        .translationX(0f)
                        .setDuration(140)
                        .setInterpolator(REORDER_EASE)
                        .setUpdateListener(null)
                        .start();
            }

            // Once the user has actually started moving (first L/R swap),
            // the menu hides and stays hidden for the rest of this reorder
            // session — it would otherwise sit on top of the icon sliding
            // into place. It reappears only on the next fresh long-press
            // (enterReorderMode resets the flag).
            if (!menuDismissedForMove) {
                menuDismissedForMove = true;
                LauncherActivity.this.hideContextMenu();
            }
            // Direct call — cell.mLeft is already updated by repositionAttached() above,
            // so getLocationOnScreen() returns the correct coordinate immediately.
            // The animation's update listener keeps it tracking through the slide.
            LauncherActivity.this.updateRingAfterMove();
        }

        /** Apply the complete reorder visual state synchronously. View alpha is
         *  a compositor property, so every attached card commits in the same
         *  frame instead of waiting for separate child onDraw invalidations. */
        private void syncReorderVisuals() {
            for (int i = 0; i < attached.size(); i++) {
                int idx = attached.keyAt(i);
                CellView cell = attached.valueAt(i);
                cell.setAlpha(reorderMode && idx != dragIndex
                        ? REORDER_DIM_ALPHA : 1f);
            }
            int targetIdx = reorderMode ? dragIndex : focusedIndex;
            CellView focused = attached.get(targetIdx);
            if (focused != null) {
                focused.requestFocus();
                focused.invalidate();
            }
            if (reorderMode) updateMenuHighlight();
        }

        private void rebindAll() {
            for (int i = 0; i < attached.size(); i++) {
                int idx = attached.keyAt(i);
                if (idx >= 0 && idx < displayed.size()) bindCell(attached.valueAt(i), idx);
            }
            syncReorderVisuals();
        }

        @Override protected void onDetachedFromWindow() {
            getViewTreeObserver().removeOnGlobalFocusChangeListener(stretchFocus);
            removeCallbacks(stretchUpdate);
            super.onDetachedFromWindow();
            if (velTracker != null) { velTracker.recycle(); velTracker = null; }
        }

        /** A single row scrolls past the glass plate's ends, so cells are
         *  cut at the plate's sides. Without a plate they run to the screen
         *  edge. Top and bottom stay open for the focus scale-up. */
        @Override protected void dispatchDraw(Canvas canvas) {
            if (!singleRow || !favoritesBackground) { super.dispatchDraw(canvas); return; }
            int save = canvas.save();
            canvas.clipRect(0, -cellH, getWidth(), getHeight() + cellH);
            super.dispatchDraw(canvas);
            canvas.restoreToCount(save);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l;
            if (w > 0) centerX = rowLayout.rowLeft(w, displayed.size());   // totalW <= w centers
            if (changed || needsRefill) { needsRefill = false; fillVisible(); }
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            setMeasuredDimension(
                    resolveSize(Math.max(totalW, getSuggestedMinimumWidth()), wSpec),
                    resolveSize(cellH, hSpec));
        }

        /** The home row is a single line of spaced tiles that never overlap
         *  one another, so the group does not need offscreen compositing to
         *  apply alpha correctly. Returning {@code false} is what actually
         *  fixes the return-from-drawer clip: a ViewGroup with overlapping
         *  rendering (the default) renders into an offscreen buffer the moment
         *  its alpha drops below 1 — and that buffer is sized to the shelf's
         *  bounds. Since the shelf is exactly one cell tall and the focused
         *  tile is scaled to FOCUS_SCALE, the tile's banner overflows the top
         *  edge and the buffer shaves a thin black sliver off it for the whole
         *  close cross-fade (the HOME button doesn't hit this because its
         *  teardown restores alpha to 1 instantly, never an intermediate
         *  value). With overlapping rendering off, the alpha is distributed to
         *  each cell and composited straight into the (clipChildren=false)
         *  root, so the scaled tile draws un-clipped. Non-overlapping children
         *  mean the per-child alpha is visually identical to the buffered
         *  path. */
        @Override public boolean hasOverlappingRendering() { return false; }

        void setApps(List<AppInfo> apps) {
            final int myGen = ++setAppsGen;
            if (reorderMode) exitReorderMode(false); // guard: don't corrupt dragIndex on list refresh
            hideContextMenu();
            // Capture the caller's intended focus target BEFORE any cell is
            // torn down. This is the fix for "focus lands correctly, then
            // snaps to the last home-row cell": a background PM-scan
            // reconcile calls applyShelfApps -> setApps a second time while
            // the shelf is already visible and correctly focused, and
            // hiding the currently-focused cell in the loop below is a
            // platform-level visibility change that CellView's own focus
            // listener reacts to. Without rebuildingApps, that listener can
            // overwrite focusedIndex mid-teardown with whatever the
            // platform's focus handling did as a side effect of the GONE
            // calls — not what the shelf actually intends. Suppressing the
            // listener for the full teardown-and-rebuild sequence (see the
            // extended note further down) and re-deriving the
            // new index from keepIdx (not from focusedIndex, which the
            // suppressed-but-still-possible churn should no longer be able
            // to touch, but which we no longer trust as the source either)
            // makes the outcome deterministic regardless of platform focus
            // quirks.
            final int keepIdx = focusedIndex;
            rebuildingApps = true;
            for (int i = 0; i < attached.size(); i++) {
                CellView cv = attached.valueAt(i);
                // Detach from any pending icon loads
                if (cv.boundApp != null) {
                    List<IconTarget> waiters = LauncherActivity.this.bannerInflight.get(cv.boundApp.packageName);
                    if (waiters != null) waiters.remove(cv);
                }
                cv.iconBitmap = null;
                cv.setVisibility(GONE); pool.add(cv);
            }
            attached.clear();
            // rebuildingApps stays true past this point -- deliberately NOT
            // reset here. On real hardware the platform's focus reassignment
            // in reaction to the GONE calls above does not always land inside
            // this synchronous loop; it can be dispatched slightly later
            // (e.g. during the requestLayout() pass just below), which used
            // to land AFTER rebuildingApps had already flipped back to
            // false -- so CellView's focus listener ran un-suppressed and
            // called positionRing() against whatever cell the platform's
            // focus search picked (observed landing on the shelf's rightmost
            // cell), producing a one-frame visible ring flash to the far
            // right before the legitimate posted requestFocusOnIndex() below
            // ran and snapped it back to the correct cell. Keeping
            // rebuildingApps true across that entire gap and clearing it
            // only once the posted callback is about to run closes the
            // window completely: every focus reaction in between is
            // suppressed, not just the ones inside this loop.
            //
            // Snapshot the caller's list into our own so subsequent
            // mutations from the activity don't reach inside the shelf
            // (the activity may rebuild appList during a package broadcast
            // without re-calling setApps; we want stable rendering until
            // applyShelfApps is invoked again).
            displayed.clear();
            if (apps != null && !apps.isEmpty()) displayed.addAll(apps);
            if (displayed.isEmpty()) { focusedIndex = 0; scrollX = 0; }
            else                     focusedIndex = Math.min(keepIdx, displayed.size() - 1);
            totalW = displayed.size() * stride; centerX = 0; needsRefill = true;
            requestLayout();
            for (AppInfo app : displayed) preWarmBanner(app);
            final int targetIdx = focusedIndex;
            final boolean snap = snapNextFocus; snapNextFocus = false;
            post(() -> {
                // A newer setApps() has since started and posted its own,
                // fresher callback -- that one is the authoritative answer
                // now, not this one. Leave rebuildingApps alone too: it's
                // either already false (the newer call's own callback beat
                // us here) or the newer call is still mid-teardown and will
                // clear it itself when its turn comes.
                if (myGen != setAppsGen) return;
                // Only now is it safe to let the focus listener run normally
                // again -- requestFocusOnIndex() below is about to make the
                // real, authoritative focus call, so any stray platform
                // reassignment that happened while we were torn down has
                // already been superseded by the time this runs.
                rebuildingApps = false;
                requestFocusOnIndex(targetIdx, snap);
            });
        }

        void requestFocusOnIndex(int idx) { requestFocusOnIndex(idx, false); }

        /** Last visible-cell index, or 0 if the shelf is empty. Callers
         *  that want to jump to "the rightmost shelf cell" should use this
         *  instead of {@code appList.size() - 1} so the hide-apps filter
         *  is respected (otherwise an UP-from-toolbar can land focus on a
         *  hidden index past the end of the rendered cells, which the
         *  shelf then has to clamp — visible as a brief mis-positioned
         *  ring before snap-back). */
        int lastIndex() { return displayed.isEmpty() ? 0 : displayed.size() - 1; }

        /** Re-decode and re-deliver the banner tile for any on-screen cell
         *  bound to {@code pkg}. Called from the loadApps reconcile after a
         *  package replace/update so the updated app's new banner appears
         *  immediately instead of waiting for the cell to recycle. The caller
         *  evicts the bannerCache entry first, so {@code loadBannerAsync}
         *  re-decodes from the freshly-grafted ResolveInfo. UI-thread only. */
        void refreshBanner(String pkg) {
            if (pkg == null) return;
            for (int i = 0; i < attached.size(); i++) {
                CellView cv = attached.valueAt(i);
                if (cv != null && cv.boundApp != null
                        && pkg.equals(cv.boundApp.packageName)) {
                    cv.iconBitmap = null;
                    cv.invalidate();
                    LauncherActivity.this.loadBannerAsync(cv.boundApp, cv);
                }
            }
        }

        void refreshLabel(String identity) {
            if (identity == null) return;
            for (int i = 0; i < attached.size(); i++) {
                CellView cv = attached.valueAt(i);
                if (cv != null && cv.boundApp != null
                        && identity.equals(cv.boundApp.packageName)) {
                    cv.bind(cv.boundApp, cv.boundIndex);
                    cv.invalidate();
                }
            }
        }

        /** Programmatic focus jump.
         *  @param snap  true → no smooth-scroll animation. Used for held
         *               D-pad navigation (key-repeat) so fast-scroll feels
         *               actually fast — the smooth path was queueing
         *               120-240 ms tweens that each cancelled the previous.
         *
         *  Boundary behaviour:
         *    • snap = false (single press) → CYCLIC. Stepping past the last
         *      cell wraps to the first and vice versa. With the Wrap around
         *      setting off ({@link #wrapHomeRow}) it clamps like a held key.
         *    • snap = true (held key) → CLAMP at first / last. Cyclic wrap
         *      mid-key-repeat would teleport the shelf under the user's
         *      fingers, which reads as "fast scroll is broken". Clamping
         *      gives a stable edge for fast nav. Releasing and pressing
         *      again gets the cyclic single-press behaviour back.
         *
         *  Wrap-around mechanics (the part that used to land focus on the
         *  wrong cell — "third app from left" / "second from right"):
         *    A wrap is a giant scroll jump. ensureVisibleSync runs
         *    doScrollTo, which inside fillVisible recycles the currently-
         *    focused cell via setVisibility(GONE). That synchronously
         *    transfers focus to a still-attached intermediate cell, whose
         *    onFocusChange listener kicks off its own ensureVisible →
         *    smoothScrollTo back toward where it sits. By the time we
         *    finally cv.requestFocus() on the wrap target, the destination
         *    smoothScrollTo(0) short-circuits with dx==0 and never aborts
         *    the competing animation — so the shelf glides past the target
         *    and focus settles 2-3 cells in.
         *
         *    Fix: keep fastNav=true through the entire wrap path so every
         *    intermediate focus event short-circuits the listener's
         *    ensureVisible. The destination cell is then focused cleanly
         *    and we run a manual focus-bounce so wrap navigation still has
         *    its visual cue (the bounce that previously rode on the focus
         *    listener path). */
        void requestFocusOnIndex(int idx, boolean snap) {
            if (displayed.isEmpty()) {
                // Every app hidden: on cold start nothing would hold focus,
                // so give it to the gear when nothing else has it.
                View mb = mapperBtnView; FrameLayout r = root;
                if (mb != null && r != null && r.findFocus() == null) mb.requestFocus();
                return;
            }
            int sz = displayed.size();
            boolean wrapped = false;
            if (snap || !wrapHomeRow) {
                // Held D-pad, or wrapping turned off → clamp.
                if (idx < 0)   idx = 0;
                if (idx >= sz) idx = sz - 1;
            } else {
                // Single press → cyclic wrap.
                if      (idx < 0)   { idx = sz - 1; wrapped = true; }
                else if (idx >= sz) { idx = 0;      wrapped = true; }
            }
            focusedIndex = idx;
            // Cancel any in-flight fling to prevent scroll fighting
            scroller.abortAnimation();

            // bigJump = any path where the destination is far enough that
            // fillVisible will recycle the currently-focused cell. Both
            // wrap and held-key paths qualify; only the smooth single-step
            // press is safe to leave the focus listener unguarded.
            boolean bigJump = snap || wrapped;

            boolean prevFast = fastNav;
            if (bigJump) fastNav = true;
            try {
                if (bigJump) ensureVisibleSync(idx);
                else         ensureVisible(idx);
                // Force fillVisible after scroll to ensure the cell exists
                fillVisible();
                CellView cv = attached.get(idx);
                if (cv != null) {
                    boolean alreadyFocused = cv.isFocused();
                    cv.requestFocus();
                    if (alreadyFocused) cv.syncFocusedVisual();
                    forceRingAndLabelSync(cv);
                } else {
                    // Cell not yet attached — post a retry after layout.
                    final int target = idx;
                    final boolean fastDeferred = bigJump;
                    post(() -> {
                        fillVisible();
                        CellView cv2 = attached.get(target);
                        if (cv2 != null) {
                            boolean p = fastNav;
                            fastNav = fastDeferred;
                            boolean alreadyFocused = cv2.isFocused();
                            try { cv2.requestFocus(); }
                            finally { fastNav = p; }
                            if (alreadyFocused) cv2.syncFocusedVisual();
                            forceRingAndLabelSync(cv2);
                        }
                    });
                }
            } finally {
                fastNav = prevFast;
            }

            // Wrap deserves the focus bounce so the user clearly perceives
            // they jumped to the other end. Held-key (snap) skips it — fast
            // nav wants a calm visual. Bounce is run manually because the
            // bigJump path suppressed the focus-listener animator.
            if (wrapped) {
                CellView cvBounce = attached.get(idx);
                if (cvBounce != null && cvBounce.isFocused()) {
                    cvBounce.animate().cancel();
                    cvBounce.setScaleX(1f); cvBounce.setScaleY(1f);
                    // Re-anchor the ring to the now-scale-1 cell BEFORE the
                    // animation starts. Without this, the previous fastNav
                    // positionRing call used scale=FOCUS_SCALE, so for one
                    // frame the ring sat at the larger radius around a
                    // shrunk cell — read as "ring jumps off" at wrap. The
                    // animator's per-frame update listener takes over after
                    // this first sync.
                    LauncherActivity.this.positionRing(cvBounce);
                    cvBounce.animate()
                            .scaleX(FOCUS_SCALE).scaleY(FOCUS_SCALE)
                            .setDuration(FOCUS_DUR_MS)
                            .setInterpolator(FOCUS_IN_BOUNCE)
                            .setUpdateListener(cvBounce.focusUpdateListener)
                            .start();
                }
            }
        }

        /**
         * Force the ring and the focused-label draw state onto {@code cv}
         * without depending on {@code OnFocusChangeListener} firing.
         *
         * <p>{@link android.view.View#requestFocus()} is a no-op when the
         * view already holds real platform focus — Android doesn't re-fire
         * the listener for a focus grant that doesn't actually change
         * anything. That's the normal case almost always, but cold start
         * has a window (documented at length around {@code rebuildingApps}
         * above) where the platform can genuinely, if transiently, hand
         * real focus to a cell WHILE the listener is still suppressed. When
         * that happens, the subsequent, legitimate
         * {@code cv.requestFocus()} call here sees "already focused" and
         * does nothing — the listener never runs a second time, so neither
         * {@link #positionRing} nor a fresh draw pass (which is what makes
         * {@code CellView.onDraw}'s label check re-evaluate) ever actually
         * happens. The cell genuinely has focus the whole time — that part
         * was never wrong — but nothing ever painted it, so the ring stays
         * invisible and the label's fate depends on whatever unrelated
         * redraw happens to touch that cell next (an icon finishing an
         * async decode, for instance) rather than anything deterministic.
         * That's why it looked random rather than tied to any one cell.
         *
         * <p>Calling this unconditionally after every {@code requestFocus()}
         * call in this method closes the gap regardless of whether that
         * call actually changed anything: {@link #positionRing} is cheap
         * and idempotent, and {@code invalidate()} forces the redraw that
         * makes the label check run with current state either way.
         */
        private void forceRingAndLabelSync(CellView cv) {
            if (cv == null || !cv.isAttachedToWindow() || cv.getWidth() <= 0) return;
            positionRing(cv);
            cv.invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w > 0) centerX = rowLayout.rowLeft(w, displayed.size());   // totalW <= w centers
            repositionAttached(); fillVisible();
        }

        private int cellLeft(int i) { return centerX + i * stride + sidePad - scrollX; }

        /** Maximum legal scrollX. Includes symmetric end-padding equal to
         *  centerX (a full row's left edge when content overflows) so the LAST cell on the
         *  right is always rendered with the same gutter as the first cell
         *  on the left. The previous formula `totalW - getWidth()` ignored
         *  the right gutter and clipped the trailing cell by ~dp(14) — the
         *  "last app gets cropped on the right side" bug.
         *
         *  Math (overflow case, centerX = PerRowLayout.singleRowStart, sidePad = gap / 2):
         *    last_right_in_world = centerX + (n-1)*stride + sidePad + cellW
         *                        = centerX + n*stride - sidePad
         *                        = centerX + totalW - sidePad
         *    we want: scrollXMax + getWidth() ≥ last_right_in_world + centerX
         *    →        scrollXMax = totalW + 2*centerX - sidePad - getWidth()
         *
         *  Fits-case (centerX = (w - totalW)/2): the formula evaluates to
         *  -sidePad which clamps to 0 — no scroll allowed when content fits. */
        private int scrollXMax() {
            return Math.max(0, totalW + 2 * centerX - sidePad - getWidth());
        }

        private void fillVisible() {
            int w = getWidth();
            if (w == 0 || displayed.isEmpty()) return;
            if (centerX == 0) centerX = rowLayout.rowLeft(w, displayed.size());
            int first = Math.max(0, (scrollX - centerX) / stride - BUFFER);
            int last  = Math.min(displayed.size() - 1, (scrollX + w - centerX) / stride + BUFFER);
            for (int i = attached.size() - 1; i >= 0; i--) {
                int idx = attached.keyAt(i);
                if (idx < first || idx > last) {
                    CellView cv = attached.valueAt(i);
                    // Detach from any pending icon load so stale bitmap isn't delivered
                    if (cv.boundApp != null) {
                        List<IconTarget> waiters = LauncherActivity.this.bannerInflight.get(cv.boundApp.packageName);
                        if (waiters != null) waiters.remove(cv);
                    }
                    cv.iconBitmap = null;
                    cv.setVisibility(GONE); pool.add(cv); attached.removeAt(i);
                }
            }
            for (int i = first; i <= last; i++) {
                if (attached.get(i) != null) continue;
                CellView cv = obtainCell(); bindCell(cv, i); attached.put(i, cv);
            }
        }

        private CellView obtainCell() {
            if (!pool.isEmpty()) {
                CellView cv = pool.remove(pool.size() - 1);
                cv.animate().cancel();          // cancel any in-flight scale animation
                cv.animate().setUpdateListener(null).setListener(null); // drop captured lambdas before reuse
                cv.setScaleX(1f); cv.setScaleY(1f); // reset scale before reuse
                cv.setTranslationX(0f);         // reorder slide leftover
                cv.setTranslationY(0f);         // safety reset (no current Y animation)
                cv.setTranslationZ(0f);         // focused shadow must not leak across reuse
                cv.setAlpha(1f);                // reset alpha
                cv.iconBitmap = null;           // clear stale bitmap — prevents ghost icons
                cv.boundApp   = null;           // clear stale binding
                cv.boundIndex = -1;             // clear stale index
                cv.setVisibility(VISIBLE);
                cv.invalidate();                // force redraw with clean state
                return cv;
            }
            CellView cv = new CellView(getContext()); addView(cv); return cv;
        }

        private void bindCell(CellView cv, int index) {
            if (index < 0 || index >= displayed.size()) {
                // Defensive: skip stale binds from a recycle path that
                // raced an applyShelfApps() shrink. The cell's content
                // will be re-bound on the next fillVisible.
                return;
            }
            AppInfo app = displayed.get(index);
            int left = cellLeft(index), top = (getMeasuredHeight() - cellH) / 2;
            cv.bind(app, index);
            cv.setAlpha(reorderMode && index != dragIndex ? REORDER_DIM_ALPHA : 1f);
            cv.layout(left, top, left + cellW, top + cellH);
            cv.invalidate();
        }

        private void repositionAttached() {
            // Per-frame hot path during fling / programmatic scroll. We only
            // ever change horizontal position here — sizes are fixed at
            // bind time. Using offsetLeftAndRight (a pure mLeft/mRight
            // mutation + parent invalidate) skips the full layout pipeline
            // (onSizeChanged plumbing, requestLayout chains) that
            // View.layout(l,t,r,b) triggers even when the size hasn't
            // actually changed. Visibly reduces dropped frames during
            // fast scrolls on cheap TV ROMs. Cells whose width/height
            // somehow drifted (defensive — should never happen with the
            // recycler) are repaired with a full layout call.
            int top = (getMeasuredHeight() - cellH) / 2;
            int bot = top + cellH;
            for (int i = 0; i < attached.size(); i++) {
                int idx = attached.keyAt(i); CellView cv = attached.valueAt(i);
                int targetLeft = cellLeft(idx);
                if (cv.getWidth() == cellW && cv.getHeight() == cellH
                        && cv.getTop() == top) {
                    int curLeft = cv.getLeft();
                    if (curLeft != targetLeft) {
                        cv.offsetLeftAndRight(targetLeft - curLeft);
                    }
                } else {
                    cv.layout(targetLeft, top, targetLeft + cellW, bot);
                }
            }
        }

        private void doScrollTo(int x) {
            int max = scrollXMax();
            int newX = Math.max(0, Math.min(x, max));
            if (newX == scrollX) return; // no-op avoids redundant work
            scrollX = newX;
            repositionAttached(); fillVisible();
            // Keep ring tracking the focused cell during programmatic scrolls
            if (!reorderMode) {
                CellView fc = attached.get(focusedIndex);
                if (fc != null && fc.isFocused()) LauncherActivity.this.positionRing(fc);
            }
        }

        /** Smooth animated scroll. Used for d-pad navigation so the shelf
         *  glides between positions instead of snapping. The OverScroller's
         *  computeScrollOffset path delivers per-frame updates which we route
         *  through doScrollTo, so the ring naturally tracks the moving cells. */
        private void smoothScrollTo(int x) {
            int max = scrollXMax();
            int target = Math.max(0, Math.min(x, max));
            int dx = target - scrollX;
            // Always abort any in-flight scroll first, even on a no-op call.
            // Otherwise a stale animation from earlier could keep gliding
            // under us — the focus-listener path used to call this with
            // dx==0 right after a wrap and the early-return left a leftover
            // scroller alive, which is exactly how the cyclic-wrap focus
            // landed several cells past the edge.
            scroller.abortAnimation();
            if (dx == 0) return;
            // Duration scales gently with distance — short hops feel snappy
            // (90 ms) while long jumps still complete in under ~190 ms so
            // they never feel sluggish. Held D-pad bypasses this path
            // entirely (snap mode) for true fast scroll.
            int dist = Math.abs(dx);
            int dur  = Math.max(90, Math.min(190, 90 + dist / 8));
            scroller.startScroll(scrollX, 0, dx, 0, dur);
            postInvalidateOnAnimation();
        }

        private void ensureVisible(int idx) {
            int left = centerX + idx * stride + sidePad, right = left + cellW;
            // Use animated scroll for d-pad navigation so the shelf glides
            // smoothly. Touch fling continues to use the scroller's own path
            // via onTouchEvent, and cell-attachment scrolls during reorder
            // use doScrollTo synchronously to avoid mid-swap visual races.
            if      (left  - edgePad < scrollX)               smoothScrollTo(Math.max(0, left - edgePad));
            else if (right + edgePad > scrollX + getWidth())  smoothScrollTo(right + edgePad - getWidth());
        }

        /** Synchronous variant used by reorder flow — there we need the cells
         *  laid out at their final positions BEFORE running the swap-slide
         *  animation, so we can't tolerate an in-flight scroll animation. */
        private void ensureVisibleSync(int idx) {
            int left = centerX + idx * stride + sidePad, right = left + cellW;
            if      (left  - edgePad < scrollX)               doScrollTo(Math.max(0, left - edgePad));
            else if (right + edgePad > scrollX + getWidth())  doScrollTo(right + edgePad - getWidth());
        }

        // True from ACTION_DOWN until the fling settles. While set, the ring is
        // hidden and focus changes are suppressed. Snapping to the centermost
        // visible cell happens once the scroller fully stops, which restores
        // the ring on the destination cell in a single frame.
        private boolean touchScrolling = false;

        @Override public void computeScroll() {
            if (scroller.computeScrollOffset()) {
                doScrollTo(scroller.getCurrX());
                postInvalidateOnAnimation();
            } else if (touchScrolling) {
                // Fling has settled. Snap focus to the cell whose centre is
                // closest to the viewport centre — that's the natural target
                // for touch-scroll on a horizontal carousel.
                touchScrolling = false;
                snapFocusToVisibleCenter();
            }
        }

        /** Finds the attached cell whose centre is closest to the viewport
         *  centre and gives it focus. Called only after a touch fling settles. */
        private void snapFocusToVisibleCenter() {
            int w = getWidth();
            if (w <= 0 || displayed.isEmpty()) return;
            int viewportCenterX = scrollX + w / 2;
            int bestIdx = focusedIndex;
            int bestDist = Integer.MAX_VALUE;
            // Use the precomputed sidePad (gap / 2, from rowLayout) instead
            // of recomputing it per iteration.
            int halfCellW = cellW / 2;
            for (int i = 0; i < attached.size(); i++) {
                int idx = attached.keyAt(i);
                int cellCenter = centerX + idx * stride + sidePad + halfCellW;
                int dist = Math.abs(cellCenter - viewportCenterX);
                if (dist < bestDist) { bestDist = dist; bestIdx = idx; }
            }
            if (bestIdx != focusedIndex) {
                requestFocusOnIndex(bestIdx);
                return;
            }
            // Same cell — make sure focus and ring are restored.
            CellView cv = attached.get(bestIdx);
            if (cv == null || !cv.isAttachedToWindow() || cv.getWidth() <= 0) {
                requestFocusOnIndex(bestIdx);
                return;
            }
            if (!cv.isFocused()) cv.requestFocus();
            LauncherActivity.this.positionRing(cv);
        }

        @Override public boolean onTouchEvent(MotionEvent ev) {
            if (velTracker == null) velTracker = VelocityTracker.obtain();
            velTracker.addMovement(ev);
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    scroller.abortAnimation();
                    lastTouchX = ev.getX();
                    touchScrolling = true;
                    // Hide the ring immediately — during a touch drag the
                    // ring shouldn't track the originally-focused cell as it
                    // scrolls off; that produced a "ghost ring slides off the
                    // edge" artefact and made the icons appear to overlap as
                    // their selection halo dragged across them.
                    RingView rvDown = ringView;
                    if (rvDown != null) rvDown.setVisibility(View.INVISIBLE);
                    break;
                case MotionEvent.ACTION_MOVE:
                    float dx = lastTouchX - ev.getX(); lastTouchX = ev.getX();
                    doScrollTo(scrollX + (int) dx); break;
                case MotionEvent.ACTION_UP:
                    velTracker.computeCurrentVelocity(1000);
                    int vx = (int) velTracker.getXVelocity();
                    scroller.fling(scrollX, 0, -vx, 0,
                            0, scrollXMax(), 0, 0);
                    velTracker.recycle(); velTracker = null;
                    if (scroller.isFinished()) {
                        // Zero-velocity release: settle handler in computeScroll
                        // won't fire because no fling animation was queued.
                        // Snap immediately so the ring reappears.
                        touchScrolling = false;
                        snapFocusToVisibleCenter();
                    } else {
                        postInvalidateOnAnimation();
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    scroller.abortAnimation();
                    velTracker.recycle(); velTracker = null;
                    touchScrolling = false;
                    snapFocusToVisibleCenter();
                    break;
            }
            return true;
        }

        // ── CellView ──────────────────────────────────────────────────────────

        final class CellView extends View implements IconTarget {

            Bitmap  iconBitmap;
            AppInfo boundApp;
            int     boundIndex;
            private long    centerKeyDownAt      = 0;
            private boolean longPressArmed       = false;
            private boolean longPressFired       = false;
            // Set true when reorderMode is entered via key long-press so that the
            // continued key-repeat (and KEY_UP) don't immediately confirm/exit.
            private boolean suppressCenterUntilUp = false;

            private final Paint   phRing;
            private final Paint   iconPaint;
            private final int     bannerW;
            private final int     bannerH;
            private final float   bannerCorner;
            private final float   phStroke;
            private final float   icyOffset;
            private final float   focusShadowZ;
            private final FocusSheen focusSheen;
            /** X6 glow color, cached for {@link #glowFor}. */
            private Bitmap glowFor;
            private int glowColor;
            private final RectF   phRect       = new RectF();

            // Pre-allocated focus-tween update listener — reused across every
            // focus animation so we don't churn a fresh lambda (with its
            // captured CellView.this) per key press during fast nav.
            private final android.animation.ValueAnimator.AnimatorUpdateListener focusUpdateListener =
                    anim -> {
                        if (isFocused() && isAttachedToWindow())
                            positionRing(CellView.this);
                    };

            CellView(Context ctx) {
                super(ctx);
                bannerW        = tileWpx;
                bannerH        = bannerHpx;
                bannerCorner   = tileCornerPx;
                phStroke       = dp(1);
                icyOffset      = At4kHomeLayout.centeredTop(cellH, bannerH) + bannerH / 2f;
                focusShadowZ   = dp(FOCUS_SHADOW_Z_DP);
                focusSheen     = new FocusSheen(bannerW, bannerH, bannerCorner, density);
                // Favorites do not draw labels, so center the 5:3 card within
                // the whole bar cell instead of reserving label space below it.

                phRing = new Paint(Paint.ANTI_ALIAS_FLAG);
                phRing.setStyle(Paint.Style.STROKE);
                phRing.setColor(0x55FFFFFF);
                phRing.setStrokeWidth(phStroke);

                iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

                setFocusable(true); setFocusableInTouchMode(true);
                setClickable(true); setWillNotDraw(false);
                // Suppress platform default rectangular focus selector — our
                // RingView handles focus indication exclusively.
                setDefaultFocusHighlightEnabled(false);
                setBackground(null);
                setForeground(null);
                setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View view, Outline outline) {
                        // A logo drawn with no tile behind it casts no box shadow.
                        if (freeFormTiles.contains(iconBitmap)) { outline.setEmpty(); return; }
                        int top = Math.round(icyOffset - bannerH / 2f);
                        outline.setRoundRect(0, top, bannerW, top + bannerH, bannerCorner);
                        // X6 (picture 3b item 6): the glow takes the place of the
                        // focus shadow, so the home card casts none. The
                        // translationZ still draws the focused card on top.
                        outline.setAlpha(0f);
                    }
                });
                setClipToOutline(false);
                setStateListAnimator(null);
                setSoundEffectsEnabled(true);

                setOnClickListener(v -> {
                    if (boundApp == null) return;
                    if (!reorderMode) launchApp(boundApp, v);
                    // In reorder mode clicks are consumed but do nothing — menu buttons handle confirm/cancel
                });

                setOnLongClickListener(v -> {
                    if (boundApp == null || reorderMode) return true;
                    enterReorderMode(boundIndex);
                    return true;
                });

                setOnFocusChangeListener((v, f) -> {
                    if (f) invalidateOutline();   // tile may have changed since the last focus
                    invalidate();                 // add or remove the focus sheen
                    // setApps() hides the old cells one by one while rebuilding
                    // the shelf; if one of them currently holds real focus, that
                    // visibility change is itself capable of moving platform
                    // focus around as a side effect. That's not a real user
                    // navigation — ignore it entirely (including the focusedIndex
                    // bookkeeping below) so it can never race with setApps()'s
                    // own, authoritative focus decision. See rebuildingApps.
                    if (rebuildingApps) return;
                    if (!reorderMode) {
                        animate().cancel();
                        if (fastNav) {
                            // Held D-pad nav — snap scale, skip animator entirely.
                            // Without this, every key-repeat press fires a focus
                            // animation that's cancelled ~50 ms later by the next
                            // press, which both thrashes ViewPropertyAnimator and
                            // leaves cells stuck at intermediate scales when the
                            // hold ends. Snap-scale gives a clean, instant fast-
                            // scroll feel that matches the synced shelf scroll.
                            setScaleX(f ? FOCUS_SCALE : 1f);
                            setScaleY(f ? FOCUS_SCALE : 1f);
                            setTranslationZ(f ? focusShadowZ : 0f);
                            if (f && isAttachedToWindow() && getWidth() > 0)
                                positionRing(CellView.this);
                        } else if (f) {
                            // Subtle bouncy focus-IN: OvershootInterpolator(2.8)
                            // ticks the cell ~7-8 % past FOCUS_SCALE then settles.
                            // Reads as a tiny "tap" of life on selection without
                            // dominating the shelf or stressing slow GPUs.
                            // The reused focusUpdateListener keeps the RingView
                            // in lockstep with the cell every frame — and being
                            // pre-allocated, avoids per-focus lambda churn.
                            animate().scaleX(FOCUS_SCALE).scaleY(FOCUS_SCALE)
                                     .translationZ(focusShadowZ)
                                     .setDuration(FOCUS_DUR_MS)
                                     .setInterpolator(FOCUS_IN_BOUNCE)
                                     .setUpdateListener(focusUpdateListener)
                                     .start();
                        } else {
                            // Plain decelerate shrink on focus-out — no bounce,
                            // matches Material spec for de-selection. Clear the
                            // update listener so the lambda doesn't fire pointlessly
                            // during the unfocus tween (it's a no-op anyway since
                            // !isFocused, but the dispatch cost is real).
                            animate().scaleX(1f).scaleY(1f)
                                     .translationZ(0f)
                                     .setDuration(UNFOCUS_DUR_MS)
                                     .setInterpolator(FOCUS_EASE)
                                     .setUpdateListener(null)
                                     .start();
                        }
                    }
                    invalidate();
                    if (f) {
                        focusedIndex = boundIndex;
                        if (!reorderMode) {
                            // Position the ring SYNCHRONOUSLY here. By the time we get
                            // a focus-gain callback, requestFocusOnIndex has already
                            // run ensureVisible+fillVisible+bindCell, which means
                            // cv.layout() has been called and getLocationOnScreen()
                            // returns the final stable coordinates. Posting the call
                            // produced a 1-frame ring lag during fast d-pad presses
                            // (each press hid the ring on the prior cell, so the user
                            // saw the ring "disappear" between consecutive cells).
                            if (isAttachedToWindow() && getWidth() > 0)
                                positionRing(CellView.this);
                            // Skip the smooth-scroll path during snap navigation —
                            // requestFocusOnIndex already called ensureVisibleSync().
                            if (!fastNav) ensureVisible(boundIndex);
                        }
                    }
                    // Don't hide the ring on focus loss — the next cell to gain
                    // focus will reposition it in the SAME frame. Hiding here
                    // produced the "ring stutters across only a handful of apps
                    // during fast scroll" artefact, because the brief INVISIBLE
                    // state was visible to the user between every key press.
                    // The ring is hidden explicitly when:
                    //   • focus leaves the shelf entirely (handled by the
                    //     globalFocusListener on the root)
                    //   • the activity exits or the shelf is re-populated
                    //   • a touch interaction begins on the shelf
                });

                setOnKeyListener((v, kc, ev) -> {
                    if (reorderMode) {
                        boolean isCenterKey = kc == KeyEvent.KEYCODE_DPAD_CENTER
                                || kc == KeyEvent.KEYCODE_ENTER
                                || kc == KeyEvent.KEYCODE_BUTTON_A;

                        // Clear the suppression latch on KEY_UP so the next press works normally.
                        if (isCenterKey && ev.getAction() == KeyEvent.ACTION_UP) {
                            suppressCenterUntilUp = false;
                            return true; // consume — don't treat KEY_UP as a confirm
                        }
                        // Suppress repeating center-key presses until the key is fully released.
                        if (isCenterKey && suppressCenterUntilUp) return true;

                        if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;

                        if (moveActive) {
                            // Stage 2 — Move confirmed: LEFT/RIGHT reorder,
                            // DOWN carries the app into the drawer grid,
                            // OK / BACK commit.
                            switch (kc) {
                                case KeyEvent.KEYCODE_DPAD_LEFT:
                                    swapWithNeighbour(dragIndex - 1); return true;
                                case KeyEvent.KEYCODE_DPAD_RIGHT:
                                    swapWithNeighbour(dragIndex + 1); return true;
                                case KeyEvent.KEYCODE_DPAD_DOWN:
                                    LauncherActivity.this.continueMoveInDrawer(); return true;
                                case KeyEvent.KEYCODE_DPAD_CENTER:
                                case KeyEvent.KEYCODE_ENTER:
                                case KeyEvent.KEYCODE_BUTTON_A:
                                case KeyEvent.KEYCODE_BACK:
                                    exitReorderMode(true); return true;   // commit
                                default:
                                    return true;   // swallow UP — nothing above the shelf to move into
                            }
                        }

                        // Stage 1 — menu shown: UP/DOWN navigate, OK selects.
                        switch (kc) {
                            case KeyEvent.KEYCODE_DPAD_LEFT:
                            case KeyEvent.KEYCODE_DPAD_RIGHT:
                                return true;   // no move until "Move" is confirmed
                            case KeyEvent.KEYCODE_DPAD_UP:
                                menuSelection = menuNavSel(menuSelection, -1); updateMenuHighlight(); return true;
                            case KeyEvent.KEYCODE_DPAD_DOWN:
                                menuSelection = menuNavSel(menuSelection, +1); updateMenuHighlight(); return true;
                            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
                            case KeyEvent.KEYCODE_BUTTON_A:
                                if      (menuSelection == MENU_UNINSTALL)   triggerUninstall();
                                else if (menuSelection == MENU_APP_INFO)    triggerAppInfo();
                                else if (menuSelection == MENU_HIDE)        RecyclingShelfView.this.onMenuHide();
                                else if (menuSelection == MENU_CHANGE_ICON) RecyclingShelfView.this.onMenuChangeIcon();
                                else if (menuSelection == MENU_RESET_ICON)  RecyclingShelfView.this.onMenuResetIcon();
                                else if (menuSelection == MENU_RENAME)      RecyclingShelfView.this.onMenuRename();
                                else                                        enterActiveMove();   // MOVE
                                return true;
                            case KeyEvent.KEYCODE_BACK:
                                exitReorderMode(false); return true;
                            default: return false;
                        }
                    }

                    boolean isCenterKey = kc == KeyEvent.KEYCODE_DPAD_CENTER
                            || kc == KeyEvent.KEYCODE_ENTER
                            || kc == KeyEvent.KEYCODE_BUTTON_A;

                    if (isCenterKey) {
                        if (ev.getAction() == KeyEvent.ACTION_DOWN) {
                            if (ev.getRepeatCount() == 0) {
                                centerKeyDownAt = System.currentTimeMillis();
                                longPressArmed  = true;
                                longPressFired  = false;
                            } else if (longPressArmed && !longPressFired) {
                                long held = System.currentTimeMillis() - centerKeyDownAt;
                                if (held >= 600 && boundApp != null && !reorderMode) {
                                    longPressFired = true;
                                    longPressArmed = false;
                                    centerKeyDownAt = 0;
                                    suppressCenterUntilUp = true; // block repeat/UP from immediately exiting
                                    enterReorderMode(boundIndex);
                                }
                            }
                            return true;
                        }
                        if (ev.getAction() == KeyEvent.ACTION_UP) {
                            boolean wasArmed = longPressArmed;
                            longPressArmed  = false;
                            longPressFired  = false;
                            centerKeyDownAt = 0;
                            if (wasArmed && !reorderMode) {
                                // Play TV-style click sound on confirm. No haptics.
                                playSoundEffect(SoundEffectConstants.CLICK);
                                performClick();
                            }
                            return true;
                        }
                        return false;
                    }

                    if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
                    switch (kc) {
                        case KeyEvent.KEYCODE_DPAD_LEFT:
                            // Snap (instant) when the key is being held down so
                            // the user gets the fast-scroll they pressed for.
                            // First press (repeatCount==0) still gets the smooth
                            // glide for a polished single-step feel.
                            requestFocusOnIndex(boundIndex - 1, ev.getRepeatCount() > 0);
                            return true;
                        case KeyEvent.KEYCODE_DPAD_RIGHT:
                            requestFocusOnIndex(boundIndex + 1, ev.getRepeatCount() > 0);
                            return true;
                        case KeyEvent.KEYCODE_DPAD_UP: {
                            View up = mapperBtnView != null ? mapperBtnView : netBtn;
                            if (up != null) up.requestFocus();
                            return true;
                        }
                        case KeyEvent.KEYCODE_DPAD_DOWN:
                            // v1.5.0: DOWN on a home cell pulls down the app
                            // drawer (TV style). The drawer mirrors the
                            // current order and lands focus on the same app.
                            // If there are no apps to show, openDrawer no-ops
                            // and we still consume so focus stays put (avoids
                            // the platform "focus-blocked" beep on some ROMs).
                            openDrawer();
                            return true;
                        default: return false;
                    }
                });
            }

            void triggerUninstall() {
                if (boundApp == null) return;
                if (boundApp.tvInputId != null) { exitReorderMode(false); return; }   // not for inputs
                if (boundApp.shortcutId != null) {
                    AppInfo shortcut = boundApp;
                    boolean wasHome = boundIndex < splitHomeCount(countVisible(appList));
                    exitReorderMode(false);
                    removePinnedShortcut(shortcut, wasHome, -1);
                    return;
                }
                final AppInfo appToUninstall = boundApp;
                final Uri pkgUri = Uri.fromParts("package", appToUninstall.packageName, null);

                // Always exit reorder mode FIRST so the dialog opens cleanly
                // and the menu doesn't linger if the user dismisses the system
                // confirmation. The package broadcast receiver will refresh
                // the app list automatically when the uninstall completes.
                exitReorderMode(false);

                // ACTION_DELETE is the modern, non-deprecated path and is
                // wired up by every PackageInstaller variant (including TV
                // ROMs running Android 14+). EXTRA_RETURN_RESULT is removed
                // because (a) it's only honoured by the deprecated
                // ACTION_UNINSTALL_PACKAGE entry point and (b) it caused the
                // result code to come back as RESULT_CANCELED on successful
                // uninstall on several TV ROMs, which masked the success.
                Intent primary = new Intent(Intent.ACTION_DELETE, pkgUri)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (tryUninstall(primary)) { armHomeUninstall(appToUninstall); return; }

                @SuppressWarnings("deprecation")
                Intent fallback = new Intent(Intent.ACTION_UNINSTALL_PACKAGE, pkgUri)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (tryUninstall(fallback)) { armHomeUninstall(appToUninstall); return; }

                showError(getString(R.string.toast_cannot_uninstall, appToUninstall.label));
            }

            /** Record that a home-row app is being uninstalled so the
             *  package-removed reconcile shrinks the home row by one. In
             *  single-row mode only apps inside the saved row-and-grid split
             *  count as home. Cancel-safe: the reconcile only acts once the
             *  package is confirmed gone. No drawer refocus — the drawer is
             *  closed when uninstalling from the home screen. */
            private void armHomeUninstall(AppInfo app) {
                LauncherActivity.this.pendingUninstallPkg     = app.packageName;
                LauncherActivity.this.pendingUninstallWasHome =
                        boundIndex < splitHomeCount(countVisible(appList));
                LauncherActivity.this.pendingDrawerRefocus    = -1;
            }

            /** Open the system "App info" page for the focused app.
             *  Always exits reorder mode first so the menu doesn't linger
             *  behind the settings activity (and so the user comes back to
             *  a clean shelf). Falls back to a toast if no Settings app on
             *  the device handles ACTION_APPLICATION_DETAILS_SETTINGS — that
             *  path is well-supported but cheap-TV ROMs occasionally strip it. */
            void triggerAppInfo() {
                if (boundApp == null) return;
                if (boundApp.isSynthetic()) { exitReorderMode(false); return; }   // not a package
                final String pkg = boundApp.packageName;
                exitReorderMode(false);
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", pkg, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    if (i.resolveActivity(pm) != null) { startActivity(i); return; }
                } catch (Exception ignored) {}
                showError(getString(R.string.toast_no_app_info));
            }

            private boolean tryUninstall(Intent intent) {
                try {
                    if (intent.resolveActivity(pm) == null) return false;
                    // Plain startActivity — we don't need a result. The
                    // PACKAGE_REMOVED broadcast triggers loadApps() reliably
                    // across every Android version we support.
                    startActivity(intent);
                    return true;
                } catch (Exception ignored) { return false; }
            }

            @Override protected void onDraw(Canvas canvas) {
                int w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;

                float cx  = w / 2f;
                float icy = icyOffset;

                // Glass glare, rim and glow (X6) on the focused card. A bare
                // logo with no card behind it has no surface to catch the light.
                boolean lit = isFocused() && !rebuildingApps && !reorderMode
                        && !freeFormTiles.contains(iconBitmap);
                FocusGlow glow = focusGlow();   // asked on every draw, so it is built early
                if (lit && glow != null && iconBitmap != null && !iconBitmap.isRecycled()) {
                    if (glowFor != iconBitmap) {
                        glowFor = iconBitmap;
                        glowColor = FocusGlow.colorOf(iconBitmap);
                    }
                    glow.draw(canvas, cx - bannerW / 2f, icy - bannerH / 2f, glowColor);
                }
                drawIcon(canvas, cx, icy);
                if (lit) {
                    focusSheen.draw(canvas, cx - bannerW / 2f, icy - bannerH / 2f);
                }

                // Show label: always for focused+normal, always for drag target in reorder.
                //
                // The !rebuildingApps guard closes a gap the ring-position
                // fix above doesn't: isFocused() reads real, low-level
                // Android focus state directly, completely bypassing
                // CellView's own OnFocusChangeListener (and therefore the
                // rebuildingApps suppression inside it). During the
                // teardown-and-rebuild window the platform can genuinely,
                // if transiently, hand real focus to some other still-
                // attached cell as a side effect of the GONE calls -- the
                // ring correctly ignores that now, but onDraw() doesn't go
                // through the listener at all, so isFocused() would still
                // honestly report "yes" for whichever cell the platform
                // picked and draw ITS label for a frame: a small, fast
                // label flash on the wrong cell with the ring itself
                // staying put. Suppressing the label the same way the ring
                // is suppressed -- for the identical window, using the
                // identical flag -- closes this the same way.
                // The bottom favorites bar is intentionally label-free so the
                // wallpaper remains the dominant default-home surface. The
                // selected app name appears only after entering the lower grid.
            }

            private void drawIcon(Canvas canvas, float cx, float icy) {
                if (iconBitmap != null && !iconBitmap.isRecycled()) {
                    float hw = iconBitmap.getWidth() / 2f, hh = iconBitmap.getHeight() / 2f;
                    canvas.drawBitmap(iconBitmap, cx - hw, icy - hh, iconPaint);
                } else {
                    // Rounded-rect banner-tile placeholder.
                    float hw = bannerW / 2f, hh = bannerH / 2f;
                    phRect.set(cx - hw, icy - hh, cx + hw, icy + hh);
                    canvas.drawRoundRect(phRect, bannerCorner, bannerCorner, sPhFill);
                    float in = phStroke / 2f;
                    phRect.set(cx - hw + in, icy - hh + in, cx + hw - in, icy + hh - in);
                    canvas.drawRoundRect(phRect, bannerCorner, bannerCorner, phRing);
                }
            }



            void syncFocusedVisual() {
                if (!isFocused()) return;
                animate().cancel();
                animate().setUpdateListener(null);
                setScaleX(FOCUS_SCALE);
                setScaleY(FOCUS_SCALE);
                setTranslationZ(focusShadowZ);
            }

            @Override public void setIconBitmap(Bitmap bmp) { iconBitmap = bmp; invalidateOutline(); invalidate(); }

            // ── IconTarget ──────────────────────────────────────────────
            @Override public String  iconTargetPackage() { return boundApp != null ? boundApp.packageName : null; }
            @Override public boolean iconTargetVisible() { return getVisibility() == View.VISIBLE; }

            void bind(AppInfo app, int index) {
                boundApp = app; boundIndex = index;
                setContentDescription(app.label);
                Bitmap cached = bannerCache != null ? bannerCache.get(app.packageName) : null;
                if (cached != null) {
                    if (cached != iconBitmap) { iconBitmap = cached; invalidate(); }
                } else {
                    // Icon not yet loaded — clear any stale bitmap and request load
                    if (iconBitmap != null) { iconBitmap = null; invalidate(); }
                    loadBannerAsync(app, this);
                }
            }
        }
    }

    /**
     * v1.5.0 pull-down app drawer — a vertical recycling grid that reuses the
     * exact same recycling technique as {@link RecyclingShelfView}: a
     * {@code pool} of recycled cells, an {@code attached} {@link SparseArray}
     * keyed by flat app index, and an {@link OverScroller} for fling. It is
     * the drawer counterpart of the horizontal shelf and shares the icon
     * pipeline (via {@link IconTarget}), the focus {@link RingView}, and the
     * reorder context menu (via {@link ReorderHost}).
     *
     * <h3>Layout (driven by {@link HomeDrawerModel})</h3>
     * {@link HomeDrawerModel#COLS} cells per row. Row 0 is the home row — the
     * first {@code homeCount} apps, rendered centred to mirror the bottom home
     * shelf exactly. Rows 1+ hold the remaining apps, {@code COLS} per row,
     * left-aligned within a horizontally-centred grid block; the last row is a
     * left-aligned remainder. {@code displayed} is the visible (non-hidden)
     * app list and the rendering source of truth, identical in spirit to the
     * shelf's {@code displayed}.
     *
     * <h3>Reorder (two stage)</h3>
     * A long-press opens the shared Move / App Info / Uninstall menu (stage 1,
     * D-pad UP/DOWN cycles, CENTER confirms). Choosing Move enters the active
     * 2-D move (stage 2) where UP/DOWN/LEFT/RIGHT relocate the app via
     * {@link HomeDrawerModel}; pushing an app up across the home boundary
     * promotes it into the home row, pushing a home app down demotes it. Each
     * move mirrors the new order into {@link #appList} (keeping hidden apps
     * pinned) so a mid-reorder reconcile stays consistent; the order +
     * {@code homeCount} are persisted on commit.
     */
    final class AppDrawer extends ViewGroup implements ReorderHost {

        private static final int BUFFER_ROWS = 2;

        private final ArrayList<DrawerCell>   pool     = new ArrayList<>(layoutColumns * 4);
        private final SparseArray<DrawerCell> attached = new SparseArray<>();
        private final OverScroller scroller;
        private VelocityTracker velTracker;
        private float lastTouchY;
        private boolean touchScrolling = false;

        /** Visible (non-hidden) app list — the drawer's rendering source of
         *  truth, snapshotted from the activity on every {@link #setApps}.
         *  In a usage sort it is that order, not the saved one. */
        private final ArrayList<AppInfo> displayed = new ArrayList<>();
        /** The usage {@link #displayed} was ordered with (see setApps). */
        Map<String, AppUsage.Stat> shownUsage;
        /** {@link #displayed} is in a usage order, so Move is off: it would
         *  save this order over the user's custom one. */
        boolean usageSorted;

        private final int cellW, cellH, sidePad, stride, rowGap, rowStride, topPad, bottomPad;
        private int gridLeft = 0;   // left edge of the centred grid block (rows 1+)
        private int scrollY  = 0;
        private int contentH = 0;
        private final TvGlassRim favoritesGlass;
        /** The plate's left and right rims (their own color term). */
        private final TvGlassRim favoritesSideGlass;
        /** Plate interior: the grid backdrop bitmap again, lifted
         *  (TvGlass.gridPlateLiftMatrix), inside the plate's round rect. */
        private final Paint plateFill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Matrix plateFillMatrix = new Matrix();
        private final RectF plateRect = new RectF();
        private final int[] plateLoc = new int[2];
        private final int[] plateLayerLoc = new int[2];
        private Bitmap plateFillFor;
        /** One glow mask for every drawer cell (they share the card size), or
         *  null while it is being built for a new card size or corner setting. */
        FocusGlow focusGlow() {
            return focusGlows.get(tileWpx, bannerHpx, tileCornerPx, FOCUS_SCALE);
        }

        int     focusedIndex = 0;
        boolean reorderMode  = false;
        boolean moveActive   = false;   // stage 2: D-pad performs 2-D moves
        /** True from the start of {@link #close} until its end-action runs (or
         *  {@link #forceHide}/{@link #open}). Guards against the close being
         *  re-triggered by held DPAD-UP key-repeat at the top row: without it,
         *  each repeat re-entered closeDrawer -> close(), cancelling and
         *  restarting the fade so it never completed while the key was held —
         *  leaving the drawer faded to ~0 over bare wallpaper with the shelf
         *  still hidden (the "stuck on wallpaper, no apps" bug). */
        boolean closing      = false;
        int     dragIndex    = -1;
        int     menuSelection = RecyclingShelfView.MENU_MOVE;
        boolean fastNav      = false;
        // See RecyclingShelfView.rebuildingApps — same fix, same reason,
        // mirrored here so the drawer is not exposed to the identical
        // focus-corruption risk on a package-broadcast reconcile that
        // lands while the drawer happens to be open and focused.
        boolean rebuildingApps = false;

        // See RecyclingShelfView.setAppsGen — every applyShelfApps() call
        // reaches this drawer too (not only when it's open), so the same
        // two-calls-in-quick-succession race the shelf guards against
        // (cache fast-path immediately followed by the PM-scan reconcile)
        // reaches setApps() here just as often. Same fix: each call takes
        // a ticket, and a superseded call's posted focus-restore checks the
        // ticket is still current before touching rebuildingApps or focus.
        int setAppsGen = 0;

        AppDrawer(Context ctx) {
            super(ctx);
            scroller = new OverScroller(ctx, SCROLL_EASE);
            cellW     = tileWpx;
            cellH     = cellHpx;
            sidePad   = rowLayout.gap / 2;
            stride    = rowLayout.stride();
            // P1: favorites tile top 60 + padding, then one pitch per row
            // (tvOS at 6: tile tops 100, 360, 620, 880 px).
            rowGap    = rowLayout.rowGap;
            rowStride = cellH + rowGap;
            topPad    = rowLayout.gridFirstTileTop;
            bottomPad = rowLayout.gridBottomPad;
            applyVeil();
            setFocusable(false);
            setClickable(true);
            setClipChildren(false);
            setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
            setWillNotDraw(false);
            // tvOS grid plate (references/grid section 3), its own rim and
            // corner (the home plate keeps RIM_PLATE and 61 px). The drawer
            // is its callback, so the rim takes the picture's color.
            favoritesGlass = new TvGlassRim(TvGlass.RIM_GRID_PLATE, rowLayout.gridRadius);
            favoritesGlass.setCallback(this);
            favoritesSideGlass = new TvGlassRim(TvGlass.RIM_GRID_PLATE_SIDES, rowLayout.gridRadius);
            favoritesSideGlass.setCallback(this);
            plateFill.setColorFilter(new ColorMatrixColorFilter(
                    new ColorMatrix(TvGlass.gridPlateLiftMatrix())));
        }

        /** Keep the veil translucent enough that the wallpaper blur remains
         *  visible. API 26-30 has a downsampled blur layer too, so it no longer
         *  needs the old near-opaque dark fallback. The system wallpaper is not
         *  blurred, so it gets a darker veil to keep labels readable. */
        void applyVeil() {
            setBackgroundColor(systemWallpaper ? 0x99121216   // 60%, unblurred
                    : GlassPath.liveBlur()
                    ? 0x3326262B      // 20% tint over hardware RenderEffect
                    : 0x00000000);    // none: TvGlass GRID darkens for labels
        }

        /** Clamped, effective home-row size for the current visible count. */
        private int hc() { return LauncherActivity.this.effectiveHomeCount(displayed.size()); }

        // ── ReorderHost (shared context menu) ────────────────────────────
        @Override public int menuSelection() { return menuSelection; }
        @Override public boolean menuAppIsInput() {
            return dragIndex >= 0 && dragIndex < displayed.size()
                    && displayed.get(dragIndex).tvInputId != null;
        }
        @Override public boolean menuAppIsShortcut() {
            return dragIndex >= 0 && dragIndex < displayed.size()
                    && displayed.get(dragIndex).shortcutId != null;
        }
        @Override public boolean menuAppHasCustomIcon() {
            AppInfo app = (dragIndex >= 0 && dragIndex < displayed.size())
                    ? displayed.get(dragIndex) : null;
            CustomIconStore store = LauncherActivity.this.customIconStore;
            return app != null && store != null && store.has(app.packageName);
        }
        @Override public void onMenuHide() {
            if (!reorderMode) return;
            menuSelection = RecyclingShelfView.MENU_HIDE;
            triggerHide();
        }
        @Override public void onMenuUninstall() {
            if (!reorderMode) return;
            menuSelection = RecyclingShelfView.MENU_UNINSTALL;
            triggerUninstall();
        }
        @Override public void onMenuAppInfo() {
            if (!reorderMode) return;
            menuSelection = RecyclingShelfView.MENU_APP_INFO;
            triggerAppInfo();
        }
        @Override public void onMenuChangeIcon() {
            if (!reorderMode) return;
            menuSelection = RecyclingShelfView.MENU_CHANGE_ICON;
            int idx = dragIndex;
            AppInfo app = (idx >= 0 && idx < displayed.size()) ? displayed.get(idx) : null;
            exitReorderMode(false);
            LauncherActivity.this.pendingDrawerFocusIdx = Math.max(0, idx);
            LauncherActivity.this.keepDrawerOpenOnResume =
                    LauncherActivity.this.openCustomIconPicker(app);
        }
        @Override public void onMenuResetIcon() {
            if (!reorderMode) return;
            menuSelection = RecyclingShelfView.MENU_RESET_ICON;
            AppInfo app = (dragIndex >= 0 && dragIndex < displayed.size())
                    ? displayed.get(dragIndex) : null;
            exitReorderMode(false);
            LauncherActivity.this.resetCustomIcon(app);
        }
        @Override public void onMenuRename() {
            if (!reorderMode) return;
            menuSelection = RecyclingShelfView.MENU_RENAME;
            int idx = dragIndex;
            AppInfo app = (idx >= 0 && idx < displayed.size()) ? displayed.get(idx) : null;
            exitReorderMode(false);
            LauncherActivity.this.showRenameDialog(app, true, idx);
        }
        @Override public void onMenuMove() {
            if (!reorderMode || usageSorted) return;
            menuSelection = RecyclingShelfView.MENU_MOVE;
            enterActiveMove();   // Move confirm → stage 2 (2-D move)
        }
        @Override public boolean menuAllowsMove() { return !usageSorted; }

        /** @param apps what to show, already in display order
         *  @param u    the usage that order came from, or null */
        void setApps(List<AppInfo> apps, int hcIgnored, Map<String, AppUsage.Stat> u) {
            final int myGen = ++setAppsGen;
            shownUsage = u;
            usageSorted = LauncherActivity.this.allAppsUsageSorted(u);
            if (reorderMode) exitReorderMode(false);
            hideContextMenu();
            // See RecyclingShelfView.setApps for the full rationale: capture
            // the intended focus target and suppress the cell listener's
            // focusedIndex bookkeeping while the old cells are hidden, so a
            // platform focus reassignment triggered by that visibility
            // change can't clobber it before this method applies its own
            // decision.
            final int keepIdx = focusedIndex;
            rebuildingApps = true;
            for (int i = 0; i < attached.size(); i++) {
                DrawerCell cv = attached.valueAt(i);
                if (cv.boundApp != null) {
                    List<IconTarget> waiters = LauncherActivity.this.bannerInflight.get(cv.boundApp.packageName);
                    if (waiters != null) waiters.remove(cv);
                }
                cv.iconBitmap = null;
                cv.setVisibility(GONE); pool.add(cv);
            }
            attached.clear();
            // rebuildingApps deliberately stays true past this point — see
            // RecyclingShelfView.setApps's extended note on why an early
            // reset here (the drawer used to reset it right on the next
            // line) leaves the requestLayout() gap unprotected and lets a
            // platform focus reassignment during that pass paint the ring
            // on the wrong drawer cell for a frame. It's cleared below:
            // inside the posted callback when one is coming (the normal
            // "drawer is open" case — the callback's requestFocusOnIndex
            // is the authoritative call this suppression is protecting),
            // or immediately when none is coming (drawer not visible / no
            // apps — nothing will ever reach the posted branch to clear it,
            // so there is no gap left to protect and leaving it true would
            // wedge every future DrawerCell focus/label update).
            displayed.clear();
            if (apps != null && !apps.isEmpty()) displayed.addAll(apps);
            if (displayed.isEmpty()) { focusedIndex = 0; scrollY = 0; }
            else focusedIndex = Math.min(keepIdx, displayed.size() - 1);
            recomputeContentHeight();
            requestLayout();
            // No eager pre-warm of the whole list: banner tiles are heavier
            // than chip icons, so cells load their banner lazily on bind
            // (visible rows only) via loadBannerAsync — fillVisible warms more
            // as the grid scrolls. Pre-warming all N here would decode every
            // app's banner up front, which the user explicitly flagged as a
            // perf concern.
            // Focus is normally driven by open(); but if a package-broadcast
            // reconcile rebuilds us while the drawer is already open, re-focus
            // the (clamped) current index after the relayout so focus is not
            // silently lost mid-browse.
            if (getVisibility() == View.VISIBLE && !displayed.isEmpty()) {
                final int fi = focusedIndex;
                post(() -> {
                    // A newer setApps() has since started (see
                    // RecyclingShelfView's identical check) — that call is
                    // authoritative now, not this one. Leave rebuildingApps
                    // alone: it's either already false (the newer call's own
                    // branch beat us here) or the newer call is still
                    // mid-teardown and will settle it itself.
                    if (myGen != setAppsGen) return;
                    rebuildingApps = false;
                    if (getVisibility() == View.VISIBLE) requestFocusOnIndex(fi, true);
                });
            } else {
                // No focus-restore callback is being posted for this call
                // (drawer not visible, or nothing to focus), so nothing will
                // clear the flag later — clear it now. Safe: with no posted
                // callback there is no requestLayout() gap left to guard.
                rebuildingApps = false;
            }
        }

        private void recomputeContentHeight() {
            int rows = HomeDrawerModel.rowCount(layoutColumns, displayed.size(), hc());
            contentH = topPad + blockHeight(rows) + bottomPad;
        }

        /** Pixel height of the {@code rows} themselves (no leading/trailing
         *  padding): rows*cellH + gaps between them. */
        private int blockHeight(int rows) {
            if (rows <= 0) return 0;
            return rows * cellH + (rows - 1) * rowGap;
        }

        /** Content-space Y of row 0: always {@code topPad}, so the favorites
         *  plate sits at the top like tvOS even with few apps (H2B). */
        private int firstRowTop() {
            return topPad;
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            // MATCH_PARENT in both axes — the FrameLayout passes EXACTLY specs.
            setMeasuredDimension(
                    resolveSize(getSuggestedMinimumWidth(),  wSpec),
                    resolveSize(getSuggestedMinimumHeight(), hSpec));
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l;
            if (w > 0) gridLeft = rowLayout.rowLeft(w, layoutColumns);
            scrollY = clampScrollY(scrollY);
            fillVisible();
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w > 0) gridLeft = rowLayout.rowLeft(w, layoutColumns);
            recomputeContentHeight();
            repositionAttached(); fillVisible();
        }

        @Override protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (velTracker != null) { velTracker.recycle(); velTracker = null; }
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (!favoritesBackground) return;
            int favorites = hc();
            if (favorites <= 0) return;
            // H2B: the home plate's size (230 px), centered on the tiles.
            float top = At4kHomeLayout.favoritesPlateTop(
                    firstRowTop(), scrollY, plateHpx, bannerHpx);
            float bottom = top + plateHpx;
            if (bottom < 0f || top > getHeight()) return;
            // Bounds stay at (0,0,w,h) and scrolling only moves the canvas,
            // so a scroll frame rebuilds no gradient; the rim only moves its
            // picture sample (TvGlassRim.setCanvasOffset).
            int left = rowLayout.plateLeft;
            int y = Math.round(top);
            favoritesGlass.setBounds(0, 0, getWidth() - 2 * left, Math.round(bottom) - y);
            favoritesGlass.setCanvasOffset(left, y);
            favoritesSideGlass.setBounds(favoritesGlass.getBounds());
            favoritesSideGlass.setCanvasOffset(left, y);
            drawPlateFill(left, y, getWidth() - left, Math.round(bottom), canvas);
            int save = canvas.save();
            canvas.translate(left, y);
            favoritesGlass.draw(canvas);
            favoritesSideGlass.draw(canvas);
            canvas.restoreToCount(save);
        }

        /** tvOS grid plate interior (references/grid section 3): the
         *  backdrop under it, lifted by gain plus offset. API 26-30 path
         *  only, where the backdrop is our own bitmap; elsewhere the plate
         *  is the rim alone, as before. */
        private void drawPlateFill(int l, int t, int r, int b, Canvas canvas) {
            Bitmap bg = gridBackdropBitmap();
            ImageView layer = drawerBlurLayer;
            if (bg == null || layer == null || layer.getVisibility() != View.VISIBLE) return;
            if (bg != plateFillFor) {
                plateFillFor = bg;
                plateFill.setShader(new BitmapShader(bg,
                        Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            }
            // Backdrop bitmap -> screen (FIT_XY, as the layer draws it) ->
            // this view's canvas.
            getLocationOnScreen(plateLoc);
            int[] lay = plateLayerLoc;
            layer.getLocationOnScreen(lay);
            plateFillMatrix.setScale((float) layer.getWidth() / bg.getWidth(),
                    (float) layer.getHeight() / bg.getHeight());
            plateFillMatrix.postTranslate(lay[0] - plateLoc[0], lay[1] - plateLoc[1]);
            plateFill.getShader().setLocalMatrix(plateFillMatrix);
            float rad = rowLayout.gridRadius;
            plateRect.set(l, t, r, b);
            canvas.drawRoundRect(plateRect, rad, rad, plateFill);
        }

        private int rowLeftPad(int row, int len) {
            int hc = hc();
            if (hc > 0 && row == 0) {
                // Home row: centre its (≤ COLS) cells within the view width,
                // pixel-mirroring the bottom home shelf's centring.
                int w = getWidth() > 0 ? getWidth() : screenW;
                return rowLayout.rowLeft(w, len);
            }
            return gridLeft;   // rows 1+ left-aligned at the centred block edge
        }

        private int cellLeft(int index) {
            int hc = hc();
            int row = HomeDrawerModel.rowOf(layoutColumns, index, hc);
            int col = HomeDrawerModel.colOf(layoutColumns, index, hc);
            int len = HomeDrawerModel.rowLength(layoutColumns, row, displayed.size(), hc);
            return rowLeftPad(row, len) + col * stride + sidePad;
        }
        private int cellTop(int index) {
            int row = HomeDrawerModel.rowOf(layoutColumns, index, hc());
            return firstRowTop() + row * rowStride - scrollY;
        }

        private int scrollYMax() { return Math.max(0, contentH - getHeight()); }
        private int clampScrollY(int y) { return Math.max(0, Math.min(y, scrollYMax())); }

        private void fillVisible() {
            int h = getHeight();
            if (h == 0 || displayed.isEmpty()) return;
            int hc = hc();
            int size = displayed.size();
            int rows = HomeDrawerModel.rowCount(layoutColumns, size, hc);
            int base = firstRowTop();
            int firstRow = Math.max(0, (scrollY - base) / rowStride - BUFFER_ROWS);
            int lastRow  = Math.min(rows - 1, (scrollY + h - base) / rowStride + BUFFER_ROWS);
            // Detach cells whose row scrolled out (or whose index is now stale).
            for (int i = attached.size() - 1; i >= 0; i--) {
                int idx = attached.keyAt(i);
                int row = HomeDrawerModel.rowOf(layoutColumns, idx, hc);
                if (idx >= size || row < firstRow || row > lastRow) {
                    DrawerCell cv = attached.valueAt(i);
                    if (cv.boundApp != null) {
                        List<IconTarget> waiters = LauncherActivity.this.bannerInflight.get(cv.boundApp.packageName);
                        if (waiters != null) waiters.remove(cv);
                    }
                    cv.iconBitmap = null;
                    cv.setVisibility(GONE); pool.add(cv); attached.removeAt(i);
                }
            }
            // Attach the cells that are now in range.
            for (int row = firstRow; row <= lastRow; row++) {
                int len = HomeDrawerModel.rowLength(layoutColumns, row, size, hc);
                for (int col = 0; col < len; col++) {
                    int idx = HomeDrawerModel.indexAt(layoutColumns, row, col, size, hc);
                    if (idx < 0) continue;
                    if (attached.get(idx) != null) continue;
                    DrawerCell cv = obtainCell(); bindCell(cv, idx); attached.put(idx, cv);
                }
            }
        }

        private DrawerCell obtainCell() {
            if (!pool.isEmpty()) {
                DrawerCell cv = pool.remove(pool.size() - 1);
                cv.animate().cancel();
                cv.animate().setUpdateListener(null).setListener(null);
                cv.setScaleX(1f); cv.setScaleY(1f);
                cv.setTranslationX(0f); cv.setTranslationY(0f);
                cv.setTranslationZ(0f);
                cv.setAlpha(1f);
                cv.iconBitmap = null; cv.boundApp = null; cv.boundIndex = -1;
                cv.setVisibility(VISIBLE); cv.invalidate();
                return cv;
            }
            DrawerCell cv = new DrawerCell(getContext()); addView(cv); return cv;
        }

        private void bindCell(DrawerCell cv, int index) {
            if (index < 0 || index >= displayed.size()) return;
            AppInfo app = displayed.get(index);
            int left = cellLeft(index), top = cellTop(index);
            cv.bind(app, index);
            cv.setAlpha(reorderMode && index != dragIndex ? REORDER_DIM_ALPHA : 1f);
            cv.layout(left, top, left + cellW, top + cellH);
            cv.invalidate();
        }

        private void repositionAttached() {
            for (int i = 0; i < attached.size(); i++) {
                int idx = attached.keyAt(i); DrawerCell cv = attached.valueAt(i);
                int left = cellLeft(idx), top = cellTop(idx);
                if (cv.getWidth() == cellW && cv.getHeight() == cellH) {
                    int dx = left - cv.getLeft();
                    int dy = top  - cv.getTop();
                    if (dx != 0) cv.offsetLeftAndRight(dx);
                    if (dy != 0) cv.offsetTopAndBottom(dy);
                } else {
                    cv.layout(left, top, left + cellW, top + cellH);
                }
            }
        }

        /** Rebind every attached cell to its (possibly new) app and position.
         *  Used after a Move shifts the order so cells reflect the new
         *  identities without a recycle churn. */
        private void rebindAttached() {
            for (int i = 0; i < attached.size(); i++) {
                int idx = attached.keyAt(i);
                if (idx >= 0 && idx < displayed.size()) bindCell(attached.valueAt(i), idx);
            }
        }

        /** Drawer counterpart of {@link RecyclingShelfView#refreshBanner} —
         *  re-decode the banner for any on-screen drawer cell bound to
         *  {@code pkg} after a package update. UI-thread only. */
        void refreshBanner(String pkg) {
            if (pkg == null) return;
            for (int i = 0; i < attached.size(); i++) {
                DrawerCell cv = attached.valueAt(i);
                if (cv != null && cv.boundApp != null
                        && pkg.equals(cv.boundApp.packageName)) {
                    cv.iconBitmap = null;
                    cv.invalidate();
                    LauncherActivity.this.loadBannerAsync(cv.boundApp, cv);
                }
            }
        }

        void refreshLabel(String identity) {
            if (identity == null) return;
            for (int i = 0; i < attached.size(); i++) {
                DrawerCell cv = attached.valueAt(i);
                if (cv != null && cv.boundApp != null
                        && identity.equals(cv.boundApp.packageName)) {
                    cv.bind(cv.boundApp, cv.boundIndex);
                    cv.invalidate();
                }
            }
        }

        private void doScrollTo(int y) {
            int newY = clampScrollY(y);
            if (newY == scrollY) return;
            scrollY = newY;
            repositionAttached(); fillVisible();
            // The home/grid divider is painted by THIS view in dispatchDraw, so
            // it only repaints on a parent invalidate. offsetTopAndBottom on the
            // cells alone left the line frozen during a touch-drag / fast fling
            // (the cells slid, the line didn't). Invalidate so it tracks scroll.
            invalidate();
            if (!reorderMode) {
                DrawerCell fc = attached.get(focusedIndex);
                if (fc != null && fc.isFocused()) LauncherActivity.this.positionRing(fc);
            }
        }

        private void smoothScrollTo(int y) {
            int target = clampScrollY(y);
            int dy = target - scrollY;
            scroller.abortAnimation();
            if (dy == 0) return;
            int dur = Math.max(120, Math.min(260, 120 + Math.abs(dy) / 8));
            scroller.startScroll(0, scrollY, 0, dy, dur);
            postInvalidateOnAnimation();
        }

        @Override public void computeScroll() {
            if (scroller.computeScrollOffset()) {
                doScrollTo(scroller.getCurrY());
                postInvalidateOnAnimation();
            } else if (touchScrolling) {
                touchScrolling = false;
            }
        }

        /** Scroll so the row of {@code index} is fully visible. */
        private void ensureVisible(int index, boolean snap) {
            int viewH = getHeight();
            if (viewH <= 0) return;   // not laid out yet — open()'s retry handles it
            int row = HomeDrawerModel.rowOf(layoutColumns, index, hc());
            int top    = firstRowTop() + row * rowStride;   // content-space (no scroll)
            // tvOS (references/grid section 6): scroll just enough to keep
            // the focused row's top between y 180 and y 750, so row 3 sits
            // at 750 on the way down and row 2 at 230 on the way back up.
            int bandTop = dp(HomeGlass.GRID_SCROLL_TOP_DP);
            int bandBottom = Math.max(bandTop,
                    Math.min(dp(HomeGlass.GRID_SCROLL_BOTTOM_DP), viewH - bannerHpx));
            int target = clampScrollY(HomeGlass.gridScrollTarget(
                    top, scrollY, bandTop, bandBottom, hc() > 0 && row <= 1));
            if (snap) { if (target != scrollY) doScrollTo(target); }
            else      smoothScrollTo(target);
        }

        void requestFocusOnIndex(int idx) { requestFocusOnIndex(idx, false); }
        void requestFocusOnIndex(int idx, boolean snap) {
            if (displayed.isEmpty()) return;
            if (idx < 0) idx = 0;
            if (idx >= displayed.size()) idx = displayed.size() - 1;
            focusedIndex = idx;
            scroller.abortAnimation();
            boolean prevFast = fastNav;
            fastNav = snap;
            try {
                ensureVisible(idx, snap);
                fillVisible();
                DrawerCell cv = attached.get(idx);
                if (cv != null) {
                    cv.requestFocus();
                } else {
                    final int target = idx;
                    final boolean deferredFast = snap;
                    post(() -> {
                        fillVisible();
                        DrawerCell cv2 = attached.get(target);
                        if (cv2 != null) {
                            boolean p = fastNav;
                            fastNav = deferredFast;
                            try {
                                cv2.requestFocus();
                            } finally {
                                fastNav = p;
                            }
                        }
                    });
                }
            } finally { fastNav = prevFast; }
        }

        @Override public boolean onTouchEvent(MotionEvent ev) {
            if (velTracker == null) velTracker = VelocityTracker.obtain();
            velTracker.addMovement(ev);
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    scroller.abortAnimation();
                    lastTouchY = ev.getY();
                    touchScrolling = true;
                    RingView rvd = ringView; if (rvd != null) rvd.setVisibility(View.INVISIBLE);
                    break;
                case MotionEvent.ACTION_MOVE:
                    float dy = lastTouchY - ev.getY(); lastTouchY = ev.getY();
                    doScrollTo(scrollY + (int) dy); break;
                case MotionEvent.ACTION_UP:
                    velTracker.computeCurrentVelocity(1000);
                    int vy = (int) velTracker.getYVelocity();
                    scroller.fling(0, scrollY, 0, -vy, 0, 0, 0, scrollYMax());
                    velTracker.recycle(); velTracker = null;
                    postInvalidateOnAnimation();
                    break;
                case MotionEvent.ACTION_CANCEL:
                    scroller.abortAnimation();
                    if (velTracker != null) { velTracker.recycle(); velTracker = null; }
                    touchScrolling = false;
                    break;
            }
            return true;
        }

        // ── open / close ─────────────────────────────────────────────────
        void open(int focusIdx, float sourceCenterY) {
            open(focusIdx, sourceCenterY, null);
        }

        void open(int focusIdx, float sourceCenterY, Runnable onOpened) {
            closing = false;
            // Defensive: interrupted withLayer() animations can leave a stale
            // hardware texture. Always start from a live, untransformed view.
            animate().cancel();
            animate().setUpdateListener(null);
            setLayerType(LAYER_TYPE_NONE, null);
            setTranslationY(0f);
            setAlpha(0f);
            setVisibility(VISIBLE);

            final int fi = focusIdx;
            // Wait for the now-visible MATCH_PARENT drawer to lay out. Starting
            // at alpha zero prevents a one-frame flash at its resting position.
            post(() -> {
                if (destroyed || closing || getVisibility() != VISIBLE) return;
                fillVisible();
                DrawerCell target = attached.get(fi);
                int h = getHeight() > 0 ? getHeight() : screenH;
                float targetCenterY = LauncherActivity.this.cellIconCenterYInRoot(target);
                float startOffset = Float.isFinite(sourceCenterY)
                        && Float.isFinite(targetCenterY)
                        ? NavigationMotion.surfaceOffsetY(sourceCenterY, targetCenterY, h)
                        : h * 0.06f;
                setTranslationY(startOffset);
                requestFocusOnIndex(fi, true);
                animate().alpha(1f).translationY(0f)
                        .setDuration(DRAWER_ANIM_MS).setInterpolator(SCROLL_EASE)
                        // Flatten the full-screen drawer only while it moves;
                        // there is no steady-state layer or allocation cost.
                        .withLayer()
                        // Keep the optional ring attached while its parent
                        // travels from the home row to the grid.
                        .setUpdateListener(a -> {
                            DrawerCell fc = attached.get(focusedIndex);
                            if (fc != null && fc.isFocused()) {
                                LauncherActivity.this.positionRing(fc);
                            }
                        })
                        .start();
                if (onOpened != null) onOpened.run();
            });
        }

        void close(float targetCenterY, Runnable after) {
            closing = true;
            animate().cancel();
            // Hide the ring up front so it does not trail the surface while
            // the home row and its own selector fade back in underneath.
            RingView rv0 = ringView;
            if (rv0 != null) rv0.setVisibility(View.INVISIBLE);
            int h = getHeight() > 0 ? getHeight() : screenH;
            DrawerCell focusedCell = attached.get(focusedIndex);
            float currentCenterY = LauncherActivity.this.cellIconCenterYInRoot(focusedCell);
            float endOffset = Float.isFinite(targetCenterY)
                    && Float.isFinite(currentCenterY)
                    ? getTranslationY() + NavigationMotion.surfaceOffsetY(
                            targetCenterY, currentCenterY, h)
                    : getTranslationY() + h * 0.06f;
            animate().alpha(0f).translationY(endOffset)
                    .setDuration(DRAWER_ANIM_MS).setInterpolator(SCROLL_EASE)
                    // Clear the open-time ring tracker. ViewPropertyAnimator
                    // retains update listeners across cancel()+start().
                    .setUpdateListener(null)
                    .withLayer()
                    .withEndAction(() -> {
                        setVisibility(GONE);
                        setTranslationY(0f);
                        setAlpha(1f);
                        setLayerType(LAYER_TYPE_NONE, null);
                        closing = false;
                        if (after != null) after.run();
                    }).start();
        }

        /** Dismiss instantly with no animation (used from onPause where the
         *  close tween can't run). */
        void forceHide() {
            closing = false;
            if (reorderMode) exitReorderMode(false);
            animate().cancel();
            // animate().cancel() does not reliably run withLayer()'s own restore
            // (see close()'s withEndAction comment) — if forceHide() interrupts
            // an in-flight close/open tween, the view can be left pinned at
            // LAYER_TYPE_HARDWARE holding a stale texture. Reset explicitly so
            // the drawer's next open() starts from a clean, live-rendered state.
            setLayerType(LAYER_TYPE_NONE, null);
            setVisibility(GONE);
            setTranslationY(0f); setAlpha(1f);
            LauncherActivity.this.applyDrawerBlur(false, false);
            LauncherActivity.this.setHomeChromeVisible(true);
            RingView rv = ringView;
            if (rv != null) rv.setVisibility(View.INVISIBLE);
        }

        // ── reorder ──────────────────────────────────────────────────────
        void enterReorderMode(int idx) {
            if (reorderMode || idx < 0 || idx >= displayed.size()) return;
            reorderMode = true;
            moveActive  = false;
            dragIndex   = idx;
            focusedIndex = idx;
            menuSelection = RecyclingShelfView.MENU_MOVE;
            LauncherActivity.this.menuHost = this;
            LauncherActivity.this.ensureMenuOverlay();
            syncReorderDimming();
            DrawerCell cv = attached.get(idx);
            if (cv != null) {
                LauncherActivity.this.showContextMenu(cv);
                if (usageSorted) {
                    // Move is hidden; start on the row above it instead.
                    menuSelection = menuStartWithoutMove();
                    updateMenuHighlight();
                }
            }
            post(() -> { DrawerCell c = attached.get(dragIndex);
                         if (c != null) LauncherActivity.this.positionRing(c); });
        }

        /** Apply alpha to every attached drawer card before the next frame.
         *  The render thread receives one property transaction regardless of
         *  card size, row count, or recycler attachment order. */
        private void syncReorderDimming() {
            for (int i = 0; i < attached.size(); i++) {
                int idx = attached.keyAt(i);
                attached.valueAt(i).setAlpha(reorderMode && idx != dragIndex
                        ? REORDER_DIM_ALPHA : 1f);
            }
        }

        /** Stage-2 entry: hide the menu; D-pad now performs 2-D moves. */
        private void enterActiveMove() {
            if (usageSorted) return;
            moveActive = true;
            hideContextMenu();
            DrawerCell cv = attached.get(dragIndex);
            if (cv != null) LauncherActivity.this.positionRing(cv);
        }

        /** Start an active Move on {@code app} with no context menu (the move
         *  was already confirmed on the home row) and apply {@code firstKey}
         *  as its first step. */
        void startMove(AppInfo app, int firstKey) {
            int idx = displayed.indexOf(app);
            if (reorderMode || idx < 0 || usageSorted) return;
            reorderMode   = true;
            moveActive    = true;
            dragIndex     = idx;
            focusedIndex  = idx;
            menuSelection = RecyclingShelfView.MENU_MOVE;
            LauncherActivity.this.menuHost = this;
            LauncherActivity.this.ensureMenuOverlay();
            syncReorderDimming();
            moveDir(firstKey);
        }

        void exitReorderMode(boolean persist) {
            if (!reorderMode) return;
            reorderMode = false; moveActive = false;
            int idx = dragIndex; dragIndex = -1;
            hideContextMenu();
            if (persist) { saveOrder(); saveHomeCount(); }
            syncReorderDimming();
            final int f = Math.min(Math.max(0, idx), Math.max(0, displayed.size() - 1));
            focusedIndex = f;
            post(() -> {
                if (getVisibility() != View.VISIBLE) return;
                DrawerCell cv = attached.get(f);
                if (cv != null && cv.isAttachedToWindow() && cv.getWidth() > 0) {
                    cv.requestFocus();
                    LauncherActivity.this.positionRing(cv);
                }
            });
        }

        /** Apply a {@link HomeDrawerModel} move result: adopt the new
         *  homeCount, mirror the new visible order into the master appList,
         *  then rebind + reposition cells and re-focus the dragged app.
         *
         *  <p>Moves SNAP instantly in every direction (no glide). The drawer
         *  is a 2-D grid where a slide animation has to contend with scroll
         *  reflow and cross-row / promote-demote cases, which read as broken
         *  on a TV grid. The clean 1-D slide lives only on the single-row home
         *  shelf ({@code swapWithNeighbour}); here we keep moves crisp and
         *  allocation-free for the ultralite path. Any residual per-cell
         *  translation from a prior animation is cleared so nothing sticks. */
        private void applyMove(HomeDrawerModel.MoveResult r) {
            int size = displayed.size();
            int newHc = HomeDrawerModel.clampHomeCount(layoutColumns, r.homeCount, size);
            if (size >= 1 && newHc < 1) newHc = 1;   // keep at least one home app
            LauncherActivity.this.homeCount = newHc;
            LauncherActivity.this.rebuildAppListFromVisible(displayed);
            // Persist immediately on every move so the live in-memory order can
            // never diverge from what is saved — a Back/reconcile exit then has
            // nothing to lose, and a process death mid-reorder keeps the moves
            // the user already saw. saveOrder's AppListCache write is throttled
            // by its bounded executor (rejections ignored) and prefs.apply() is
            // async-batched, so per-move persistence is cheap even on held keys.
            saveOrder();
            saveHomeCount();
            dragIndex    = r.index;
            focusedIndex = r.index;
            recomputeContentHeight();
            ensureVisible(r.index, true);
            rebindAttached();
            repositionAttached();
            fillVisible();

            // Clear any leftover translation from a previous (now-removed)
            // glide so a recycled/relaid cell never sticks at a stale offset.
            for (int i = 0; i < attached.size(); i++) {
                DrawerCell c = attached.valueAt(i);
                if (c.getTranslationX() != 0f || c.getTranslationY() != 0f) {
                    c.animate().cancel();
                    c.setTranslationX(0f); c.setTranslationY(0f);
                }
            }

            DrawerCell cv = attached.get(dragIndex);
            if (cv != null) {
                cv.requestFocus(); cv.invalidate();
                LauncherActivity.this.positionRing(cv);
            }
        }

        private void moveDir(int kc) {
            int hc = hc();
            HomeDrawerModel.MoveResult r;
            switch (kc) {
                case KeyEvent.KEYCODE_DPAD_LEFT:  r = HomeDrawerModel.moveLeft(layoutColumns, displayed, dragIndex, hc); break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: r = HomeDrawerModel.moveRight(layoutColumns, displayed, dragIndex, hc); break;
                case KeyEvent.KEYCODE_DPAD_UP:    r = HomeDrawerModel.moveUp(layoutColumns, displayed, dragIndex, hc); break;
                case KeyEvent.KEYCODE_DPAD_DOWN:  r = HomeDrawerModel.moveDown(layoutColumns, displayed, dragIndex, hc); break;
                default: return;
            }
            applyMove(r);
        }

        void triggerUninstall() {
            AppInfo app = (dragIndex >= 0 && dragIndex < displayed.size()) ? displayed.get(dragIndex) : null;
            int idx = dragIndex;
            boolean wasHome = idx >= 0 && idx < hc();
            exitReorderMode(false);   // dismiss the context menu, but keep the drawer open
            if (app == null) return;
            if (app.shortcutId != null) {
                // Unpinning opens no system dialog, so there is no pause/resume
                // to keep the drawer open across; it simply stays open.
                LauncherActivity.this.removePinnedShortcut(app, wasHome, Math.max(0, idx));
                return;
            }
            // Stay in the drawer on return (mirrors Hide). The uninstall dialog
            // pauses us; onResume keeps the drawer open and the package-removed
            // reconcile re-filters its list in place. Only arm the keep-open
            // flag if the system dialog actually launches (else we'd never
            // pause/resume to clear it).
            LauncherActivity.this.pendingDrawerFocusIdx = Math.max(0, idx);
            boolean launched = LauncherActivity.this.doUninstall(app);
            LauncherActivity.this.keepDrawerOpenOnResume = launched;
            if (launched) {
                // Keep the selector on this slot after the reconcile, and shrink
                // the home row if a home app was removed — but only once the
                // reconcile confirms the package is actually gone (cancel-safe).
                LauncherActivity.this.pendingDrawerRefocus    = Math.max(0, idx);
                LauncherActivity.this.pendingUninstallPkg      = app.packageName;
                LauncherActivity.this.pendingUninstallWasHome  = wasHome;
            }
        }
        void triggerHide() {
            int idx = dragIndex;
            AppInfo app = (idx >= 0 && idx < displayed.size()) ? displayed.get(idx) : null;
            exitReorderMode(false);
            // Hide in place — the drawer stays open and re-filters itself so
            // the user can keep hiding apps without re-opening the drawer.
            LauncherActivity.this.hideApp(app, true, idx);
        }
        void triggerAppInfo() {
            AppInfo app = (dragIndex >= 0 && dragIndex < displayed.size()) ? displayed.get(dragIndex) : null;
            int idx = dragIndex;
            exitReorderMode(false);   // dismiss the context menu, but keep the drawer open
            if (app == null) return;
            // App-info opens the system details screen (pauses us); come back
            // into the drawer rather than the home screen, same as Uninstall.
            LauncherActivity.this.pendingDrawerFocusIdx = Math.max(0, idx);
            LauncherActivity.this.keepDrawerOpenOnResume = LauncherActivity.this.doAppInfo(app);
        }

        // ── DrawerCell ─────────────────────────────────────────────────────
        final class DrawerCell extends View implements IconTarget {

            Bitmap  iconBitmap;
            AppInfo boundApp;
            int     boundIndex;
            private long    centerKeyDownAt      = 0;
            private boolean longPressArmed       = false;
            private boolean longPressFired       = false;
            private boolean suppressCenterUntilUp = false;

            private final Paint     phRing;
            private final Paint     labelPaint;
            private final Paint     iconPaint;
            private final TextPaint labelTp;
            private final int       bannerW;
            private final int       bannerH;
            private final float     bannerCorner;
            private final float     phStroke;
            private final float     labelOffsetY;
            private final float     labelMaxWInset;
            private final float     icyOffset;
            private final float     focusShadowZ;
            private final RectF     phRect       = new RectF();
            private final FocusSheen focusSheen;
            /** X6 glow color, cached for {@link #glowFor}. */
            private Bitmap glowFor;
            private int glowColor;
            private       String    labelStr     = "";
            private       String    labelDisplay = "";

            private final android.animation.ValueAnimator.AnimatorUpdateListener focusUpdateListener =
                    anim -> { if (isFocused() && isAttachedToWindow()) positionRing(DrawerCell.this); };

            DrawerCell(Context ctx) {
                super(ctx);
                bannerW        = tileWpx;
                bannerH        = bannerHpx;
                bannerCorner   = tileCornerPx;
                phStroke       = dp(1);
                // H2B: the label shows only on the focused (1.224x) cell, so
                // its size and gap are set for what ends up on screen: 31 px
                // text whose top is 14 px under the scaled tile.
                float labelPx  = HomeGlass.GRID_LABEL_PX_ON_SCREEN / FOCUS_SCALE;
                labelOffsetY   = bannerH / 2f
                        + HomeGlass.GRID_LABEL_GAP_PX_ON_SCREEN / FOCUS_SCALE
                        + labelPx * 0.93f;
                labelMaxWInset = dp(6);
                icyOffset      = bannerH / 2f;
                // Grow around the tile's center, not the cell's (the label
                // area sits below the tile).
                setPivotX(bannerW / 2f);   // cells are bannerW wide
                setPivotY(icyOffset);
                focusShadowZ   = dp(FOCUS_SHADOW_Z_DP);
                focusSheen     = new FocusSheen(bannerW, bannerH, bannerCorner, density);

                phRing = new Paint(Paint.ANTI_ALIAS_FLAG);
                phRing.setStyle(Paint.Style.STROKE);
                phRing.setColor(0x55FFFFFF);     // white placeholder ring (matches the home shelf)
                phRing.setStrokeWidth(phStroke);

                iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

                labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                labelPaint.setColor(Color.WHITE);                       // white — visible over the frosted blur
                labelPaint.setTextSize(labelPx);
                // Inter Medium: a 3.3 px stem at 31 px, tvOS's is about 3.2
                // (references/grid section 5; SemiBold is 3.9).
                labelPaint.setTypeface(InterFonts.medium());
                labelPaint.setTextAlign(Paint.Align.CENTER);
                labelPaint.setLetterSpacing(0.02f);
                labelTp = new TextPaint(labelPaint);
                // Plain white with nothing behind it, on every wallpaper,
                // like tvOS: no dark patch and no text shadow (Gabriel's
                // pick, design/label-scrim option C).

                setFocusable(true); setFocusableInTouchMode(true);
                setClickable(true); setWillNotDraw(false);
                setDefaultFocusHighlightEnabled(false);
                setBackground(null); setForeground(null);
                setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View view, Outline outline) {
                        // A logo drawn with no tile behind it casts no box shadow.
                        if (freeFormTiles.contains(iconBitmap)) { outline.setEmpty(); return; }
                        int top = Math.round(icyOffset - bannerH / 2f);
                        outline.setRoundRect(0, top, bannerW, top + bannerH, bannerCorner);
                        // X6 (picture 3b item 6), All apps too: the glow takes
                        // the place of the focus shadow, so the cell casts none.
                        outline.setAlpha(0f);
                    }
                });
                setClipToOutline(false);
                setStateListAnimator(null); setSoundEffectsEnabled(true);

                setOnClickListener(v -> {
                    if (boundApp == null) return;
                    if (!reorderMode) launchApp(boundApp, v);
                });
                setOnLongClickListener(v -> {
                    if (boundApp == null || reorderMode) return true;
                    enterReorderMode(boundIndex);
                    return true;
                });

                setOnFocusChangeListener((v, f) -> {
                    if (f) invalidateOutline();   // tile may have changed since the last focus
                    invalidate();                 // add or remove the focus sheen
                    // See CellView's identical guard: ignore focus churn that
                    // is a side effect of setApps() hiding this cell during
                    // teardown, not a real navigation. See rebuildingApps.
                    if (rebuildingApps) return;
                    if (!reorderMode || moveActive) {
                        animate().cancel();
                        if (fastNav) {
                            setScaleX(f ? FOCUS_SCALE : 1f);
                            setScaleY(f ? FOCUS_SCALE : 1f);
                            setTranslationX(0f);
                            setTranslationY(0f);
                            setTranslationZ(f ? focusShadowZ : 0f);
                            if (f && isAttachedToWindow() && getWidth() > 0) {
                                positionRing(DrawerCell.this);
                            }
                        } else if (f) {
                            animate().scaleX(FOCUS_SCALE).scaleY(FOCUS_SCALE)
                                     .translationZ(focusShadowZ)
                                     .setDuration(GRID_FOCUS_DUR_MS)
                                     .setInterpolator(FOCUS_EASE)
                                     .setUpdateListener(focusUpdateListener).start();
                        } else {
                            animate().scaleX(1f).scaleY(1f)
                                     .translationZ(0f)
                                     .setDuration(UNFOCUS_DUR_MS).setInterpolator(FOCUS_EASE)
                                     .setUpdateListener(null).start();
                        }
                    }
                    invalidate();
                    if (f) {
                        focusedIndex = boundIndex;
                        if (!reorderMode) {
                            if (isAttachedToWindow() && getWidth() > 0) positionRing(DrawerCell.this);
                            if (!fastNav) ensureVisible(boundIndex, false);
                        }
                    }
                });

                setOnKeyListener((v, kc, ev) -> {
                    if (reorderMode) {
                        boolean isCenterKey = kc == KeyEvent.KEYCODE_DPAD_CENTER
                                || kc == KeyEvent.KEYCODE_ENTER
                                || kc == KeyEvent.KEYCODE_BUTTON_A;
                        if (isCenterKey && ev.getAction() == KeyEvent.ACTION_UP) {
                            suppressCenterUntilUp = false;
                            return true;
                        }
                        if (isCenterKey && suppressCenterUntilUp) return true;
                        if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;

                        if (moveActive) {
                            // Stage 2 — D-pad performs 2-D moves.
                            switch (kc) {
                                case KeyEvent.KEYCODE_DPAD_LEFT:
                                case KeyEvent.KEYCODE_DPAD_RIGHT:
                                case KeyEvent.KEYCODE_DPAD_UP:
                                case KeyEvent.KEYCODE_DPAD_DOWN:
                                    moveDir(kc); return true;
                                case KeyEvent.KEYCODE_DPAD_CENTER:
                                case KeyEvent.KEYCODE_ENTER:
                                case KeyEvent.KEYCODE_BUTTON_A:
                                    exitReorderMode(true); return true;   // commit
                                case KeyEvent.KEYCODE_BACK:
                                    exitReorderMode(true); return true;
                                default: return false;
                            }
                        }
                        // Stage 1 — menu shown: UP/DOWN navigate, OK selects.
                        switch (kc) {
                            case KeyEvent.KEYCODE_DPAD_UP:
                                menuSelection = menuNavSel(menuSelection, -1); updateMenuHighlight(); return true;
                            case KeyEvent.KEYCODE_DPAD_DOWN:
                                menuSelection = menuNavSel(menuSelection, +1); updateMenuHighlight(); return true;
                            case KeyEvent.KEYCODE_DPAD_LEFT:
                            case KeyEvent.KEYCODE_DPAD_RIGHT:
                                return true; // no move until "Move" is confirmed (stage 2)
                            case KeyEvent.KEYCODE_DPAD_CENTER:
                            case KeyEvent.KEYCODE_ENTER:
                            case KeyEvent.KEYCODE_BUTTON_A:
                                if      (menuSelection == RecyclingShelfView.MENU_UNINSTALL)   triggerUninstall();
                                else if (menuSelection == RecyclingShelfView.MENU_APP_INFO)    triggerAppInfo();
                                else if (menuSelection == RecyclingShelfView.MENU_HIDE)        triggerHide();
                                else if (menuSelection == RecyclingShelfView.MENU_CHANGE_ICON) AppDrawer.this.onMenuChangeIcon();
                                else if (menuSelection == RecyclingShelfView.MENU_RESET_ICON)  AppDrawer.this.onMenuResetIcon();
                                else if (menuSelection == RecyclingShelfView.MENU_RENAME)      AppDrawer.this.onMenuRename();
                                else                                                            enterActiveMove();
                                return true;
                            case KeyEvent.KEYCODE_BACK:
                                exitReorderMode(false); return true;
                            default: return false;
                        }
                    }

                    boolean isCenterKey = kc == KeyEvent.KEYCODE_DPAD_CENTER
                            || kc == KeyEvent.KEYCODE_ENTER
                            || kc == KeyEvent.KEYCODE_BUTTON_A;
                    if (isCenterKey) {
                        if (ev.getAction() == KeyEvent.ACTION_DOWN) {
                            if (ev.getRepeatCount() == 0) {
                                centerKeyDownAt = System.currentTimeMillis();
                                longPressArmed  = true; longPressFired = false;
                            } else if (longPressArmed && !longPressFired) {
                                long held = System.currentTimeMillis() - centerKeyDownAt;
                                if (held >= 600 && boundApp != null && !reorderMode) {
                                    longPressFired = true; longPressArmed = false; centerKeyDownAt = 0;
                                    suppressCenterUntilUp = true;
                                    enterReorderMode(boundIndex);
                                }
                            }
                            return true;
                        }
                        if (ev.getAction() == KeyEvent.ACTION_UP) {
                            boolean wasArmed = longPressArmed;
                            longPressArmed = false; longPressFired = false; centerKeyDownAt = 0;
                            if (wasArmed && !reorderMode) {
                                playSoundEffect(SoundEffectConstants.CLICK);
                                performClick();
                            }
                            return true;
                        }
                        return false;
                    }

                    if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (closing) return true;   // close animating — ignore held-key repeats
                    boolean held = ev.getRepeatCount() > 0;
                    int size = displayed.size(), hc = hc();
                    switch (kc) {
                        case KeyEvent.KEYCODE_DPAD_LEFT:
                            requestFocusOnIndex(HomeDrawerModel.navLeft(layoutColumns, boundIndex, size, hc), held);
                            return true;
                        case KeyEvent.KEYCODE_DPAD_RIGHT:
                            requestFocusOnIndex(HomeDrawerModel.navRight(layoutColumns, boundIndex, size, hc), held);
                            return true;
                        case KeyEvent.KEYCODE_DPAD_DOWN:
                            requestFocusOnIndex(HomeDrawerModel.navDown(layoutColumns, boundIndex, size, hc), held);
                            return true;
                        case KeyEvent.KEYCODE_DPAD_UP:
                            int up = HomeDrawerModel.navUp(layoutColumns, boundIndex, size, hc);
                            if (up == HomeDrawerModel.CLOSE_DRAWER) {
                                closeDrawer();
                            } else if (HomeDrawerModel.shouldCloseOnNavUp(layoutColumns,
                                    boundIndex, up, size, hc)) {
                                // Crossing into row 0 returns directly to the
                                // bottom home bar. Seed the destination before
                                // closeDrawer captures it so the matching
                                // favorite receives focus without an extra UP.
                                focusedIndex = up;
                                closeDrawer();
                            } else {
                                requestFocusOnIndex(up, held);
                            }
                            return true;
                        case KeyEvent.KEYCODE_BACK:
                            closeDrawer(); return true;
                        default: return false;
                    }
                });
            }

            @Override public void setIconBitmap(Bitmap bmp) { iconBitmap = bmp; invalidateOutline(); invalidate(); }
            @Override public String  iconTargetPackage() { return boundApp != null ? boundApp.packageName : null; }
            @Override public boolean iconTargetVisible() { return getVisibility() == View.VISIBLE; }

            @Override protected void onDraw(Canvas canvas) {
                int w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                float cx  = w / 2f;
                // H2B: favorites tiles sit at the cell top like every row,
                // so the rows keep one 260 px pitch.
                float icy = icyOffset;
                boolean isDragTarget = reorderMode && boundIndex == dragIndex;
                // Glow (X6, as on the home row), card, then sheen.
                boolean lit = isFocused() && !rebuildingApps && !reorderMode
                        && !freeFormTiles.contains(iconBitmap);
                FocusGlow glow = focusGlow();   // asked on every draw, so it is built early
                if (lit && glow != null && iconBitmap != null && !iconBitmap.isRecycled()) {
                    if (glowFor != iconBitmap) {
                        glowFor = iconBitmap;
                        glowColor = FocusGlow.colorOf(iconBitmap);
                    }
                    glow.draw(canvas, cx - bannerW / 2f, icy - bannerH / 2f, glowColor);
                }
                drawIcon(canvas, cx, icy);
                if (lit) {
                    focusSheen.draw(canvas, cx - bannerW / 2f, icy - bannerH / 2f);
                }
                // The !rebuildingApps guard mirrors CellView.onDraw's
                // identical fix: isFocused() reads real platform focus
                // directly, bypassing DrawerCell's own focus-listener (and
                // therefore the rebuildingApps suppression inside it). During
                // the teardown-and-rebuild window a transient platform focus
                // reassignment would otherwise still make this draw the
                // label on the wrong cell for a frame even though the ring
                // itself is correctly suppressed. See RecyclingShelfView's
                // rebuildingApps for the full history.
                boolean showLabel = At4kHomeLayout.shouldShowLabel(boundIndex, hc())
                        && !labelDisplay.isEmpty()
                        && ((isFocused() && !reorderMode && !rebuildingApps) || isDragTarget);
                if (showLabel) {
                    float labelY = icy + labelOffsetY;
                    if (labelY < h) canvas.drawText(labelDisplay, cx, labelY, labelPaint);
                }
            }

            private void drawIcon(Canvas canvas, float cx, float icy) {
                if (iconBitmap != null && !iconBitmap.isRecycled()) {
                    float hw = iconBitmap.getWidth() / 2f, hh = iconBitmap.getHeight() / 2f;
                    canvas.drawBitmap(iconBitmap, cx - hw, icy - hh, iconPaint);
                } else {
                    // Rounded-rect banner-tile placeholder.
                    float hw = bannerW / 2f, hh = bannerH / 2f;
                    phRect.set(cx - hw, icy - hh, cx + hw, icy + hh);
                    canvas.drawRoundRect(phRect, bannerCorner, bannerCorner, sPhFill);
                    float in = phStroke / 2f;
                    phRect.set(cx - hw + in, icy - hh + in, cx + hw - in, icy + hh - in);
                    canvas.drawRoundRect(phRect, bannerCorner, bannerCorner, phRing);
                }
            }

            void bind(AppInfo app, int index) {
                boolean labelChanged = !app.label.equals(labelStr);
                boundApp = app; boundIndex = index; labelStr = app.label;
                setContentDescription(app.label);
                if (labelChanged) {
                    String disp = app.displayLabel;
                    if (disp == null) {
                        float maxW = bannerW - labelMaxWInset;
                        disp = labelPaint.measureText(labelStr) > maxW
                                ? TextUtils.ellipsize(labelStr, labelTp, maxW, TextUtils.TruncateAt.END).toString()
                                : labelStr;
                        app.displayLabel = disp;
                    }
                    labelDisplay = disp;
                }
                Bitmap cached = bannerCache != null ? bannerCache.get(app.packageName) : null;
                if (cached != null) {
                    if (cached != iconBitmap) { iconBitmap = cached; invalidate(); }
                } else {
                    if (iconBitmap != null) { iconBitmap = null; invalidate(); }
                    loadBannerAsync(app, this);
                }
            }
        }
    }

    /** Re-run the app scan on resume when the last good one is hours old. */
    private void rescanIfStale() {
        if (lastGoodScanAt != 0L && !appsLoading.get()
                && SystemClock.elapsedRealtime() - lastGoodScanAt > SCAN_STALE_MS) loadApps();
    }

    /** Clear {@link #appsLoading} and run the scan a refused
     *  {@link #loadApps} call asked for, if any. Any thread. */
    private void finishAppScan() {
        appsLoading.set(false);
        if (rescanAfterScan.getAndSet(false) && !destroyed) uiHandler.post(this::scheduleAppReload);
    }

    private void loadApps() {
        if (!appsLoading.compareAndSet(false, true)) {
            rescanAfterScan.set(true);
            return;
        }
        // A5 fix: bail before any work if the activity was already torn
        // down. A package broadcast can post pkgReloadRunnable to the
        // shelf's looper just before {@link #onDestroy} nulls the shelf,
        // and the looper drains the runnable after the activity has
        // gone {@code destroyed = true}. Without this guard, the cache
        // pre-paint block below would still run, populate appList from
        // disk on a dead activity, and submit a doomed task to the
        // already-shut-down appExecutor.
        if (destroyed) { appsLoading.set(false); return; }
        // Cold-start instant paint: if appList is empty (we have not loaded
        // yet), try the on-disk AppListCache synchronously. The shelf
        // renders the cached entries in the very first frame while the
        // PM scan continues in the background. When the scan completes,
        // the reconcile block below either no-ops (cache matched fresh
        // result) or replaces appList and re-renders. The cached
        // {@link AppInfo} entries carry a null {@code ri}; the icon-load
        // path falls back to {@code PackageManager.getActivityIcon(component)}
        // for those, so cells still get icons via the IconDiskCache hits
        // (and via direct PM calls for cold caches). Only runs at most
        // once per process — subsequent loadApps() invocations have a
        // populated appList from prior reconciles.
        if (appList.isEmpty()) {
            boolean ok = AppListCache.readFile(this, (pkg, lbl, cls) -> {
                AppInfo a = AppListCache.toAppInfo(pkg, lbl, cls);
                applyCustomName(a);
                appList.add(a);
                appByPackage.put(pkg, a);
            });
            if (ok && !appList.isEmpty()) {
                RecyclingShelfView s = shelf;
                if (s != null) {
                    // Pre-seed so setApps posts the saved index, not 0.
                    // loadApps runs synchronously in onCreate, before onResume reads
                    // prefs, so focusedIndex is still 0 here. Without this seed,
                    // setApps queues requestFocusOnIndex(0) which drains before the
                    // focusRestoreListener fires → visible flash to first app on reboot.
                    s.focusedIndex = prefs.getInt(KEY_SCROLL_IDX, 0);
                    applyShelfApps(s, false);
                }
            } else {
                // Either no cache or it failed to parse. Drop any partial
                // state defensively (parse() is "all-or-nothing" so this
                // is hygiene rather than correctness).
                if (!appList.isEmpty()) { appList.clear(); appByPackage.clear(); }
            }
        }
        try {
            appExecutor.execute(() -> {
                List<AppInfo> fresh;
                try {
                    fresh = queryApps();
                    applyCustomNames(fresh);
                    applyStoredOrder(fresh);
                } catch (Throwable t) {
                    // Belt-and-braces: PackageManager binder errors, dead
                    // ResolveInfo, or any other unexpected exception inside
                    // queryApps / applyStoredOrder must NOT strand the
                    // appsLoading flag. If we ever leak `true` to the flag
                    // then every subsequent loadApps() call (including the
                    // one fired by a package-add broadcast) becomes a silent
                    // no-op for the lifetime of the activity. Reset the
                    // flag and bail; logcat surfaces the trace via the
                    // CrashLogger sink installed in onCreate.
                    finishAppScan();
                    return;
                }
                if (destroyed) { appsLoading.set(false); return; }
                final List<AppInfo> freshFinal = fresh;
                runOnUiThread(() -> {
                    // Wrap the whole UI body in try/finally so a faulting
                    // helper (pruneHiddenApps prefs write, applyShelfApps,
                    // requestFocusOnIndex) cannot strand the appsLoading
                    // flag at `true`. Belt-and-braces companion to the
                    // background-side guard above: if either path fails,
                    // the flag converges back to false and the next
                    // package-broadcast triggers a fresh refresh instead
                    // of becoming a silent no-op for the activity's
                    // lifetime.
                    try {
                        if (destroyed) return;
                        // A rename can complete after the background scan took
                        // its custom-name snapshot. Re-apply on the UI thread
                        // before publishing fresh AppInfo objects so that scan
                        // can never revert the just-saved label.
                        applyCustomNames(freshFinal);
                        // Audit F3: a scan with no installed app while we
                        // have some is a failed query. Keep the list, the
                        // hidden apps, the button bindings, the home-row
                        // size and the cache, and try again shortly.
                        if (AppInfo.isFailedScan(appList, freshFinal)) {
                            if (failedScanRetries > 0) {
                                failedScanRetries--;
                                uiHandler.removeCallbacks(pkgReloadRunnable);
                                uiHandler.postDelayed(pkgReloadRunnable, FAILED_SCAN_RETRY_MS);
                            }
                            return;
                        }
                        failedScanRetries = FAILED_SCAN_MAX_RETRIES;
                        lastGoodScanAt = SystemClock.elapsedRealtime();
                        // Build the "fresh package set" exactly ONCE per
                        // reconcile and share it across the icon-cache
                        // invalidation, pruneHiddenApps, and pruneKeyMap
                        // paths below. The earlier draft built a separate
                        // ArraySet inside each helper from the same
                        // freshFinal data — three N-element passes plus
                        // three small set allocations on every package
                        // broadcast. Sharing one set drops the per-
                        // reconcile cost to a single pass + one
                        // allocation, with zero behavioural change
                        // (each helper's containsKey check was the only
                        // thing it ever did with its locally-built set).
                        ArraySet<String> freshPkgs = new ArraySet<>(freshFinal.size());
                        for (int i = 0, n = freshFinal.size(); i < n; i++) {
                            freshPkgs.add(freshFinal.get(i).packageName);
                        }
                        LruCache<String, Bitmap> cache = iconCache;
                        if (cache != null) {
                            for (AppInfo old : appList)
                                if (!freshPkgs.contains(old.packageName)) cache.remove(old.packageName);
                        }
                        // GC stale hidden-set entries before any other consumer
                        // sees the new appList — keeps the saved set in sync
                        // with the actually-installed packages without a
                        // separate scheduling step.
                        pruneHiddenApps(freshPkgs);
                        // Mirror prune for the remote-key shortcut
                        // map so an uninstalled-app binding is dropped
                        // automatically (the keymap settings slot row
                        // shows "Not assigned" instead of a stale raw
                        // package name). The dispatchKeyEvent fallback
                        // still handles the rare race where this
                        // reconcile hasn't run yet by the time the user
                        // presses the dead-binding key.
                        pruneKeyMap(freshPkgs);
                        // Audit F1/F2: a renamed app or a moved launch
                        // activity also counts, so the cached name and
                        // activity are replaced.
                        boolean changed = !AppInfo.sameEntries(freshFinal, appList);
                        String justPinned = PinnedShortcuts.pendingHomeIdentity;
                        if (!changed && justPinned != null && freshPkgs.contains(justPinned)) {
                            PinnedShortcuts.pendingHomeIdentity = null;   // was already pinned
                        }
                        if (changed) {
                            // Fresh appList fully replaces the old one; the
                            // re-render decodes every visible icon, so any
                            // pending per-package invalidations are subsumed.
                            pendingIconInvalidations.clear();
                            appList.clear(); appList.addAll(freshFinal);
                            // Rebuild the package → AppInfo index alongside
                            // the master list so every consumer that asks
                            // findAppByPackage(pkg) sees a consistent view.
                            // Done inside the same UI body that mutates
                            // appList so the two structures cannot diverge
                            // mid-frame.
                            appByPackage.clear();
                            for (int i = 0, n = freshFinal.size(); i < n; i++) {
                                AppInfo a = freshFinal.get(i);
                                appByPackage.put(a.packageName, a);
                            }
                            placePendingShortcutOnHome();
                            // Cancel-safe home-row shrink: if an app uninstalled
                            // from the drawer was a home favourite AND is now
                            // actually gone, drop the home count by one so the
                            // home row loses that slot instead of pulling the
                            // first drawer app up. Done BEFORE applyShelfApps so
                            // the rebuild uses the new count.
                            if (pendingUninstallPkg != null && !freshPkgs.contains(pendingUninstallPkg)) {
                                if (pendingUninstallWasHome && homeCount > 1) {
                                    homeCount--; saveHomeCount();
                                }
                                pendingUninstallPkg = null;
                            }
                            RecyclingShelfView s = shelf;
                            if (s != null) {
                                // A6 fix: the saved scroll index is a
                                // {@code displayed}-list index (the shelf
                                // saves {@code s.focusedIndex} in
                                // {@link #onPause}). Clamp against the
                                // count of visible (non-hidden) apps in
                                // freshFinal, NOT against the master
                                // freshFinal.size(). Without this clamp,
                                // an index pointing past the filtered
                                // tail used to slip through here and
                                // {@code setApps} clamped it again to
                                // {@code displayed.size() - 1} — landing
                                // the user on the last visible cell
                                // instead of the closest valid one.
                                if (pendingScrollIdx >= 0 && !freshFinal.isEmpty()) {
                                    int visibleCount = countVisible(freshFinal);
                                    int hc = effectiveHomeCount(visibleCount);
                                    if (hc > 0) {
                                        s.focusedIndex = Math.min(pendingScrollIdx, hc - 1);
                                    }
                                    pendingScrollIdx = -1;
                                } else if (!freshFinal.isEmpty()) {
                                    int visibleCount = countVisible(freshFinal);
                                    int hc = effectiveHomeCount(visibleCount);
                                    if (hc > 0) s.focusedIndex = Math.min(s.focusedIndex, hc - 1);
                                }
                                applyShelfApps(s);
                            }
                            // Task: after an uninstall from the open drawer, put
                            // the selector back on the slot the removed app left
                            // (the app that slid into it), not the last cell.
                            // Posted after applyShelfApps' setApps focus post, so
                            // this one wins. Mirrors the Hide path's in-place
                            // refocus.
                            if (pendingDrawerRefocus >= 0) {
                                final int h = pendingDrawerRefocus;
                                pendingDrawerRefocus = -1;
                                final AppDrawer dd = drawer;
                                if (dd != null && dd.getVisibility() == View.VISIBLE) {
                                    dd.post(() -> {
                                        if (dd.getVisibility() != View.VISIBLE) return;
                                        int n = countVisible(appList);
                                        if (n > 0) dd.requestFocusOnIndex(
                                                Math.max(0, Math.min(h, n - 1)), true);
                                    });
                                }
                            }
                            // An open Hidden apps or Button shortcuts page
                            // lists apps, so rebuild it from the new list.
                            refreshSettingsRows();
                            // Persist the reconciled list to the on-disk
                            // AppListCache so the next cold start can
                            // render the shelf instantly. Snapshotted on a
                            // background thread so the UI body returns
                            // immediately. Best-effort: a write failure
                            // (FS full, IOException) just means the next
                            // cold start does a normal PM scan, no other
                            // consequence. Application context captured so
                            // the runnable does not pin the activity past
                            // its lifecycle.
                            final ArrayList<AppInfo> snapshot =
                                    new ArrayList<>(freshFinal);
                            final Context appCtx = getApplicationContext();
                            try {
                                appExecutor.execute(() ->
                                        AppListCache.writeFileFromAppInfo(appCtx, snapshot));
                            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                                // Executor shut down. The cache keeps its
                                // last good content.
                            }
                        } else {
                            // A8 fix: appList content matches but the
                            // entries reconstructed from {@link AppListCache}
                            // carry {@code ri == null} (ResolveInfo is not
                            // serialisable). The fresh batch from
                            // queryApps does carry a real ResolveInfo on
                            // every entry. Graft those onto the existing
                            // AppInfo instances so subsequent icon loads
                            // use the faster {@code ri.loadIcon(pm)} path
                            // instead of {@code pm.getActivityIcon}. Same
                            // observable result, just ~5-15 ms cheaper
                            // per icon, repeatable across the activity's
                            // entire lifetime once warmed.
                            //
                            // Same-index pairing is safe because the
                            // {@code !changed} branch already verified
                            // every {@code freshFinal[i].packageName ==
                            // appList[i].packageName}. The graft is a
                            // single volatile write per upgraded entry —
                            // see {@link AppInfo#ri} for the visibility
                            // rationale.
                            for (int i = 0, n = appList.size(); i < n; i++) {
                                AppInfo old = appList.get(i);
                                AppInfo upgrade = freshFinal.get(i);
                                // Always adopt the fresh ResolveInfo. After
                                // ACTION_PACKAGE_REPLACED the old AppInfo holds
                                // a STALE non-null ResolveInfo pointing at the
                                // pre-update APK's resources; ri.loadIcon on it
                                // resolves to the generic / stock icon on most
                                // ROMs. Unconditional refresh hands the icon
                                // pipeline the new package's ResolveInfo.
                                if (upgrade != null && upgrade.ri != null) {
                                    old.ri = upgrade.ri;
                                }
                                // Re-warm ONLY packages the receiver flagged as
                                // replaced / changed — not every app on every
                                // reconcile (queryApps returns fresh ResolveInfo
                                // instances each scan, so an identity check would
                                // re-warm everything). Drops the stale in-memory
                                // bitmap and queues a fresh decode that re-writes
                                // the disk cache from the new ResolveInfo.
                                if (pendingIconInvalidations.contains(old.packageName)) {
                                    LruCache<String, Bitmap> c2 = iconCache;
                                    if (c2 != null) c2.remove(old.packageName);
                                    iconInflight.remove(old.packageName);
                                    preWarmIcon(old);
                                    // v1.5.x: the home / drawer cells display
                                    // BANNER tiles, not the round chip icon — so
                                    // a package replace must ALSO drop the cached
                                    // banner (which could have been re-decoded
                                    // from the STALE ResolveInfo in the window
                                    // between the broadcast and this reconcile)
                                    // and force any on-screen cell to re-decode
                                    // from the now-fresh ri. Without this the
                                    // updated app kept its old banner — and a
                                    // banner generated from a stale ri's icon
                                    // resource id is exactly how the historical
                                    // "icon falls back to the stock Android icon
                                    // after an update" bug surfaced. The fresh
                                    // ri was grafted onto `old` just above, so
                                    // loadBannerAsync now resolves the new art.
                                    LruCache<String, Bitmap> bc = bannerCache;
                                    if (bc != null) bc.remove(old.packageName);
                                    bannerInflight.remove(old.packageName);
                                    RecyclingShelfView sb = shelf;
                                    if (sb != null) sb.refreshBanner(old.packageName);
                                    AppDrawer db = drawer;
                                    if (db != null) db.refreshBanner(old.packageName);
                                }
                            }
                            pendingIconInvalidations.clear();
                            if (pendingScrollIdx >= 0) {
                                // App list unchanged but a pending index is waiting —
                                // honour it. setApps wasn't called, so manually request focus.
                                // Clamp against the shelf's currently-rendered size (not
                                // appList.size()) — when hide-apps is filtering, the saved
                                // index could exceed the visible list and requestFocusOnIndex
                                // would otherwise interpret it as an out-of-bounds wrap.
                                RecyclingShelfView s = shelf;
                                if (s != null && !appList.isEmpty()) {
                                    s.requestFocusOnIndex(Math.min(pendingScrollIdx, s.lastIndex()));
                                }
                                pendingScrollIdx = -1;
                            }
                        }
                    } finally {
                        finishAppScan();
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // The executor's queue is unbounded, so it refuses a task only
            // after shutdown. Kept as a guard: clear the flag and retry
            // 400 ms out (the package-broadcast debounce); loadApps returns
            // at its destroyed check if the activity is gone.
            appsLoading.set(false);
            // Reuse the cached {@link #pkgReloadRunnable}. Same effect
            // as a fresh {@code this::loadApps} method-reference, plus
            // matches the {@code postDelayed} pattern used by the
            // package-broadcast and trim-memory paths so all three
            // deferred reloads share one cancellable Runnable.
            uiHandler.postDelayed(pkgReloadRunnable, 400);
        }
    }

    /** Count of apps in {@code list} that survive the hidden-apps
     *  filter. Equivalent to the size of the list
     *  {@link #applyShelfApps} ultimately hands to
     *  {@code RecyclingShelfView.setApps}. Pure scan, no allocation,
     *  used by the reconcile to clamp {@code pendingScrollIdx} against
     *  the displayed-list size before passing it to setApps (which
     *  would otherwise clamp again to the same bound — but only after
     *  silently throwing away the user's saved position). */
    private int countVisible(List<AppInfo> list) {
        if (list == null || list.isEmpty()) return 0;
        if (hiddenApps.isEmpty()) return list.size();
        int n = 0;
        for (int i = 0, m = list.size(); i < m; i++) {
            if (!hiddenApps.contains(list.get(i).packageName)) n++;
        }
        return n;
    }

    private List<AppInfo> queryApps() {
        String self = getPackageName();
        ArraySet<String> seen = new ArraySet<>();
        List<AppInfo> out = new ArrayList<>();
        // Query order matters because addApps dedupes by packageName: the
        // FIRST resolved component for a given package wins, every later
        // component for that same package is skipped. So on a TV we ask
        // CATEGORY_LEANBACK_LAUNCHER first (the TV-tuned activity is the
        // right target); on a phone / tablet we ask CATEGORY_LAUNCHER
        // first (the phone-tuned activity is the right target). Either
        // way the *other* category is queried right after, which picks
        // up apps that only declare one or the other — phone-only apps
        // on TV, TV-only apps on phone, system apps with either filter
        // shape, and sideloaded APKs of any flavour. Net effect: every
        // installed launchable app surfaces exactly once.
        boolean tv = isTelevision();
        Intent leanback = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        Intent regular  = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Intent first  = tv ? leanback : regular;
        Intent second = tv ? regular  : leanback;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PackageManager.ResolveInfoFlags f = PackageManager.ResolveInfoFlags.of(0);
            addApps(pm.queryIntentActivities(first,  f), self, seen, out);
            addApps(pm.queryIntentActivities(second, f), self, seen, out);
        } else {
            //noinspection deprecation
            addApps(pm.queryIntentActivities(first,  0), self, seen, out);
            //noinspection deprecation
            addApps(pm.queryIntentActivities(second, 0), self, seen, out);
        }
        // Append hardware TV inputs (HDMI / AV / component …) as app-like
        // entries so they sort, place, move, hide, and bind exactly like
        // apps. Empty on devices without TIF inputs — a clean no-op. Done
        // here (on the app executor) so the one binder query never touches
        // the UI thread. See {@link TvInputs}.
        out.addAll(TvInputs.enumerate(this));
        // Shortcuts other apps pinned to us (Shortcut Maker and similar).
        // Empty unless we are the default Home app. See PinnedShortcuts.
        out.addAll(PinnedShortcuts.enumerate(this));
        Collections.sort(out, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label));
        return out;
    }

    /** True when the device is running in Android-TV / leanback UI mode.
     *  Used to decide which launcher category to query first in
     *  {@link #queryApps()} so dual-target apps (those declaring BOTH a
     *  phone CATEGORY_LAUNCHER activity and a TV CATEGORY_LEANBACK_LAUNCHER
     *  activity) surface the activity tuned for the current device. */
    private boolean isTelevision() {
        int uiMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK;
        return uiMode == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    private void addApps(List<ResolveInfo> list, String self, ArraySet<String> seen, List<AppInfo> out) {
        // PackageManager.queryIntentActivities is documented non-null but
        // several real-world ROMs (Amazon Fire TV in particular) return
        // null after a system process restart or a SELinux denial. Without
        // this guard the for-each below NPEs, which would propagate up
        // through queryApps and bubble into loadApps' executor body.
        if (list == null) return;
        for (ResolveInfo ri : list) {
            ActivityInfo ai = ri.activityInfo;
            // Defensive nulls. ai itself is null on a malformed ResolveInfo
            // (Fire TV has been observed returning these post-system-restart);
            // ai.packageName is null on stripped-down ROMs that ship
            // ActivityInfo objects whose <application> manifest entry is
            // broken. ai.name is, by contract, the activity's class name —
            // also defensively guarded because {@code new ComponentName(pkg,
            // null)} throws an NPE in the ComponentName constructor, which
            // would bubble up and abort the entire queryApps batch via the
            // outer Throwable handler in loadApps. Skip silently — equality
            // / hash operations downstream would NPE and propagate up,
            // bouncing into loadApps' catch (Throwable) and resetting
            // appsLoading=false; the user-visible effect would be a blank
            // shelf until the next package broadcast retried.
            if (ai == null || ai.packageName == null || ai.name == null) continue;
            if (ai.packageName.equals(self)) continue;
            // Dedupe by PACKAGE NAME — not "package/activity". A single
            // app that declares BOTH a CATEGORY_LAUNCHER (phone) and a
            // CATEGORY_LEANBACK_LAUNCHER (TV) activity exposes two
            // ResolveInfo entries with the SAME package but DIFFERENT
            // activity names; the old "pkg/activity" key let both pass
            // and the package showed up twice on the shelf. Package-only
            // dedupe collapses them to a single entry — the one that came
            // back from whichever category we queried first (see the
            // TV-vs-phone ordering in queryApps above). The activity
            // selected here drives launchApp() too, so the right UI
            // (TV-tuned vs phone-tuned) opens on the right device.
            if (!seen.add(ai.packageName)) continue;
            // ri.loadLabel() returns null on stripped-down Fire-TV ROMs that
            // ship apps without a recoverable user-visible label (typically
            // OEM packages with broken AndroidManifest <application> labels).
            // It can also THROW (Resources$NotFoundException, SecurityException,
            // RuntimeException) on the same class of ROMs when the label
            // string-resource id resolves to a missing or cross-user
            // resource. Without the catch, one bad app aborts the whole
            // queryApps batch via the outer Throwable handler in loadApps —
            // visible to the user as a blank shelf until the next package
            // broadcast retries. Treat throw and null identically: fall back
            // to the package name and surface the app as a labelled cell.
            CharSequence rawLabel;
            try {
                rawLabel = ri.loadLabel(pm);
            } catch (Throwable t) {
                rawLabel = null;
            }
            String label = rawLabel != null ? rawLabel.toString() : ai.packageName;
            out.add(new AppInfo(ai.packageName, label,
                    new ComponentName(ai.packageName, ai.name), ri));
        }
    }

    private void launchApp(AppInfo app) { launchApp(app, null); }

    /** Launch {@code app}, optionally animating the new activity scaling up
     *  from {@code source} (the tile the user activated) for a clean
     *  "open from the icon" effect. A {@code null} {@code source} (e.g. a
     *  remote-key shortcut, which has no on-screen tile) uses the system
     *  default transition. The scale-up is a window-animation hint — free at
     *  our end and silently ignored by ROMs that don't honour custom launch
     *  animations, so there is no performance cost or compatibility risk. */
    private void launchApp(AppInfo app, View source) {
        final android.os.Bundle anim = launchAnimBundle(source);
        switch (AppLaunch.start(this, app, anim)) {
            case INPUT_UNAVAILABLE:
                // A box with TIF inputs but no Live-TV app to switch them.
                showError(getString(R.string.toast_input_unavailable));
                break;
            case SHORTCUT_UNAVAILABLE:
                showError(getString(R.string.toast_shortcut_unavailable, app.label));
                break;
            case APP_UNAVAILABLE:
                showError(getString(R.string.toast_app_unavailable));
                break;
            case OK:
            default:
                // Android has no usage for TV inputs or pinned shortcuts.
                if (inFront && app.tvInputId == null && app.shortcutId == null) {
                    rowLaunchedPkg = app.packageName;
                }
                break;
        }
    }

    /** Build a scale-up launch-animation options bundle anchored on
     *  {@code source}, or {@code null} when there is no usable source view
     *  (the caller then passes {@code null} to {@code startActivity} and gets
     *  the system default). {@code startActivity(Intent, Bundle)} accepts a
     *  null bundle identically to the single-arg overload. */
    private android.os.Bundle launchAnimBundle(View source) {
        if (source == null || !source.isAttachedToWindow()
                || source.getWidth() <= 0 || source.getHeight() <= 0) return null;
        try {
            return android.app.ActivityOptions
                    .makeScaleUpAnimation(source, 0, 0, source.getWidth(), source.getHeight())
                    .toBundle();
        } catch (Exception ignored) {
            return null;
        }
    }

    // ── Remote-key → app shortcut routing ────────────────────────────────

    /** Parse the persisted keymap once at startup. The pure-Java parsing
     *  logic, including dropping buttons that {@link RemoteButtons#isRemappable}
     *  refuses and unknown action tokens, lives in {@link KeymapStore},
     *  which is JVM-testable. The activity owns the {@link SparseArray}
     *  destination and the {@code SharedPreferences} read; the parser
     *  pushes accepted entries through the {@code keyMap::put} method
     *  reference (zero-autoboxing for {@code int → SparseArray.put(int)}).
     *
     *  If anything was filtered, we rewrite prefs immediately so the
     *  on-disk format converges to the new shape. */
    private void loadKeyMap() {
        keyMap.clear();
        String raw = prefs.getString(KEY_KEYMAP, null);
        boolean dropped = KeymapStore.parseKeyMap(raw, keyMap::put);
        if (dropped) saveKeyMap();
    }

    /** Write the keymap back to SharedPreferences. Called whenever a
     *  button's action changes on the Remote page, so it is saved at once
     *  with no confirm.
     *
     *  Two array allocations per save (one int[], one String[]) feed the
     *  testable {@link KeymapStore#serializeKeyMap} signature. The save
     *  path is rare (only when the user changes a binding) — never on a
     *  hot path — so the cost is irrelevant against the testability gain. */
    private void saveKeyMap() {
        int n = keyMap.size();
        int[]    keycodes = new int[n];
        String[] packages = new String[n];
        for (int i = 0; i < n; i++) {
            keycodes[i] = keyMap.keyAt(i);
            packages[i] = keyMap.valueAt(i);
        }
        prefs
                .edit().putString(KEY_KEYMAP,
                        KeymapStore.serializeKeyMap(keycodes, packages)).apply();
        // The service catches the assigned buttons in other apps.
        HomeButtonService.refreshIfRunning();
    }

    /** Parse the persisted hidden-apps set once at startup. Hidden-but-
     *  uninstalled packages get garbage-collected the next time
     *  {@link #loadApps()} runs (see {@link #pruneHiddenApps}). */
    private void loadHiddenApps() {
        hiddenApps.clear();
        String raw = prefs.getString(KEY_HIDDEN, null);
        KeymapStore.parseHiddenApps(raw, hiddenApps::add);
    }

    /** Persist the in-memory hiddenApps set. Called synchronously on every
     *  hide or unhide so the user never has to confirm. */
    private void saveHiddenApps() {
        // ArraySet<String> implements Iterable<String> via the inherited
        // Collection / Set typed signature, so it can be passed straight
        // to KeymapStore.serializeHiddenApps without an intermediate
        // ArrayList copy. Saves one ArrayList allocation per toggle —
        // not a hot path, but the wrapper was strictly redundant.
        prefs
                .edit().putString(KEY_HIDDEN,
                        KeymapStore.serializeHiddenApps(hiddenApps)).apply();
    }

    /** Load user-owned labels before the cold-start app cache is painted. */
    private void loadCustomNames() {
        customNames.clear();
        customNames.putAll(CustomNameStore.parse(prefs.getString(KEY_CUSTOM_NAMES, null)));
    }

    private void saveCustomNames() {
        prefs.edit().putString(KEY_CUSTOM_NAMES,
                CustomNameStore.serialize(customNames)).apply();
    }

    private void applyCustomName(AppInfo app) {
        if (app != null) app.setCustomLabel(customNames.get(app.packageName));
    }

    private void applyCustomNames(List<AppInfo> apps) {
        if (apps == null) return;
        for (int i = 0, n = apps.size(); i < n; i++) applyCustomName(apps.get(i));
    }

    /** Drop remote-button app bindings whose package is no longer installed,
     *  so the Button shortcuts page shows "Not assigned" instead of a raw
     *  package name. Runs on every good {@link #loadApps()} reconcile (a
     *  failed scan skips it, see {@link AppInfo#isFailedScan}); a press on
     *  a binding the reconcile hasn't caught yet is cleaned up by
     *  {@link #runRemoteButton}. Action bindings are kept. Iterates the
     *  SparseArray in reverse so the {@code removeAt} indices stay valid,
     *  and saves at most once. {@code installedPkgs} is the reconcile's
     *  shared set of fresh package names. */
    private void pruneKeyMap(ArraySet<String> installedPkgs) {
        if (keyMap.size() == 0) return;
        if (installedPkgs == null) return;
        boolean changed = false;
        for (int i = keyMap.size() - 1; i >= 0; i--) {
            String pkg = keyMap.valueAt(i);
            if (RemoteButtons.isAction(pkg)) continue;   // not an app
            if (pkg == null || !installedPkgs.contains(pkg)) {
                keyMap.removeAt(i);
                changed = true;
            }
        }
        if (changed) saveKeyMap();
    }

    /** Drop hidden-set entries whose package is no longer installed.
     *  Called from loadApps once the fresh appList is known (not after a
     *  failed scan). O(N + M) via the reconcile's shared set of fresh
     *  package names. */
    private void pruneHiddenApps(ArraySet<String> installedPkgs) {
        if (hiddenApps.isEmpty()) return;
        if (installedPkgs == null) return;
        boolean changed = false;
        for (int i = hiddenApps.size() - 1; i >= 0; i--) {
            if (!installedPkgs.contains(hiddenApps.valueAt(i))) {
                hiddenApps.removeAt(i);
                changed = true;
            }
        }
        if (changed) saveHiddenApps();
    }

    /** Push the (filtered) shelf list to the RecyclingShelfView.
     *  Single point of policy: the shelf shows appList minus hiddenApps;
     *  every other consumer (keymap picker, hide manager) iterates the
     *  master appList directly so hidden apps remain bindable to remote
     *  keys and toggleable in the hide manager.
     *
     *  Fast-paths the empty-hidden-set case to a direct reference pass —
     *  no allocation, no scan. The list is already sorted/ordered by
     *  loadApps so we preserve order trivially by walking it once.
     *
     *  <h3>Hidden-app icon warming</h3>
     *  Hidden apps are NOT pre-warmed here (was the v1.2.2 behaviour).
     *  The settings sheet warms each icon it lists ({@link #smallIconFor})
     *  as the only consumer that displays them. Pre-warming on
     *  every loadApps reconcile (which fires on every package broadcast)
     *  triggered N disk reads through the IconDiskCache LruCache.create
     *  fallback for the empty-memory-cache case — measurable cost on
     *  installs with many hidden apps. The lazy path runs at most once
     *  per overlay-open, and {@link #preWarmIcon} early-returns on
     *  cache hit so the second-and-subsequent opens are O(N) cheap
     *  containsKey checks. */
    private void applyShelfApps(RecyclingShelfView s) { applyShelfApps(s, true); }

    /** @param resolveCount  false for the cold-start cache pre-paint ONLY.
     *  {@link AppListCache} deliberately excludes TV inputs (they are not
     *  serialisable and are re-enumerated fresh from TIF every scan — see
     *  {@link AppListCache#from}), so the cache-derived {@code visible}
     *  list is missing however many TV inputs the device has. Feeding that
     *  undercount into {@link #resolveHomeCount} would clamp — and PERSIST
     *  — {@link #homeCount} down to the smaller cache-only size, silently
     *  and permanently shrinking the home row (and stranding the saved
     *  scroll index against a shelf smaller than the one it was saved
     *  against) on every cold start where real-app count < the true count.
     *  The authoritative call from the async PM-scan reconcile (which DOES
     *  include TV inputs) passes {@code true} and resolves/persists
     *  normally; the pre-paint call primes {@link #homeCount} from prefs
     *  for rendering only, without the shrink-and-save side effect. */
    private void applyShelfApps(RecyclingShelfView s, boolean resolveCount) {
        if (s == null) return;
        // Single source of truth: appList (full order) minus hiddenApps, split
        // at the home boundary. The home row shows the first homeCount apps;
        // the drawer shows the whole visible list. Both setApps consumers
        // snapshot into their own displayed list, so the shared visible list
        // (possibly the reused visibleScratch) never leaks across UI events.
        List<AppInfo> visible = buildVisibleList();
        if (resolveCount) resolveHomeCount(visible.size());
        else if (homeCount < 0) {
            int stored = prefs.getInt(KEY_HOME_COUNT, 1);
            homeCount = Math.max(1, Math.min(layoutColumns, stored));
        }
        int hc = effectiveHomeCount(visible.size());
        // Clamp BEFORE building the home row so every applyShelfApps()
        // caller gets a safe focusedIndex for free. Without this, a stale
        // index left over from a shrunk home row (hiding several home
        // apps, a smaller-count settings
        // restore, or a cache-vs-live mismatch on cold start) falls
        // through to RecyclingShelfView.setApps()'s
        // Math.min(keepIdx, displayed.size() - 1) fallback, which always
        // lands on the LAST cell -- the "focus snaps to the extreme
        // right" symptom. The async-reconcile call site already guards
        // this explicitly for its own case; this covers every caller.
        if (hc > 0) s.focusedIndex = Math.min(s.focusedIndex, hc - 1);
        pushHomeRow(s, visible, hc);
        AppDrawer d = drawer;
        if (d != null) {
            // An open grid keeps the usage it opened with, so a refresh that
            // lands meanwhile can't reshuffle it under the cursor.
            Map<String, AppUsage.Stat> u = d.getVisibility() == View.VISIBLE ? d.shownUsage : usage;
            d.setApps(allAppsOrder(visible, hc, u), hc, u);
        }
    }

    /** What the grid shows for {@code visible}: the list itself in Custom,
     *  otherwise the top row as is and the rest by {@link #allAppsSort}. */
    private List<AppInfo> allAppsOrder(List<AppInfo> visible, int hc,
                                       Map<String, AppUsage.Stat> u) {
        if (singleRow) return visible;
        return AppUsage.allAppsOrder(visible, hc, a -> a.packageName, u, allAppsSort);
    }

    /** Whether the grid would show a usage order now. Move is off then, since
     *  it saves the order on screen as the custom order. */
    private boolean allAppsUsageSorted() {
        return allAppsUsageSorted(usage);
    }

    private boolean allAppsUsageSorted(Map<String, AppUsage.Stat> u) {
        return !singleRow && AppUsage.sortNeedsUsage(allAppsSort) && u != null;
    }

    /** Whether the single row shows a usage order now. Move is off then,
     *  for the same reason as in the grid. */
    private boolean rowUsageSorted() {
        return singleRow && AppUsage.sortNeedsUsage(allAppsSort) && rowUsage != null;
    }

    /** Order the single row by {@code u}, keeping focus on the same app:
     *  {@code focusKey}, or the focused one when null. Callers pick moments
     *  when the order can't move under the user (see {@link #rowUsage}). */
    private void reorderRow(Map<String, AppUsage.Stat> u, String focusKey) {
        RecyclingShelfView s = shelf;
        if (!singleRow || (s != null && s.reorderMode)) return;
        rowUsage = u;
        lastRowUsage = u;
        if (s == null) return;
        List<AppInfo> visible = buildVisibleList();
        if (visible.isEmpty()) return;
        List<AppInfo> order = AppUsage.singleRowOrder(visible, a -> a.packageName, u, allAppsSort);
        s.usageSorted = rowUsageSorted();
        if (sameApps(order, s.displayed)) return;
        String keep = focusKey;
        if (keep == null && s.focusedIndex >= 0 && s.focusedIndex < s.displayed.size()) {
            keep = s.displayed.get(s.focusedIndex).packageName;
        }
        int idx = keep == null ? -1 : indexOfApp(order, keep);
        if (idx >= 0) s.focusedIndex = idx;
        s.snapNextFocus = true;
        pushHomeRow(s, visible, visible.size());
        // Out of sight, onResume restores focus from the saved index.
        if (!inFront) prefs.edit().putInt(KEY_SCROLL_IDX, s.focusedIndex).apply();
    }

    /** A usage read landed. The single row takes it before the first key
     *  press after Glass comes to the front, after a sort change, or while
     *  Glass is out of sight; otherwise it waits for the next return. */
    private void onUsageRead(Map<String, AppUsage.Stat> fresh) {
        if (!singleRow) return;
        if (!rowSortChanged && inFront && keyPressedSinceFront) return;
        rowSortChanged = false;
        reorderRow(AppUsage.sortNeedsUsage(allAppsSort) ? fresh : null, null);
    }

    private static boolean sameApps(List<AppInfo> a, List<AppInfo> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0, n = a.size(); i < n; i++) if (a.get(i) != b.get(i)) return false;
        return true;
    }

    private static int indexOfApp(List<AppInfo> apps, String identity) {
        for (int i = 0, n = apps.size(); i < n; i++) {
            if (apps.get(i).packageName.equals(identity)) return i;
        }
        return -1;
    }

    /** Whether anything on screen or in the hold-Home bar uses usage data. */
    private boolean usageWanted() {
        return AppUsage.sortNeedsUsage(allAppsSort)
                || (holdHomeOn() && AppUsage.barNeedsUsage(barApps()));
    }

    /** Read usage in the background and keep it for the next grid open and
     *  hold-Home bar. Nothing is read when no setting uses it, and the
     *  numbers are dropped then. */
    private void refreshUsage() {
        if (destroyed) return;
        if (!usageWanted()) { usage = null; return; }
        ThreadPoolExecutor ex = usageExecutor;
        if (ex == null) {
            ex = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.DiscardPolicy());
            ex.allowCoreThreadTimeOut(true);
            usageExecutor = ex;
        }
        final Context appCtx = getApplicationContext();
        try {
            ex.execute(() -> {
                Map<String, AppUsage.Stat> fresh = UsageAccess.read(appCtx, System.currentTimeMillis());
                uiHandler.post(() -> {
                    if (destroyed) return;
                    usage = fresh;
                    onUsageRead(fresh);
                });
            });
        } catch (RuntimeException ignored) {
            // Shut down: the activity is going away.
        }
    }

    private AppInfo findAppByPackage(String pkg) {
        // O(1) via appByPackage. Falls back to a linear scan only if the
        // map is somehow empty while the list is populated — a defensive
        // case that shouldn't be reachable, since the two are mutated
        // together inside loadApps' UI block. The fallback exists to
        // keep the contract "if the package is in appList, return it"
        // robust against any future mutation path that forgets to
        // update the map.
        AppInfo hit = appByPackage.get(pkg);
        if (hit != null) return hit;
        if (appByPackage.isEmpty() && !appList.isEmpty()) {
            for (int i = 0; i < appList.size(); i++) {
                AppInfo a = appList.get(i);
                if (a.packageName.equals(pkg)) return a;
            }
        }
        return null;
    }

    /** Activity-level key dispatch. Three responsibilities:
     *    1. While "Add a button" is open, it gets every key.
     *    2. Look up the keycode in the in-memory keyMap, on every Glass
     *       screen including the settings sheet, so a new button can be
     *       tried right away. Match → run the button's action and consume.
     *       Lookup runs only on the first ACTION_DOWN (repeatCount == 0) to
     *       avoid relaunch storms on a held key; the rest of a taken press
     *       is consumed too.
     *    3. While the settings sheet (Bluetooth panel included) is open,
     *       send it every other key, so stray keys don't bleed through to
     *       the shelf underneath. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        RemoteCaptureView capture = remoteCapture;
        if (capture != null) {
            if (capture.onKey(event)) return true;
            return super.dispatchKeyEvent(event);
        }
        // If the idle-hide UI is active, the first key wakes it up.
        // Swallow the key so it doesn't simultaneously open an app or
        // activate a button shortcut. Re-arm the idle timer so the UI
        // stays visible while the user is active.
        if (idleHideActive) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                applyIdleHide(false);
                scheduleIdleHide();
            }
            return true;  // swallow UP edge too so nothing bleeds through
        }
        // Any key press resets the idle timer (user is active).
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            scheduleIdleHide();
            keyPressedSinceFront = true;
        }
        // Remote buttons, before the settings sheet: they work there too.
        int kc = event.getKeyCode();
        if (keyMap.size() > 0 && keyMap.get(kc) != null && RemoteButtons.isRemappable(event)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (runRemoteButton(kc)) { remoteButtonTaken = kc; return true; }
            } else if (kc == remoteButtonTaken) {
                // The repeats and UP of a press whose DOWN ran an action.
                if (event.getAction() == KeyEvent.ACTION_UP) remoteButtonTaken = -1;
                return true;
            }
        }
        SettingsSheet sheet = settingsSheet;
        if (sheet != null && sheet.isShowing()) {
            if (sheet.handleKeyEvent(event)) return true;
            if (event.getAction() == KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event);
            // Let volume, power and media keys reach Android on their UP
            // edge as well, so the platform always sees a DOWN+UP pair.
            if (isLetThroughKey(event.getKeyCode())) return super.dispatchKeyEvent(event);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** The key whose DOWN ran a Remote buttons action here; its repeats and
     *  UP are consumed too. */
    private int remoteButtonTaken = -1;

    /** Run a Remote buttons action for {@code keyCode}. False when the button
     *  has none, or its app is gone (then the binding is dropped and the
     *  press goes on as normal). */
    private boolean runRemoteButton(int keyCode) {
        String value = keyMap.get(keyCode);
        if (value == null) return false;
        // Buttons work in settings too, so a new one can be tried at once.
        SettingsSheet sheet = settingsSheet;
        boolean sheetOpen = sheet != null && sheet.isShowing();
        if (!RemoteButtons.isAction(value)) {
            AppInfo app = findAppByPackage(value);
            if (app != null) {
                // Leaving Glass closes the sheet, as its pickers do.
                if (sheetOpen) hideSettingsPanel();
                launchApp(app);
                return true;
            }
            // Mapped to an uninstalled package: clean up so the button does
            // its own thing again. Not while the app list is empty (still
            // loading, or cleared by onTrimMemory): the app may be there.
            if (!appList.isEmpty()) {
                keyMap.delete(keyCode);
                saveKeyMap();
            }
            return false;
        }
        switch (value) {
            case RemoteButtons.HOME:
                if (sheetOpen) hideSettingsPanel();
                closeDrawer();
                break;
            case RemoteButtons.ALL_APPS:
                if (sheetOpen && !singleRow) openAllAppsFromSettings();
                else openAllAppsFromRemoteButton();
                break;
            case RemoteButtons.QUICK_BAR:
                // Drawn by the Home button service; without it, the Control
                // Center, the nearest thing on Glass.
                if (!HomeButtonService.showQuickBarIfRunning()) showSettingsPanel();
                break;
            case RemoteButtons.CONTROL_CENTER:
                // A second press closes it, like the panel's own Back.
                if (sheetOpen && "home".equals(sheet.pageId())) hideSettingsPanel();
                else showControlCenter();
                break;
            case RemoteButtons.INPUTS:
                openInputs();
                break;
            case RemoteButtons.SLEEP:
                // The row is hidden below Android 9, but a restored key map
                // can still hold Sleep; the service can't help there.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                    showToast(getString(R.string.toast_sleep_needs_android_9));
                } else if (!HomeButtonService.sleepIfRunning()) {
                    showToast(getString(R.string.toast_sleep_needs_service_where));
                }
                break;
            case RemoteButtons.NONE:
            default:
                break;
        }
        return true;
    }

    /** All apps from a remote button: the grid, unless something else is on
     *  screen or this is the single row (which has no grid). */
    private void openAllAppsFromRemoteButton() {
        AppDrawer d = drawer;
        if (singleRow || anyOverlayLogicallyOpen() || idleHideActive) return;
        if (d != null && d.getVisibility() == View.VISIBLE) return;
        RecyclingShelfView s = shelf;
        if (s != null && s.reorderMode) return;
        openDrawer();
    }

    /** The Control Center's Inputs page, or the Control Center when the TV
     *  has no inputs (it shows that there are none). */
    private void openInputs() {
        showSettingsPanel();
        SettingsSheet sheet = settingsSheet;
        if (sheet != null && sheet.isShowing() && !tvInputApps().isEmpty()) {
            sheet.push(settingsInputsPage());
        }
    }

    /** A remote button the Home button service caught while Glass was in
     *  front (keys the TV handles itself, such as TCL's app buttons, never
     *  reach the window). Runs it like {@link #dispatchKeyEvent} would.
     *  Main thread. */
    static void runRemoteButtonInFront(int keyCode) {
        LauncherActivity a = front;
        if (a == null || a.destroyed) return;
        if (a.idleHideActive) {
            a.applyIdleHide(false);
            a.scheduleIdleHide();
            return;
        }
        a.scheduleIdleHide();
        RemoteCaptureView capture = a.remoteCapture;
        if (capture != null) { capture.onCaught(keyCode); return; }
        a.runRemoteButton(keyCode);
    }

    // ── Settings sheet ───────────────────────────────────────────────────
    //
    // Control Center and the full-screen Glass settings pages (see
    // SettingsSheet), opened from the gear pill. Every page is built from
    // current state by one of the settings*Page() methods below, so a page
    // always shows live values. Hidden apps, the Remote page with its
    // buttons, and the slideshow folder list are pages of the same sheet.
    // Pickers that leave the launcher (wallpaper image, backup file, TV
    // settings) close the sheet first.

    /** Show the shared dim backdrop if it isn't already visible. Idempotent,
     *  so moving between overlays keeps the dim level constant. */
    private void ensureOverlayBackdropVisible() {
        // Any overlay opening cancels idle-hide immediately so the UI is
        // fully visible while the user interacts with a modal card.
        cancelAndRestoreIdleHide();
        View bd = overlayBackdrop;
        if (bd == null) return;
        if (bd.getVisibility() == View.VISIBLE && bd.getAlpha() >= 0.99f) return;
        bd.animate().cancel();
        bd.setVisibility(View.VISIBLE);
        bd.bringToFront();
        bd.animate().alpha(1f).setDuration(140).start();
    }

    /** Hide the shared backdrop once no overlay is open. */
    private void dismissOverlayBackdropIfIdle() {
        View bd = overlayBackdrop;
        if (bd == null) return;
        if (anyOverlayLogicallyOpen()) return;
        bd.animate().cancel();
        bd.animate()
                .alpha(0f)
                .setDuration(140)
                .withEndAction(() -> {
                    if (bd != overlayBackdrop) return;
                    if (anyOverlayLogicallyOpen()) return;
                    bd.setVisibility(View.GONE);
                })
                .start();
    }

    /** True when the settings sheet is open. Drives the backdrop's
     *  stay-or-fade decision and pauses idle-hide. */
    private boolean anyOverlayLogicallyOpen() {
        SettingsSheet sheet = settingsSheet;
        return sheet != null && sheet.isShowing();
    }

    /** Open the settings sheet on its first page. */
    private void showSettingsPanel() {
        if (destroyed) return;
        googleTvSetupStatus = GoogleTvSetup.inspect(this);
        HomeButtonService.refreshIfRunning();
        if (settingsSheet == null) settingsSheet = new SettingsSheet(this, settingsSheetHost());
        if (settingsSheet.isShowing()) return;
        RingView rv = ringView; if (rv != null) rv.setVisibility(View.INVISIBLE);
        // The Control Center's tiles sit under the status capsule, which
        // stays in place, dimmed with the rest of the home (S1B).
        ensureOverlayBackdropVisible();
        settingsSheet.show(settingsHomePage());
    }

    /** The Control Center itself. The sheet stays open while another app is
     *  in front, so it may still show a Glass settings page; that page
     *  closes first, the way Back would leave it. */
    private void showControlCenter() {
        SettingsSheet sheet = settingsSheet;
        if (sheet != null && sheet.isShowing() && !"home".equals(sheet.pageId())) {
            afterSettingsSheetHidden = this::showSettingsPanel;
            sheet.hide();
            return;
        }
        showSettingsPanel();
    }

    /** Close the settings sheet. Layout changes rebuild the launcher once the
     *  sheet has slid away. */
    private void hideSettingsPanel() {
        SettingsSheet sheet = settingsSheet;
        if (sheet != null) sheet.hide();
    }

    /** Re-read every value on the open settings page. */
    private void refreshSettingsRows() {
        SettingsSheet sheet = settingsSheet;
        if (sheet != null) sheet.refresh();
    }

    private SettingsSheet.Host settingsSheetHost() {
        return new SettingsSheet.Host() {
            @Override public FrameLayout root() { return root; }
            @Override public Interpolator menuIn() { return MENU_IN; }
            @Override public Interpolator menuOut() { return MENU_OUT; }
            @Override public boolean isLetThroughKey(int keyCode) {
                return LauncherActivity.isLetThroughKey(keyCode);
            }
            @Override public void onSheetClosing() {
                setStatusCapsuleDimmed(false);
                settingsRecreatePending = layoutApplyPending;
                layoutApplyPending = false;
                View mb = mapperBtnView;
                if (mb != null) mb.requestFocus();
                else {
                    View nb = netBtn;
                    if (nb != null) nb.requestFocus();
                }
            }
            @Override public void onSheetHidden() {
                dismissOverlayBackdropIfIdle();
                if (settingsRecreatePending && !destroyed) {
                    settingsRecreatePending = false;
                    afterSettingsSheetHidden = null;
                    recreate();
                    return;
                }
                Runnable next = afterSettingsSheetHidden;
                afterSettingsSheetHidden = null;
                if (next != null && !destroyed) next.run();
            }
            @Override public View createBackdrop(float cornerRadiusPx) {
                // One per Control Center tile, row and button (S1B).
                WallpaperBlurView blur = new WallpaperBlurView(LauncherActivity.this,
                        0f, 0f, true, cornerRadiusPx,
                        TvGlass.LIVE_BLUR_RADIUS_PX[TvGlass.SOURCE_CARD]);
                blur.setSurface(TvGlass.CARD);
                settingsSheetBlurLayer = blur;
                return blur;
            }
            @Override public boolean canFrost() {
                return !systemWallpaper && wallpaperCtl != null && hasBlurSource();
            }
        };
    }

    /** True when the card's blur view has wallpaper pixels to draw. With no
     *  picture loaded yet (a fresh install) it draws nothing, so the card
     *  must use the opaque panel or the home screen shows through it. */
    private boolean hasBlurSource() {
        if (GlassPath.liveBlur()) {
            return showsWallpaper(wallpaperFront) || showsWallpaper(wallpaperBack);
        }
        WallpaperController controller = wallpaperCtl;
        Bitmap preview = controller != null ? controller.frostedPreview() : null;
        return preview != null && !preview.isRecycled();
    }

    private static boolean showsWallpaper(ImageView source) {
        return source != null && source.getVisibility() == View.VISIBLE
                && source.getAlpha() > 0f && source.getDrawable() != null;
    }

    private static String stepper(CharSequence value) {
        return "< " + value + " >";
    }

    /** A setting that is either on or off; Left, Right and OK all flip it. */
    private SettingsSheet.Row onOffRow(String key, int labelRes, int descRes, boolean on,
                                       Runnable toggle) {
        return new SettingsSheet.Row(key, getString(labelRes))
                .description(getString(descRes))
                .value(stepper(getString(on ? R.string.settings_value_on : R.string.settings_value_off)),
                        on ? SettingsSheet.VALUE_ACCENT : SettingsSheet.VALUE_OFF)
                .onStep(direction -> toggle.run());
    }

    /** A row that opens another page. */
    private SettingsSheet.Row pageRow(String key, int labelRes, CharSequence description,
                                      CharSequence value, int valueStyle, Runnable open) {
        return new SettingsSheet.Row(key, getString(labelRes))
                .description(description)
                .value(value != null ? getString(R.string.settings_value_open, value) : "›", valueStyle)
                .onActivate(open);
    }

    /** First page of the sheet: the Control Center (option A,
     *  design/settings-ia). Quick tiles for the TV, then Glass settings and
     *  TV settings as two named rows, then Sleep and Accessibility. Glass's
     *  own settings live one level down, on the full-screen Glass settings
     *  page. */
    private SettingsSheet.Page settingsHomePage() {
        SettingsSheet.Page page = new SettingsSheet.Page("home",
                getString(R.string.settings_title_cc), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>(controlCenterTiles());
            // The Glass icon as a white glyph like the panel's others, next
            // to Android's gear, so the two settings rows can't be mistaken
            // for each other.
            rows.add(new SettingsSheet.Row(ControlCenterLayout.GLASS_SETTINGS,
                    getString(R.string.cc_glass_settings))
                    .iconRes(R.drawable.ic_glass_glyph)
                    .value("›", SettingsSheet.VALUE_LINK)
                    .onActivate(() -> settingsSheet.push(settingsRootPage())));
            rows.add(new SettingsSheet.Row(ControlCenterLayout.TV_SETTINGS,
                    getString(R.string.cc_tv_settings))
                    .iconRes(R.drawable.ic_btp_settings)
                    .value("›", SettingsSheet.VALUE_LINK)
                    .onActivate(() -> {
                        hideSettingsPanel();
                        openSystemSettings();
                    }));
            // Sleep is the Home button service's system action (Android 9+);
            // without the service it fades, and OK opens the page that turns
            // it on.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                boolean canSleep = HomeButtonService.isConnected();
                rows.add(SettingsSheet.Row.button(ControlCenterLayout.SLEEP, getString(R.string.panel_sleep),
                        R.drawable.ic_cc_power)
                        .dimmed(!canSleep)
                        .spoken(canSleep ? null : getString(R.string.toast_sleep_needs_service))
                        .onActivate(this::sleepFromControlCenter));
            }
            rows.add(SettingsSheet.Row.button(ControlCenterLayout.ACCESSIBILITY,
                    getString(R.string.cc_accessibility), R.drawable.ic_cc_accessibility)
                    .onActivate(() -> {
                        hideSettingsPanel();
                        openAccessibilitySettings();
                    }));
            return rows;
        });
        page.controlCenter = true;
        return page;
    }

    /** Control Center tiles, two per line ({@link ControlCenterLayout}). Inputs,
     *  Picture and Screensaver appear only on TVs that have something behind
     *  them. */
    private List<SettingsSheet.Row> controlCenterTiles() {
        // HomeDebug.forceCc: debug-build capture switches (release: false).
        boolean online = netState != NET_NONE && !HomeDebug.forceCc("offline");
        boolean ethernet = online && netState == NET_ETHERNET;
        boolean btOn = this.btOn && !HomeDebug.forceCc("bt_off");
        boolean btConnected = btOn && (this.btConnected || HomeDebug.forceCc("bt_audio"));
        List<AppInfo> inputs = tvInputApps();
        List<String> keys = ControlCenterLayout.tiles(hasBluetooth,
                !inputs.isEmpty() || HomeDebug.forceCc("inputs"),
                canOpen(SettingsLinks.PICTURE) || HomeDebug.forceCc("picture"),
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P,
                canOpen(SettingsLinks.SCREENSAVER));
        List<SettingsSheet.Row> tiles = new ArrayList<>();
        for (String key : keys) {
            switch (key) {
                case ControlCenterLayout.NETWORK:
                    tiles.add(SettingsSheet.Row.tile(key,
                            getString(ethernet ? R.string.cc_ethernet : R.string.cc_wifi),
                            ethernet ? R.drawable.ic_net_ethernet
                                    : online ? R.drawable.ic_net_wifi : R.drawable.ic_net_wifi_off,
                            online)
                            .iconAlert(!online)
                            .description(getString(online ? R.string.cc_connected : R.string.cc_not_connected))
                            .spoken(getString(online ? R.string.cc_connected : R.string.cc_not_connected)
                                    .toLowerCase(java.util.Locale.getDefault()))
                            .onActivate(() -> {
                                hideSettingsPanel();
                                openNetSettings();
                            }));
                    break;
                case ControlCenterLayout.BLUETOOTH:
                    tiles.add(SettingsSheet.Row.tile(key, getString(R.string.bt_title),
                            !btOn ? R.drawable.ic_bt_off : btConnected ? R.drawable.ic_bt_connected : R.drawable.ic_bt,
                            btOn)
                            .description(getString(btConnected ? R.string.cc_bt_audio_connected
                                    : btOn ? R.string.settings_value_on : R.string.settings_value_off))
                            .spoken(getString(btConnected ? R.string.cc_bt_audio_connected
                                    : btOn ? R.string.settings_value_on : R.string.settings_value_off)
                                    .toLowerCase(java.util.Locale.getDefault()))
                            .onActivate(this::onBtPillPressed));
                    break;
                case ControlCenterLayout.INPUTS:
                    tiles.add(SettingsSheet.Row.tile(key, getString(R.string.cc_inputs),
                            R.drawable.ic_cc_input, false)
                            // M2: names only; the list is on the Inputs page.
                            .spoken(inputsSpoken(inputs))
                            .onActivate(() -> settingsSheet.push(settingsInputsPage())));
                    break;
                case ControlCenterLayout.PICTURE:
                    tiles.add(SettingsSheet.Row.tile(key, getString(R.string.cc_picture),
                            R.drawable.ic_cc_picture, false)
                            .onActivate(() -> {
                                hideSettingsPanel();
                                openSettingsLink(SettingsLinks.PICTURE, R.string.toast_no_picture_settings);
                            }));
                    break;
                case ControlCenterLayout.SLEEP_TIMER:
                    tiles.add(sleepTimerTile());
                    break;
                case ControlCenterLayout.SCREENSAVER:
                    tiles.add(SettingsSheet.Row.tile(key, getString(R.string.cc_screensaver),
                            R.drawable.ic_cc_screensaver, false)
                            .onActivate(() -> {
                                hideSettingsPanel();
                                openSettingsLink(SettingsLinks.SCREENSAVER, R.string.toast_no_screensaver);
                            }));
                    break;
                default:
                    break;
            }
        }
        return tiles;
    }

    /** Whether an action leads to a real screen here: something handles it,
     *  and it isn't Google TV's "no app can do that" placeholder. */
    private boolean canOpen(String action) {
        try {
            ResolveInfo info = getPackageManager().resolveActivity(new Intent(action),
                    PackageManager.MATCH_DEFAULT_ONLY);
            return info != null && info.activityInfo != null
                    && SettingsLinks.usable(info.activityInfo.packageName);
        } catch (Exception e) {
            return false;
        }
    }

    /** Start {@code intent} when it leads to a real screen, by
     *  {@link #canOpen}'s rule. False when nothing handles it, it is Google
     *  TV's "no app can do that" placeholder, or it failed to start. */
    private boolean startUsable(Intent intent) {
        try {
            ResolveInfo info = getPackageManager().resolveActivity(intent,
                    PackageManager.MATCH_DEFAULT_ONLY);
            if (info == null || info.activityInfo == null
                    || !SettingsLinks.usable(info.activityInfo.packageName)) return false;
            startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Open a system screen by action, or say it can't be opened. */
    private void openSettingsLink(String action, int failRes) {
        if (!startUsable(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) {
            showError(getString(failRes));
        }
    }

    /** The Control Center's Sleep button: the TV sleeps through the Home
     *  button service. Without it, say so and open the page that turns it on. */
    private void sleepFromControlCenter() {
        if (HomeButtonService.sleepIfRunning()) {
            hideSettingsPanel();
            return;
        }
        openHomeButtonPageForSleep();
    }

    private void openHomeButtonPageForSleep() {
        SettingsSheet sheet = settingsSheet;
        if (sheet == null || !sheet.isShowing()) return;
        showToast(getString(R.string.toast_sleep_needs_service));
        sheet.push(settingsHomeButtonPage());
    }

    /** The Sleep timer tile: "Off", or the time left with the glyph lit
     *  while it runs. The timer lives in the Home button service; without
     *  the service the tile fades and OK opens the page that turns it on. */
    private SettingsSheet.Row sleepTimerTile() {
        boolean canSleep = HomeButtonService.isConnected();
        long due = HomeButtonService.sleepTimerDueAt();
        long now = SystemClock.elapsedRealtime();
        int left = SleepTimer.minutesLeft(due, now);
        scheduleSleepTimerRedraw(due, now);
        String line = !canSleep ? getString(R.string.cc_needs_home_button)
                : left > 0 ? getString(R.string.cc_sleep_timer_left, left)
                : getString(R.string.settings_value_off);
        return SettingsSheet.Row.tile(ControlCenterLayout.SLEEP_TIMER, getString(R.string.cc_sleep_timer),
                R.drawable.ic_cc_sleep_timer, left > 0)
                .description(line)
                .spoken(left > 0 ? getResources().getQuantityString(R.plurals.sleep_timer_left, left, left)
                        : canSleep ? getString(R.string.settings_value_off).toLowerCase(java.util.Locale.getDefault())
                        : getString(R.string.toast_sleep_needs_service))
                .dimmed(!canSleep)
                .onActivate(() -> {
                    if (HomeButtonService.isConnected()) settingsSheet.push(settingsSleepTimerPage());
                    else openHomeButtonPageForSleep();
                });
    }

    /** Redraw the open sheet when the Sleep timer's minutes left change, so
     *  the tile and the page count down. Rescheduled by each redraw; stops
     *  with the timer or once the sheet is closed. Only the two pages that
     *  show the time are redrawn, not whatever page is open by then. */
    private final Runnable sleepTimerRedraw = () -> {
        SettingsSheet sheet = settingsSheet;
        if (destroyed || sheet == null || !sheet.isShowing()) return;
        String page = sheet.pageId();
        if ("home".equals(page) || "sleep_timer".equals(page)) refreshSettingsRows();
    };

    private void scheduleSleepTimerRedraw(long due, long now) {
        uiHandler.removeCallbacks(sleepTimerRedraw);
        long wait = SleepTimer.untilNextChange(due, now);
        // A little past the change, so the redraw reads the new minute.
        if (wait >= 0) uiHandler.postDelayed(sleepTimerRedraw, wait + 50);
    }

    /** The Sleep timer page: Off and the timer choices, the running one
     *  checked, and the time left under them. It opens on Off. OK sets it
     *  and goes back to the Control Center, where the tile shows the time
     *  left. */
    private SettingsSheet.Page settingsSleepTimerPage() {
        SettingsSheet.Page page = new SettingsSheet.Page("sleep_timer", getString(R.string.cc_sleep_timer), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            int chosen = HomeButtonService.sleepTimerMinutes();
            long due = HomeButtonService.sleepTimerDueAt();
            long now = SystemClock.elapsedRealtime();
            for (int minutes : SleepTimer.CHOICES) {
                String label = sleepTimerChoiceLabel(minutes);
                rows.add(new SettingsSheet.Row("timer:" + minutes, label)
                        .description(minutes == 0 ? getString(R.string.sleep_timer_desc_off)
                                : getString(R.string.sleep_timer_desc, label))
                        .value(minutes == chosen ? "✓" : null, SettingsSheet.VALUE_ACCENT)
                        .onActivate(() -> setSleepTimer(minutes)));
            }
            int left = SleepTimer.minutesLeft(due, now);
            if (left > 0) {
                rows.add(SettingsSheet.Row.info("left",
                        getResources().getQuantityString(R.plurals.sleep_timer_left, left, left)));
                scheduleSleepTimerRedraw(due, now);
            }
            return rows;
        });
        // Off is focused even while a timer runs (its choice keeps the
        // check), so cancelling it from the tile is one press of OK.
        page.initialKey = "timer:0";
        page.iconRes = R.drawable.ic_cc_sleep_timer;
        return page;
    }

    private String sleepTimerChoiceLabel(int minutes) {
        switch (minutes) {
            case 0:   return getString(R.string.settings_value_off);
            case 60:  return getString(R.string.sleep_timer_1_hour);
            case 90:  return getString(R.string.sleep_timer_90_min);
            case 120: return getString(R.string.sleep_timer_2_hours);
            default:  return getResources().getQuantityString(R.plurals.sleep_timer_minutes, minutes, minutes);
        }
    }

    private void setSleepTimer(int minutes) {
        if (!HomeButtonService.setSleepTimer(minutes)) {
            // The service stopped while the page was open.
            showToast(getString(R.string.toast_sleep_needs_service_where));
        }
        SettingsSheet sheet = settingsSheet;
        if (sheet != null && "sleep_timer".equals(sheet.pageId())) {
            sheet.back(ControlCenterLayout.SLEEP_TIMER);
        }
        refreshSettingsRows();
    }

    /** Glass settings (option B, design/settings-ia): one full-screen list of
     *  Glass's own categories. The big tile shows the focused category's
     *  icon, and its description lists the settings inside, by the same
     *  names the pages use. TV settings and the version end the list. */
    private SettingsSheet.Page settingsRootPage() {
        SettingsSheet.Page page = new SettingsSheet.Page("root",
                getString(R.string.settings_title_main), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            int hidden = hiddenAppsSorted().size();
            int buttons = assignedRemoteButtons().size();
            rows.add(pageRow("wallpaper", R.string.settings_row_wallpaper_menu,
                    contents(R.string.settings_row_wallpaper_source, R.string.settings_contents_picture_or_folder,
                            R.string.settings_row_change_picture, R.string.settings_row_idle_hide),
                    wallpaperSourceLabel(wallpaperSource()), SettingsSheet.VALUE_LINK,
                    () -> settingsSheet.push(settingsWallpaperPage()))
                    .iconRes(R.drawable.ic_cc_wallpaper));
            rows.add(pageRow("home_screen", R.string.settings_row_home_screen_menu,
                    contents(R.string.settings_row_home_layout, R.string.settings_row_layout_columns,
                            R.string.settings_row_wrap_home_row, R.string.settings_row_card_corner,
                            R.string.settings_row_focus_outline, R.string.settings_row_favorites_background,
                            R.string.settings_row_custom_icon_background, R.string.settings_row_show_clock),
                    getString(singleRow ? R.string.settings_home_layout_single
                            : R.string.settings_home_layout_grid), SettingsSheet.VALUE_LINK,
                    () -> settingsSheet.push(settingsHomeScreenPage()))
                    .iconRes(R.drawable.ic_cc_appearance));
            rows.add(pageRow("apps", R.string.settings_row_apps_menu,
                    contents(R.string.settings_row_manage_hidden, R.string.settings_row_all_apps_sort),
                    hidden > 0 ? getResources().getQuantityString(R.plurals.settings_value_hidden, hidden, hidden)
                            : null, SettingsSheet.VALUE_LINK,
                    () -> settingsSheet.push(settingsAppsPage()))
                    .iconRes(R.drawable.ic_cc_grid));
            rows.add(pageRow("remote", R.string.settings_row_remote_menu,
                    contents(R.string.settings_row_home_on_home, R.string.settings_row_hold_home,
                            R.string.settings_row_bar_apps, R.string.settings_section_your_buttons,
                            R.string.settings_row_shortcuts_any_app),
                    buttons > 0 ? getResources().getQuantityString(R.plurals.settings_value_buttons, buttons, buttons)
                            : null, SettingsSheet.VALUE_LINK,
                    () -> settingsSheet.push(settingsRemotePage()))
                    .iconRes(R.drawable.ic_btp_remote));
            rows.add(pageRow("default_home", R.string.settings_row_default_home_menu,
                    contents(R.string.settings_row_launcher_activate, R.string.settings_row_home_button_menu,
                            R.string.settings_row_launcher_restore),
                    defaultHomeValue(), SettingsSheet.VALUE_LINK,
                    () -> settingsSheet.push(settingsDefaultHomePage()))
                    .iconRes(R.drawable.ic_cc_home));
            rows.add(pageRow("backup", R.string.settings_row_backup_menu,
                    contents(R.string.settings_row_backup, R.string.settings_row_restore),
                    null, SettingsSheet.VALUE_LINK, () -> settingsSheet.push(settingsBackupPage()))
                    .iconRes(R.drawable.ic_cc_backup));
            rows.add(pageRow("tv_settings", R.string.cc_tv_settings,
                    getString(R.string.settings_desc_tv_settings), null, SettingsSheet.VALUE_LINK,
                    () -> {
                        hideSettingsPanel();
                        openSystemSettings();
                    })
                    .iconRes(R.drawable.ic_btp_settings)
                    .gapBefore());
            String version = appVersionName();
            if (version != null) {
                rows.add(SettingsSheet.Row.info("version",
                        getString(R.string.settings_info_version, version)));
            }
            return rows;
        });
        page.glyphFollowsFocus = true;
        page.iconRes = R.drawable.ic_cc_wallpaper;
        return page;
    }

    /** A category's description on Glass settings: the names of its
     *  settings, "Layout · Icons per row · …". */
    private String contents(int... labelRes) {
        StringBuilder sb = new StringBuilder();
        for (int res : labelRes) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(getString(res));
        }
        return sb.toString();
    }

    /** What opens on Home: Glass (the default Home), Glass through the Home
     *  button service, or Google TV. */
    private String defaultHomeValue() {
        if (glassIsDefaultHome()) return getString(R.string.settings_value_default_home_glass);
        if (homeButtonActive()) return getString(R.string.settings_row_home_button_menu);
        return getString(R.string.settings_value_default_home_google_tv);
    }

    /** TV inputs (HDMI, AV, ...) in launcher order, hidden ones included. */
    private List<AppInfo> tvInputApps() {
        List<AppInfo> inputs = new ArrayList<>();
        for (int i = 0, n = appList.size(); i < n; i++) {
            AppInfo app = appList.get(i);
            if (app.tvInputId != null) inputs.add(app);
        }
        return inputs;
    }

    private SettingsSheet.Page settingsInputsPage() {
        return new SettingsSheet.Page("inputs", getString(R.string.cc_inputs), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            for (AppInfo app : tvInputApps()) {
                rows.add(new SettingsSheet.Row("input:" + app.packageName, app.label)
                        .icon(smallIconFor(app), app.packageName)
                        .onActivate(() -> {
                            hideSettingsPanel();
                            launchApp(app);
                        }));
            }
            return rows;
        }).icon(R.drawable.ic_cc_input);
    }

    /** All apps button: open the grid once the sheet has slid away, so the
     *  sheet's close doesn't take focus back from the grid. */
    private void openAllAppsFromSettings() {
        afterSettingsSheetHidden = this::openDrawer;
        hideSettingsPanel();
    }

    /** The Accessibility screen: TV Settings' own page first, then the
     *  standard one, skipping Google TV's placeholder ("You don't have an
     *  app that can do that", TCL), then the main Settings screen. */
    private void openAccessibilitySettings() {
        for (String action : SettingsLinks.ACCESSIBILITY_ACTIONS) {
            if (startUsable(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return;
        }
        openSystemSettings();
    }

    /** Re-read the Control Center when the network or Bluetooth state its
     *  tiles show has changed. */
    private void refreshControlCenter() {
        SettingsSheet sheet = settingsSheet;
        if (sheet != null && sheet.isShowing() && "home".equals(sheet.pageId())) sheet.refresh();
    }

    /** Home screen (was Appearance): layout first, then the look under a
     *  LOOK heading. Focus border and Focus color are one Focus outline
     *  setting: Off, then each color. */
    private SettingsSheet.Page settingsHomeScreenPage() {
        SettingsSheet.Page page = new SettingsSheet.Page("home_screen",
                getString(R.string.settings_title_home_screen), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            // tvOS: the first group has no heading, so "Layout" isn't said twice.
            rows.add(new SettingsSheet.Row("home_layout", getString(R.string.settings_row_home_layout))
                    .description(getString(singleRow ? R.string.settings_desc_home_layout_single
                            : R.string.settings_desc_home_layout_grid))
                    .value(stepper(getString(singleRow ? R.string.settings_home_layout_single
                            : R.string.settings_home_layout_grid)), SettingsSheet.VALUE_ACCENT)
                    .onStep(direction -> toggleSingleRow()));
            rows.add(new SettingsSheet.Row("columns", getString(R.string.settings_row_layout_columns))
                    .description(getString(R.string.settings_desc_layout_columns))
                    .value(stepper(Integer.toString(layoutColumns)), SettingsSheet.VALUE_ACCENT)
                    .onStep(this::stepLayoutColumns));
            rows.add(onOffRow("wrap_home_row", R.string.settings_row_wrap_home_row,
                    R.string.settings_desc_wrap_home_row, wrapHomeRow, this::toggleWrapHomeRow));
            rows.add(SettingsSheet.Row.section("look", getString(R.string.settings_section_look)));
            rows.add(new SettingsSheet.Row("corner", getString(R.string.settings_row_card_corner))
                    .description(getString(R.string.settings_desc_card_corner))
                    .value(stepper(cardCornerPercent + "%"), SettingsSheet.VALUE_ACCENT)
                    .onStep(this::stepCardCorner));
            rows.add(new SettingsSheet.Row("focus_outline", getString(R.string.settings_row_focus_outline))
                    .description(getString(R.string.settings_desc_focus_outline))
                    .value(stepper(focusBorderEnabled ? LayoutOptions.focusColorName(focusBorderColor)
                                    : getString(R.string.settings_value_off)),
                            focusBorderEnabled ? SettingsSheet.VALUE_ACCENT : SettingsSheet.VALUE_OFF)
                    .onStep(this::stepFocusOutline));
            rows.add(onOffRow("favorites_background", R.string.settings_row_favorites_background,
                    R.string.settings_desc_favorites_background, favoritesBackground,
                    this::toggleFavoritesBackground));
            rows.add(onOffRow("custom_icon_background", R.string.settings_row_custom_icon_background,
                    R.string.settings_desc_custom_icon_background, customIconBackground,
                    this::toggleCustomIconBackground));
            rows.add(new SettingsSheet.Row("clock", getString(R.string.settings_row_show_clock))
                    .description(getString(R.string.settings_desc_clock))
                    .value(stepper(getString(clockMode == CLOCK_STATUS ? R.string.settings_clock_value_status
                                    : clockMode == CLOCK_FULL ? R.string.settings_clock_value_full
                                    : clockMode == CLOCK_TIME_ONLY ? R.string.settings_clock_value_time
                                    : R.string.settings_value_off)),
                            clockMode == CLOCK_OFF ? SettingsSheet.VALUE_OFF : SettingsSheet.VALUE_ACCENT)
                    .onStep(this::stepClockMode));
            return rows;
        });
        page.footer = () -> layoutApplyPending ? getString(R.string.settings_footer_apply_on_close) : null;
        page.iconRes = R.drawable.ic_cc_appearance;
        // Layout changes rebuild the launcher once settings close
        // (onSheetClosing), so Back returns to Glass settings with the
        // Home screen row focused, as from every other page.
        return page;
    }

    private SettingsSheet.Page settingsWallpaperPage() {
        return new SettingsSheet.Page("wallpaper",
                getString(R.string.settings_title_wallpaper), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            int source = wallpaperSource();
            rows.add(new SettingsSheet.Row("source", getString(R.string.settings_row_wallpaper_source))
                    .description(getString(source == WallpaperModes.SYSTEM ? R.string.settings_desc_source_system
                            : source == WallpaperModes.SLIDESHOW ? R.string.settings_desc_source_slideshow
                            : R.string.settings_desc_source_picture))
                    .value(stepper(wallpaperSourceLabel(source)), SettingsSheet.VALUE_ACCENT)
                    .onStep(direction -> setWallpaperSource(
                            WallpaperModes.stepSource(wallpaperSource(), direction))));
            if (source == WallpaperModes.PICTURE) {
                boolean chosen = prefs.getString(KEY_WP_URI, null) != null;
                rows.add(new SettingsSheet.Row("picture", getString(R.string.settings_row_picture))
                        .description(getString(R.string.settings_desc_picture))
                        .value(getString(R.string.settings_value_open, getString(chosen
                                ? R.string.settings_value_change : R.string.settings_value_choose)),
                                SettingsSheet.VALUE_LINK)
                        .onActivate(() -> {
                            hideSettingsPanel();
                            openStoragePicker();
                        }));
            } else if (source == WallpaperModes.SLIDESHOW) {
                rows.add(new SettingsSheet.Row("folder", getString(R.string.settings_row_slideshow_folder))
                        .description(getString(R.string.settings_desc_slideshow_folder))
                        .value(getString(R.string.settings_value_open, slideshowFolderLabel()),
                                SettingsSheet.VALUE_LINK)
                        .onActivate(this::pickSlideshowFolder));
                rows.add(new SettingsSheet.Row("change", getString(R.string.settings_row_change_picture))
                        .description(getString(R.string.settings_desc_change_picture))
                        .value(stepper(changePictureLabel(
                                WallpaperModes.changeValue(slideshowDurationSec, slideshowRestart))),
                                SettingsSheet.VALUE_ACCENT)
                        .onStep(direction -> setChangePicture(WallpaperModes.stepChange(
                                WallpaperModes.changeValue(slideshowDurationSec, slideshowRestart),
                                direction, SLIDESHOW_DEFAULT_SEC))));
            }
            rows.add(new SettingsSheet.Row("idle", getString(R.string.settings_row_idle_hide))
                    .description(getString(R.string.settings_desc_idle_hide))
                    .value(stepper(idleHideSec > 0
                                    ? getString(R.string.settings_value_after, durationLabel(idleHideSec))
                                    : getString(R.string.settings_value_off)),
                            idleHideSec > 0 ? SettingsSheet.VALUE_ACCENT : SettingsSheet.VALUE_OFF)
                    .onStep(this::stepIdleHide)
                    .gapBefore());
            return rows;
        }).icon(R.drawable.ic_cc_wallpaper);
    }

    private SettingsSheet.Page settingsFoldersPage() {
        SettingsSheet.Page page = new SettingsSheet.Page("folders",
                getString(R.string.settings_title_folders), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            for (int i = 0; i < folderPickerData.size(); i++) {
                final int index = i;
                String[] folder = folderPickerData.get(i);
                int count = parseCount(folder[2]);
                rows.add(new SettingsSheet.Row("folder:" + folder[0], folder[1])
                        .description(getResources().getQuantityString(
                                R.plurals.settings_count_photos, count, count))
                        .value(folder[0].equals(slideshowFolderUri) ? "✓" : null, SettingsSheet.VALUE_ACCENT)
                        .onActivate(() -> selectFolder(index)));
            }
            return rows;
        });
        page.initialKey = slideshowFolderUri != null ? "folder:" + slideshowFolderUri : null;
        page.iconRes = R.drawable.ic_cc_wallpaper;
        return page;
    }

    /** Apps: hidden apps and the order of all apps. Remote buttons and
     *  "Home opens all apps" moved to Remote. */
    private SettingsSheet.Page settingsAppsPage() {
        return new SettingsSheet.Page("apps",
                getString(R.string.settings_title_apps), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            int hidden = hiddenAppsSorted().size();
            rows.add(pageRow("hidden", R.string.settings_row_manage_hidden,
                    getString(R.string.settings_desc_hidden_apps),
                    hidden > 0 ? getResources().getQuantityString(R.plurals.settings_value_hidden, hidden, hidden)
                            : getString(R.string.settings_value_none),
                    SettingsSheet.VALUE_LINK, () -> settingsSheet.push(settingsHiddenAppsPage())));
            rows.add(allAppsSortRow());
            return rows;
        }).icon(R.drawable.ic_cc_grid);
    }

    private SettingsSheet.Page settingsHiddenAppsPage() {
        SettingsSheet.Page page = new SettingsSheet.Page("hidden",
                getString(R.string.settings_title_hidden), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            for (AppInfo app : hiddenAppsSorted()) {
                rows.add(new SettingsSheet.Row("app:" + app.packageName, app.label)
                        .icon(smallIconFor(app), app.packageName)
                        .onActivate(() -> openHiddenApp(app))
                        .onLongActivate(() -> unhideFromSettings(app)));
            }
            if (rows.isEmpty()) {
                rows.add(SettingsSheet.Row.info("empty", getString(R.string.settings_hidden_empty)));
            }
            return rows;
        });
        page.onLeave = this::applyHiddenAppsChanges;
        page.iconRes = R.drawable.ic_cc_hidden;
        return page;
    }

    /** Remote: what Home does (on Glass, and held), then your buttons right
     *  on this page (Add a button, each button with an action, Works in any
     *  app), then the buttons that keep their jobs. */
    private SettingsSheet.Page settingsRemotePage() {
        return new SettingsSheet.Page("remote",
                getString(R.string.settings_title_remote), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            rows.add(SettingsSheet.Row.section("home_button",
                    getString(R.string.settings_section_home_button)));
            rows.add(homeOnHomeRow());
            rows.add(holdHomeRow());
            rows.add(barAppsRow());
            rows.add(SettingsSheet.Row.section("your_buttons",
                    getString(R.string.settings_section_your_buttons)));
            rows.add(new SettingsSheet.Row("add", getString(R.string.remote_button_add))
                    .description(getString(R.string.remote_button_add_desc))
                    .iconRes(R.drawable.ic_btp_add)
                    .value("›", SettingsSheet.VALUE_LINK)
                    .onActivate(this::showRemoteCapture));
            for (int keyCode : assignedRemoteButtons()) {
                String value = keyMap.get(keyCode);
                SettingsSheet.Row row = new SettingsSheet.Row("slot:" + keyCode,
                        remoteButtonLabel(keyCode))
                        .description(remoteActionSentence(value))
                        .value(getString(R.string.settings_value_open, remoteActionName(value)),
                                SettingsSheet.VALUE_LINK)
                        .onActivate(() -> settingsSheet.push(settingsRemoteActionPage(keyCode)));
                int slot = shortcutSlot(keyCode);
                if (slot >= 0) {
                    row.iconView(new ShortcutTagView(SHORTCUT_GLYPHS[slot], SHORTCUT_TAGS[slot]), 11);
                } else {
                    row.iconRes(R.drawable.ic_remote_button);
                }
                rows.add(row);
            }
            rows.add(shortcutsAnyAppRow());
            rows.add(SettingsSheet.Row.info("cant_change",
                    getString(R.string.remote_button_cant_change)).gapBefore());
            // Debug builds only: the key probe (moved here from Default home & backup).
            SettingsSheet.Row probe = KeyProbe.settingsRow(this);
            if (probe != null) rows.add(probe);
            return rows;
        }).icon(R.drawable.ic_btp_remote);
    }

    /** "Home on the home screen": Home on Glass opens all apps, or does
     *  nothing. Faded with a single row, which has no app grid. */
    private SettingsSheet.Row homeOnHomeRow() {
        boolean on = homeOpensAllApps;
        return new SettingsSheet.Row("home_opens_all_apps", getString(R.string.settings_row_home_on_home))
                .description(getString(singleRow ? R.string.settings_desc_home_on_home_single
                        : on ? R.string.settings_desc_home_on_home_all_apps
                        : R.string.settings_desc_home_on_home_nothing))
                .value(stepper(getString(on ? R.string.settings_value_all_apps
                                : R.string.settings_value_nothing)),
                        on ? SettingsSheet.VALUE_ACCENT : SettingsSheet.VALUE_OFF)
                .dimmed(singleRow)
                .onStep(direction -> toggleHomeOpensAllApps());
    }

    /** "Hold Home": the Quick bar (the hold-Home bar) or Android's recent
     *  apps. It needs the Home button service running; when it is off or
     *  stopped (TCL after an update) the row fades and OK opens the Home
     *  button page, which offers Restart. Same test as Sleep. */
    private SettingsSheet.Row holdHomeRow() {
        boolean bar = holdHomeOn();
        SettingsSheet.Row row = new SettingsSheet.Row("hold_home", getString(R.string.settings_row_hold_home))
                .description(getString(bar ? R.string.settings_desc_hold_home_bar
                        : R.string.settings_desc_hold_home_recents))
                .value(stepper(getString(bar ? R.string.settings_value_quick_bar
                        : R.string.settings_value_android_recents)), SettingsSheet.VALUE_ACCENT)
                .onStep(direction -> toggleHoldHome());
        if (!HomeButtonService.isConnected()) {
            row.description(getString(R.string.settings_desc_needs_home_button))
                    .dimmed(true)
                    .onActivate(() -> settingsSheet.push(settingsHomeButtonPage()));
        }
        return row;
    }

    /** Buttons with an action, by name. An app that isn't in the app list
     *  (yet) is left out; {@link #pruneKeyMap} drops it once it is gone. */
    private List<Integer> assignedRemoteButtons() {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < keyMap.size(); i++) {
            String value = keyMap.valueAt(i);
            if (!RemoteButtons.isAction(value) && findAppByPackage(value) == null) continue;
            out.add(keyMap.keyAt(i));
        }
        Collections.sort(out, (a, b) ->
                String.CASE_INSENSITIVE_ORDER.compare(remoteButtonName(a), remoteButtonName(b)));
        return out;
    }

    /** Index of a button with its own tag in {@link #SHORTCUT_KEYCODES}, or -1. */
    private static int shortcutSlot(int keyCode) {
        for (int i = 0; i < SHORTCUT_KEYCODES.length; i++) {
            if (SHORTCUT_KEYCODES[i] == keyCode) return i;
        }
        return -1;
    }

    /** The action's short name: the app's name, or "All apps" and so on. */
    private String remoteActionName(String value) {
        if (value == null) return getString(R.string.remote_action_not_changed);
        if (!RemoteButtons.isAction(value)) {
            AppInfo app = findAppByPackage(value);
            return app != null ? app.label : value;
        }
        switch (value) {
            case RemoteButtons.HOME:           return getString(R.string.remote_action_home);
            case RemoteButtons.ALL_APPS:       return getString(R.string.remote_action_all_apps);
            case RemoteButtons.QUICK_BAR:      return getString(R.string.settings_value_quick_bar);
            case RemoteButtons.CONTROL_CENTER: return getString(R.string.remote_action_control_center);
            case RemoteButtons.INPUTS:         return getString(R.string.cc_inputs);
            case RemoteButtons.SLEEP:          return getString(R.string.panel_sleep);
            case RemoteButtons.NONE:
            default:                           return getString(R.string.remote_action_none);
        }
    }

    /** What the button does, for its row: "Opens Nuvio". */
    private String remoteActionSentence(String value) {
        if (RemoteButtons.NONE.equals(value)) return getString(R.string.remote_row_none);
        if (RemoteButtons.SLEEP.equals(value)) return getString(R.string.remote_row_sleep);
        if (RemoteButtons.QUICK_BAR.equals(value)) return getString(R.string.remote_row_quick_bar);
        return getString(R.string.remote_row_opens, remoteActionName(value));
    }

    /** What one button does: Not changed, Do nothing, Glass's own screens,
     *  the TV's, or an app. OK picks one and goes back to Remote buttons. */
    private SettingsSheet.Page settingsRemoteActionPage(int keyCode) {
        final String button = remoteButtonLabel(keyCode);
        SettingsSheet.Page page = new SettingsSheet.Page("remote_action", button, () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            String bound = keyMap.get(keyCode);
            rows.add(remoteActionRow(keyCode, null, R.string.remote_action_not_changed,
                    R.drawable.ic_undo, getString(R.string.remote_desc_not_changed, button), bound));
            rows.add(remoteActionRow(keyCode, RemoteButtons.NONE, R.string.remote_action_none,
                    R.drawable.ic_block, getString(R.string.remote_desc_none, button), bound));
            rows.add(SettingsSheet.Row.section("glass", getString(R.string.remote_section_glass)));
            rows.add(remoteActionRow(keyCode, RemoteButtons.HOME, R.string.remote_action_home,
                    R.drawable.ic_cc_home, getString(R.string.remote_desc_opens, button,
                            getString(R.string.remote_action_home)), bound));
            if (!singleRow) {
                rows.add(remoteActionRow(keyCode, RemoteButtons.ALL_APPS, R.string.remote_action_all_apps,
                        R.drawable.ic_cc_grid, getString(R.string.remote_desc_opens, button,
                                getString(R.string.remote_action_all_apps)), bound));
            }
            rows.add(remoteActionRow(keyCode, RemoteButtons.CONTROL_CENTER,
                    R.string.remote_action_control_center, R.drawable.ic_control_center,
                    getString(R.string.remote_desc_control_center, button), bound));
            // The Quick bar is drawn by the Home button service.
            SettingsSheet.Row quickBar = remoteActionRow(keyCode, RemoteButtons.QUICK_BAR,
                    R.string.settings_value_quick_bar, R.drawable.ic_quick_bar,
                    getString(R.string.remote_desc_quick_bar, button), bound);
            if (!HomeButtonService.isConnected()) {
                quickBar.description(getString(R.string.remote_desc_needs_service)).dimmed(true);
            }
            rows.add(quickBar);
            List<SettingsSheet.Row> tv = new ArrayList<>();
            if (!tvInputApps().isEmpty()) {
                tv.add(remoteActionRow(keyCode, RemoteButtons.INPUTS, R.string.cc_inputs,
                        R.drawable.ic_cc_input, getString(R.string.remote_desc_opens, button,
                                getString(R.string.cc_inputs)), bound));
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                SettingsSheet.Row sleep = remoteActionRow(keyCode, RemoteButtons.SLEEP,
                        R.string.panel_sleep, R.drawable.ic_cc_power,
                        getString(R.string.remote_desc_sleep, button), bound);
                // Sleep is the Home button service's system action.
                if (!HomeButtonService.isConnected()) {
                    sleep.description(getString(R.string.remote_desc_needs_service)).dimmed(true);
                }
                tv.add(sleep);
            }
            if (!tv.isEmpty()) {
                rows.add(SettingsSheet.Row.section("tv", getString(R.string.remote_section_tv)));
                rows.addAll(tv);
            }
            rows.add(SettingsSheet.Row.section("apps", getString(R.string.remote_section_apps)));
            List<AppInfo> apps = new ArrayList<>(appList);
            Collections.sort(apps, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label));
            for (AppInfo app : apps) {
                if (app.tvInputId != null) continue;   // inputs aren't apps to open
                rows.add(new SettingsSheet.Row("app:" + app.packageName, app.label)
                        .icon(smallIconFor(app), app.packageName)
                        .description(getString(R.string.remote_desc_opens, button, app.label))
                        .value(app.packageName.equals(bound) ? "✓" : null, SettingsSheet.VALUE_ACCENT)
                        .onActivate(() -> assignRemoteButton(keyCode, app.packageName)));
            }
            return rows;
        });
        String current = keyMap.get(keyCode);
        page.initialKey = remoteActionKey(current);
        page.iconRes = R.drawable.ic_btp_remote;
        return page;
    }

    /** The row key of an action on {@link #settingsRemoteActionPage}. */
    private static String remoteActionKey(String value) {
        if (value == null) return "act:not_changed";
        return RemoteButtons.isAction(value) ? "act:" + value : "app:" + value;
    }

    private SettingsSheet.Row remoteActionRow(int keyCode, String value, int labelRes, int iconRes,
                                              String description, String bound) {
        boolean checked = value == null ? bound == null : value.equals(bound);
        return new SettingsSheet.Row(remoteActionKey(value), getString(labelRes))
                .iconRes(iconRes)
                .description(description)
                .value(checked ? "✓" : null, SettingsSheet.VALUE_ACCENT)
                .onActivate(() -> assignRemoteButton(keyCode, value));
    }

    /** Save a button's action ({@code null}: Not changed) and go back to
     *  Remote buttons on its row. */
    private void assignRemoteButton(int keyCode, String value) {
        if (value == null) keyMap.delete(keyCode);
        else keyMap.put(keyCode, value);
        saveKeyMap();
        SettingsSheet sheet = settingsSheet;
        if (sheet != null && "remote_action".equals(sheet.pageId())) {
            sheet.back(value != null ? "slot:" + keyCode : "add");
        }
        refreshSettingsRows();
    }

    /** "Add a button": a full-screen prompt over the settings page that
     *  waits for one remote button, then opens its action page. */
    private void showRemoteCapture() {
        if (remoteCapture != null || destroyed || root == null) return;
        RemoteCaptureView v = new RemoteCaptureView(this, density,
                !HomeButtonService.isConnected(), new RemoteCaptureView.Listener() {
                    @Override public void onCaught(int keyCode) {
                        closeRemoteCapture();
                        SettingsSheet sheet = settingsSheet;
                        if (sheet != null && sheet.isShowing()) {
                            sheet.push(settingsRemoteActionPage(keyCode));
                        }
                    }
                    @Override public void onCancel() {
                        closeRemoteCapture();
                    }
                });
        root.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        v.bringToFront();
        remoteCapture = v;
        // The service sees buttons the TV keeps from the window.
        HomeButtonService.setCapture(true);
    }

    private void closeRemoteCapture() {
        RemoteCaptureView v = remoteCapture;
        if (v == null) return;
        remoteCapture = null;
        HomeButtonService.setCapture(false);
        ViewGroup parent = (ViewGroup) v.getParent();
        if (parent != null) parent.removeView(v);
    }

    /** "Works in any app" (off by default): assigned buttons open their app
     *  from other apps too, through the Home button service. When it is off
     *  or stopped the row says so, and OK opens the Home button page. */
    private SettingsSheet.Row shortcutsAnyAppRow() {
        boolean on = shortcutsAnyAppOn();
        SettingsSheet.Row row = onOffRow("shortcuts_any_app", R.string.settings_row_shortcuts_any_app,
                on ? R.string.settings_desc_shortcuts_any_app_on
                   : R.string.settings_desc_shortcuts_any_app_off,
                on, this::toggleShortcutsAnyApp).gapBefore();
        if (!HomeButtonService.isConnected()) {
            row.description(getString(R.string.settings_desc_needs_home_button))
                    .dimmed(true)
                    .onActivate(() -> settingsSheet.push(settingsHomeButtonPage()));
        }
        return row;
    }

    private boolean shortcutsAnyAppOn() {
        return prefs.getBoolean(KEY_SHORTCUTS_ANY_APP, false);
    }

    private void toggleShortcutsAnyApp() {
        prefs.edit().putBoolean(KEY_SHORTCUTS_ANY_APP, !shortcutsAnyAppOn()).apply();
        HomeButtonService.refreshIfRunning();
        refreshSettingsRows();
    }

    /** Default home: the two ways to make Home open Glass side by side (the
     *  one-time ADB setup and the Home button service), and the way back to
     *  Google TV Home. Was Default home & backup plus its Default home page. */
    private SettingsSheet.Page settingsDefaultHomePage() {
        return new SettingsSheet.Page("default_home",
                getString(R.string.settings_title_default_home), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            boolean active = !googleTvSetupRunning.get() && googleTvSetupStatus != null
                    && googleTvSetupStatus.state == GoogleTvSetup.State.ACTIVE;
            rows.add(SettingsSheet.Row.info("status", getString(glassIsDefaultHome()
                    ? R.string.settings_default_home_status_glass
                    : homeButtonActive() ? R.string.settings_default_home_status_button
                    : R.string.settings_default_home_status_google_tv)));
            rows.add(new SettingsSheet.Row("launcher_activate", getString(R.string.settings_row_launcher_activate))
                    .description(getString(R.string.settings_desc_launcher_activate))
                    .value(getString(R.string.settings_value_open, googleTvHomeStatusLabel()),
                            active ? SettingsSheet.VALUE_ACCENT : SettingsSheet.VALUE_LINK)
                    .onActivate(() -> {
                        hideSettingsPanel();
                        showGoogleTvSetupConfirmation(false);
                    }));
            rows.add(pageRow("home_button", R.string.settings_row_home_button_menu,
                    getString(R.string.settings_desc_home_button), homeButtonStatusLabel(),
                    homeButtonActive() ? SettingsSheet.VALUE_ACCENT : SettingsSheet.VALUE_LINK,
                    () -> settingsSheet.push(settingsHomeButtonPage())));
            rows.add(new SettingsSheet.Row("launcher_restore", getString(R.string.settings_row_launcher_restore))
                    .description(getString(R.string.settings_desc_launcher_restore))
                    .gapBefore()
                    .onActivate(() -> {
                        hideSettingsPanel();
                        showGoogleTvSetupConfirmation(true);
                    }));
            return rows;
        }).icon(R.drawable.ic_cc_home);
    }

    /** Backup & restore: split from Default home & backup. */
    private SettingsSheet.Page settingsBackupPage() {
        return new SettingsSheet.Page("backup",
                getString(R.string.settings_title_backup), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            rows.add(new SettingsSheet.Row("backup", getString(R.string.settings_row_backup))
                    .description(getString(R.string.settings_desc_backup))
                    .onActivate(() -> {
                        hideSettingsPanel();
                        exportSettings();
                    }));
            rows.add(new SettingsSheet.Row("restore", getString(R.string.settings_row_restore))
                    .description(getString(R.string.settings_desc_restore))
                    .onActivate(() -> {
                        hideSettingsPanel();
                        importSettings();
                    }));
            return rows;
        }).icon(R.drawable.ic_cc_backup);
    }

    /** Optional Home-button override (issue #45): a status line, a toggle that
     *  opens the system accessibility screen, and the trade-off notes. Hidden
     *  behind a consent dialog on turn-on (Play requirement). */
    private SettingsSheet.Page settingsHomeButtonPage() {
        return new SettingsSheet.Page("home_button",
                getString(R.string.settings_title_home_button), () -> {
            List<SettingsSheet.Row> rows = new ArrayList<>();
            boolean glassIsHome = glassIsDefaultHome();
            boolean enabled = isHomeButtonServiceEnabled();
            boolean stopped = homeButtonStatus() == HomeOverridePlan.Status.STOPPED;
            rows.add(SettingsSheet.Row.info("home_button_status",
                    getString(R.string.settings_home_button_status, homeButtonStatusLabel())));
            if (glassIsHome) {
                rows.add(SettingsSheet.Row.info("home_button_already",
                        getString(R.string.settings_home_button_already_home)));
            }
            rows.add(new SettingsSheet.Row("home_button_toggle",
                    getString(stopped ? R.string.settings_row_home_button_restart
                            : enabled ? R.string.settings_row_home_button_off
                                      : R.string.settings_row_home_button_on))
                    .description(getString(stopped ? R.string.settings_desc_home_button_restart
                            : enabled ? R.string.settings_desc_home_button_off
                                      : R.string.settings_desc_home_button_on))
                    .onActivate(() -> {
                        hideSettingsPanel();
                        if (enabled) openHomeButtonAccessibilitySettings();
                        else showHomeButtonConsent();
                    }));
            // TCL TVs: without Auto Launch the service stops after updates.
            if (TclAutoLaunch.needsAttention(enabled, TclAutoLaunch.mode(this))) {
                rows.add(new SettingsSheet.Row("tcl_auto_launch",
                        getString(R.string.settings_row_tcl_auto_launch))
                        .description(getString(R.string.settings_desc_tcl_auto_launch))
                        .value(getString(R.string.settings_value_open,
                                getString(R.string.settings_value_off)), SettingsSheet.VALUE_LINK)
                        .onActivate(() -> {
                            hideSettingsPanel();
                            showTclAutoLaunchSteps();
                        }));
            }
            // Hold Home and Quick bar apps moved to Remote.
            if (!glassIsHome) {
                rows.add(SettingsSheet.Row.info("home_button_note_running",
                        getString(R.string.settings_home_button_note_running)));
                rows.add(SettingsSheet.Row.info("home_button_note_wallpaper",
                        getString(R.string.settings_home_button_note_wallpaper)));
            }
            return rows;
        }).icon(R.drawable.ic_cc_home);
    }

    /** True when Glass is the system default Home. Uses the status the settings
     *  panel already refreshed on open; falls back to a fresh inspect. */
    private boolean glassIsDefaultHome() {
        try {
            GoogleTvSetup.Status status = googleTvSetupStatus != null
                    ? googleTvSetupStatus : GoogleTvSetup.inspect(this);
            return getPackageName().equals(status.homePackage);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isHomeButtonServiceEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return HomeOverridePlan.isServiceEnabled(enabled, getPackageName(),
                HomeButtonService.class.getName());
    }

    /** The service is doing real work when it is on AND Glass is not already
     *  the default Home, or something else uses it ({@link #serviceInUse}). */
    private boolean homeButtonActive() {
        return homeButtonStatus() == HomeOverridePlan.Status.ON;
    }

    /** The service runs in this process, so {@link HomeButtonService#isConnected}
     *  tells a switched-on service the system isn't running (Stopped). */
    private HomeOverridePlan.Status homeButtonStatus() {
        return HomeOverridePlan.status(isHomeButtonServiceEnabled(),
                HomeButtonService.isConnected(), glassIsDefaultHome(), holdHomeOn(),
                serviceInUse());
    }

    /** Besides Hold Home, what needs the Home button service with Glass as
     *  the default Home: remote buttons with an action (TCL's app buttons
     *  only reach Glass through it, and Works in any app), the Quick bar
     *  and Sleep, and the Sleep timer on Android 9+. */
    private boolean serviceInUse() {
        return keyMap.size() > 0 || Build.VERSION.SDK_INT >= Build.VERSION_CODES.P;
    }

    /** The Hold Home setting, Quick bar (on, the default) or Android recents. The service
     *  reads the same key from the same prefs file. */
    private boolean holdHomeOn() {
        return prefs.getBoolean(HoldHomePanel.KEY_HOLD_HOME, HoldHomePanel.DEFAULT_HOLD_HOME);
    }

    private void toggleHoldHome() {
        prefs.edit().putBoolean(HoldHomePanel.KEY_HOLD_HOME, !holdHomeOn()).apply();
        HomeButtonService.refreshIfRunning();
        refreshUsage();
        refreshSettingsRows();
    }

    private String homeButtonStatusLabel() {
        switch (homeButtonStatus()) {
            case ON:           return getString(R.string.settings_value_on);
            case STOPPED:      return getString(R.string.home_button_status_stopped);
            case ALREADY_HOME: return getString(R.string.home_button_status_not_needed);
            case OFF:
            default:           return getString(R.string.settings_value_off);
        }
    }

    /** Confirm, then hand off to the system accessibility screen. The consent
     *  dialog carries the disclosure Play requires for a non-tool a11y use. */
    private void showHomeButtonConsent() {
        AlertDialog existing = googleTvSetupDialog;
        if (existing != null && existing.isShowing()) existing.dismiss();
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.home_button_consent_title)
                .setMessage(R.string.home_button_consent_message)
                .setPositiveButton(R.string.home_button_consent_confirm,
                        (ignored, which) -> openHomeButtonAccessibilitySettings())
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        googleTvSetupDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (googleTvSetupDialog == dialog) googleTvSetupDialog = null;
        });
        dialog.setOnShowListener(ignored -> {
            View positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) positive.requestFocus();
        });
        dialog.show();
    }

    /** TCL TVs: say what to do on TCL's Auto Launch Permission page, then
     *  open it. TCL's list shows Glass by its app label. */
    private void showTclAutoLaunchSteps() {
        AlertDialog existing = googleTvSetupDialog;
        if (existing != null && existing.isShowing()) existing.dismiss();
        CharSequence label = getApplicationInfo().loadLabel(getPackageManager());
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.tcl_auto_launch_title)
                .setMessage(getString(R.string.tcl_auto_launch_message, label))
                .setPositiveButton(R.string.home_button_consent_confirm,
                        (ignored, which) -> openTclAutoLaunchSettings())
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        googleTvSetupDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (googleTvSetupDialog == dialog) googleTvSetupDialog = null;
        });
        dialog.setOnShowListener(ignored -> {
            View positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) positive.requestFocus();
        });
        dialog.show();
    }

    private void openTclAutoLaunchSettings() {
        for (Intent intent : TclAutoLaunch.settingsIntents()) {
            try {
                startActivity(intent);
                return;
            } catch (RuntimeException e) {
                // Not on this TCL Guard version: try the next screen.
            }
        }
        showError(getString(R.string.toast_no_tcl_settings));
    }

    /** Open the per-service accessibility screen (API 31+) so the user lands
     *  on the Glass toggle directly; fall back to the general list, also when
     *  the details action only reaches Google TV's placeholder. */
    private void openHomeButtonAccessibilitySettings() {
        String component = new ComponentName(this, HomeButtonService.class).flattenToString();
        Bundle args = new Bundle();
        args.putString(":settings:fragment_args_key", component);
        Intent intent = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(":settings:fragment_args_key", component)
                .putExtra(":settings:show_fragment_args", args);
        if (!startUsable(intent)) openAccessibilitySettings();
    }

    private static int parseCount(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** "Apple TV, Apple TV, 5 more" (the tile's removed line, spoken). */
    private String inputsSpoken(List<AppInfo> inputs) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < inputs.size() && i < 2; i++) {
            if (i > 0) text.append(", ");
            text.append(inputs.get(i).label);
        }
        if (inputs.size() > 2) {
            text.append(", ").append(getResources().getQuantityString(R.plurals.cc_spoken_more,
                    inputs.size() - 2, inputs.size() - 2));
        }
        return text.toString();
    }

    private String durationLabel(int seconds) {
        if (seconds <= 0) return getString(R.string.settings_value_off);
        if (seconds == 90) return getString(R.string.settings_duration_90_seconds);
        if (seconds >= 60 && seconds % 60 == 0) {
            return getResources().getQuantityString(R.plurals.settings_duration_minutes,
                    seconds / 60, seconds / 60);
        }
        return getResources().getQuantityString(R.plurals.settings_duration_seconds, seconds, seconds);
    }

    private String changePictureLabel(int value) {
        if (value == WallpaperModes.EACH_RESTART) return getString(R.string.settings_value_each_restart);
        return getString(R.string.settings_value_every, durationLabel(value));
    }

    private String wallpaperSourceLabel(int source) {
        return getString(source == WallpaperModes.SYSTEM ? R.string.settings_source_system
                : source == WallpaperModes.SLIDESHOW ? R.string.settings_source_slideshow
                : R.string.settings_source_picture);
    }

    private String slideshowFolderLabel() {
        if (slideshowFolderUri == null) return getString(R.string.settings_value_choose);
        String name = prefs.getString(KEY_SLIDESHOW_FOLDER_NAME, null);
        return name != null && !name.isEmpty() ? name : getString(R.string.settings_value_folder_unnamed);
    }

    @SuppressWarnings("deprecation")
    private String appVersionName() {
        try {
            android.content.pm.PackageInfo info = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? getPackageManager().getPackageInfo(getPackageName(),
                            PackageManager.PackageInfoFlags.of(0))
                    : getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return null;
        }
    }

    // ── Settings actions ─────────────────────────────────────────────────

    private int wallpaperSource() {
        return WallpaperModes.source(systemWallpaper, slideshowActive());
    }

    /** Switch the wallpaper between a picture, a slideshow folder and the
     *  system wallpaper. Slideshow without a folder opens the folder list;
     *  the source changes once a folder is picked. */
    private void setWallpaperSource(int target) {
        int current = wallpaperSource();
        if (target == current) return;
        if (target == WallpaperModes.SYSTEM) {
            setSystemWallpaper(true, true);
        } else if (target == WallpaperModes.PICTURE) {
            if (slideshowActive()) {
                rememberedSlideshowChange = WallpaperModes.changeValue(slideshowDurationSec, slideshowRestart);
            }
            stopSlideshowRotation();
            if (systemWallpaper) setSystemWallpaper(false, true);
            else showStoredPicture();
        } else {
            if (slideshowFolderUri == null) {
                pickSlideshowFolder();
                return;
            }
            if (!slideshowActive()) applyChangePicture(rememberedSlideshowChange);
            if (systemWallpaper) {
                setSystemWallpaper(false, true);
            } else {
                kickSlideshowNow();
                restartSlideshowTimer();
            }
        }
        refreshSettingsRows();
    }

    private void setChangePicture(int value) {
        applyChangePicture(value);
        rememberedSlideshowChange = value;
        refreshSettingsRows();
    }

    /** Store a Change picture value: a new picture each restart, or a timer. */
    private void applyChangePicture(int value) {
        boolean restart = value == WallpaperModes.EACH_RESTART;
        int interval = restart ? 0
                : value > 0 && WallpaperModes.isValidInterval(value) ? value : SLIDESHOW_DEFAULT_SEC;
        boolean wasActive = slideshowActive();
        slideshowRestart = restart;
        slideshowDurationSec = interval;
        prefs.edit()
                .putInt(KEY_SLIDESHOW_DURATION, interval)
                .putBoolean(KEY_SLIDESHOW_RESTART, restart)
                .apply();
        if (!wasActive && slideshowActive()) kickSlideshowNow();
        restartSlideshowTimer();
    }

    /** Keep the slideshow folder but stop changing pictures. */
    private void stopSlideshowRotation() {
        slideshowDurationSec = 0;
        slideshowRestart = false;
        prefs.edit()
                .putInt(KEY_SLIDESHOW_DURATION, 0)
                .putBoolean(KEY_SLIDESHOW_RESTART, false)
                .apply();
        uiHandler.removeCallbacks(slideshowTick);
    }

    /** Show the picked wallpaper again, or Android's wallpaper when none was picked. */
    private void showStoredPicture() {
        WallpaperController ctl = wallpaperCtl;
        if (ctl == null || systemWallpaper) return;
        String stored = prefs.getString(KEY_WP_URI, null);
        ctl.resetUserLoadingGuard();
        if (stored != null) ctl.applyFromUri(Uri.parse(stored));
        else ctl.loadSystem();
    }

    private void stepClockMode(int direction) {
        int at = 0;
        for (int i = 0; i < CLOCK_STEP_ORDER.length; i++) {
            if (CLOCK_STEP_ORDER[i] == clockMode) at = i;
        }
        clockMode = CLOCK_STEP_ORDER[Math.floorMod(at + Integer.signum(direction),
                CLOCK_STEP_ORDER.length)];
        showClock = clockMode != CLOCK_OFF;
        applyClockPlacement();
        prefs.edit()
                .putInt(KEY_CLOCK_MODE, clockMode)
                .putBoolean(KEY_SHOW_CLOCK, showClock)
                .apply();
        TextView cv = clockView;
        if (showClock) {
            clockFmt.reset();
            if (cv != null) cv.setVisibility(View.VISIBLE);
            startClock();
            tickClock(System.currentTimeMillis());
        } else {
            stopClock();
            if (cv != null) cv.setVisibility(View.GONE);
        }
        refreshSettingsRows();
    }

    /** Hidden apps in alphabetical order, so the list never shifts under a reorder. */
    private List<AppInfo> hiddenAppsSorted() {
        List<AppInfo> out = new ArrayList<>();
        for (int i = 0, n = appList.size(); i < n; i++) {
            AppInfo app = appList.get(i);
            if (hiddenApps.contains(app.packageName)) out.add(app);
        }
        Collections.sort(out, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label));
        return out;
    }

    /** The round list icon for an app, or null while it loads; it then
     *  arrives through {@link #onIconLoaded}. TV inputs get an input glyph. */
    private Bitmap smallIconFor(AppInfo app) {
        Bitmap icon = iconCache != null ? iconCache.get(app.packageName) : null;
        if (icon != null) return icon;
        if (app.tvInputId != null) return IconRenderer.generateInputGlyphIcon(dp(22), density);
        preWarmIcon(app);
        return null;
    }

    /** A round app icon finished loading; show it if the settings sheet lists that app. */
    private void onIconLoaded(String pkg, Bitmap bmp) {
        SettingsSheet sheet = settingsSheet;
        if (sheet != null) sheet.deliverIcon(pkg, bmp);
    }

    /** OK on a Hidden apps row: close settings and open the app, leaving it
     *  hidden. Holding OK unhides it instead. */
    private void openHiddenApp(AppInfo app) {
        hideSettingsPanel();
        launchApp(app);
    }

    private void unhideFromSettings(AppInfo app) {
        if (!hiddenApps.remove(app.packageName)) return;
        saveHiddenApps();
        // Bring it back at the top of the app grid, so the home row stays as it is.
        repositionUnhiddenIntoDrawer(app);
        hiddenAppsChanged = true;
        refreshSettingsRows();
    }

    /** Rebuild the home row and grid once, after the Hidden apps page closes. */
    private void applyHiddenAppsChanges() {
        if (!hiddenAppsChanged) return;
        hiddenAppsChanged = false;
        applyShelfApps(shelf);
    }

    /** Confirm the elevated package changes before connecting to local ADB. */
    private void showGoogleTvSetupConfirmation(boolean restore) {
        if (googleTvSetupRunning.get()) {
            showToast(getString(R.string.google_tv_setup_connecting));
            return;
        }
        AlertDialog existing = googleTvSetupDialog;
        if (existing != null && existing.isShowing()) existing.dismiss();
        int title = restore ? R.string.google_tv_restore_title : R.string.google_tv_setup_title;
        int message = restore ? R.string.google_tv_restore_message : R.string.google_tv_setup_message;
        int action = restore ? R.string.google_tv_restore_confirm : R.string.google_tv_setup_confirm;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(action, (ignored, which) -> runGoogleTvSetup(restore))
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        googleTvSetupDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (googleTvSetupDialog == dialog) googleTvSetupDialog = null;
        });
        dialog.setOnShowListener(ignored -> {
            View positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) positive.requestFocus();
        });
        dialog.show();
    }

    /** Run the local-ADB handshake and fixed package commands off the UI thread. */
    private void runGoogleTvSetup(boolean restore) {
        if (!googleTvSetupRunning.compareAndSet(false, true)) return;
        showToast(getString(R.string.google_tv_setup_connecting));
        refreshSettingsRows();
        Context appContext = getApplicationContext();
        Thread worker = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            GoogleTvSetup.Result result = restore
                    ? GoogleTvSetup.restore(appContext)
                    : GoogleTvSetup.setup(appContext);
            googleTvSetupRunning.set(false);
            // The default Home just changed (or failed to): the Home button
            // service turns its key filtering off when Glass is now Home, and
            // back on after a restore.
            HomeButtonService.refreshIfRunning();
            uiHandler.post(() -> {
                if (destroyed) return;
                googleTvSetupStatus = result.status;
                refreshSettingsRows();
                showGoogleTvSetupResult(restore, result);
            });
        }, restore ? "GlassLauncher-GoogleTvRestore" : "GlassLauncher-GoogleTvSetup");
        worker.start();
    }

    private void showGoogleTvSetupResult(boolean restore, GoogleTvSetup.Result result) {
        int title = result.success
                ? (restore ? R.string.google_tv_restore_success_title
                           : R.string.google_tv_setup_success_title)
                : (restore ? R.string.google_tv_restore_failed_title
                           : R.string.google_tv_setup_failed_title);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(result.message)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        googleTvSetupDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (googleTvSetupDialog == dialog) googleTvSetupDialog = null;
        });
        dialog.setOnShowListener(ignored -> {
            View ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (ok != null) ok.requestFocus();
        });
        dialog.show();
    }

    private void stepLayoutColumns(int direction) {
        int next = LayoutOptions.stepColumns(layoutColumns, direction);
        if (next == layoutColumns) return;
        layoutColumns = next;
        prefs.edit().putInt(KEY_LAYOUT_COLUMNS, next).apply();
        updateLayoutApplyPending();
        refreshSettingsRows();
    }

    private void stepCardCorner(int direction) {
        int next = LayoutOptions.stepCornerPercent(cardCornerPercent, direction);
        if (next == cardCornerPercent) return;
        cardCornerPercent = next;
        prefs.edit().putInt(KEY_CARD_CORNER_PERCENT, next).apply();
        updateLayoutApplyPending();
        refreshSettingsRows();
    }

    /** Focus outline: one step along Off, White, Cyan, ... Magenta. */
    private void stepFocusOutline(int direction) {
        int position = LayoutOptions.stepFocusOutline(focusBorderEnabled, focusBorderColor, direction);
        focusBorderEnabled = LayoutOptions.focusOutlineEnabled(position);
        focusBorderColor = LayoutOptions.focusOutlineColor(position, focusBorderColor);
        prefs.edit()
                .putBoolean(KEY_FOCUS_BORDER_ENABLED, focusBorderEnabled)
                .putInt(KEY_FOCUS_BORDER_COLOR, focusBorderColor)
                .apply();
        updateLayoutApplyPending();
        refreshSettingsRows();
    }

    private void toggleFavoritesBackground() {
        favoritesBackground = !favoritesBackground;
        prefs.edit().putBoolean(KEY_FAVORITES_BACKGROUND, favoritesBackground).apply();
        updateLayoutApplyPending();
        refreshSettingsRows();
    }

    private void toggleCustomIconBackground() {
        customIconBackground = !customIconBackground;
        prefs.edit().putBoolean(KEY_CUSTOM_ICON_BACKGROUND, customIconBackground).apply();
        updateLayoutApplyPending();
        refreshSettingsRows();
    }

    private void toggleHomeOpensAllApps() {
        homeOpensAllApps = !homeOpensAllApps;
        prefs.edit().putBoolean(KEY_HOME_OPENS_ALL_APPS, homeOpensAllApps).apply();
        refreshSettingsRows();
    }

    /** "Sort all apps": Custom, Recent or Most used. Without Usage access a
     *  usage sort shows the custom order, and OK opens the access screen. */
    private SettingsSheet.Row allAppsSortRow() {
        int sort = allAppsSort;
        boolean needsAccess = AppUsage.sortNeedsUsage(sort) && !UsageAccess.granted(this);
        int value = sort == AppUsage.SORT_RECENT ? R.string.settings_value_recent
                : sort == AppUsage.SORT_MOST_USED ? R.string.settings_value_most_used
                : R.string.settings_value_custom;
        // A single row has no separate favorites, so its text drops "after favorites".
        int desc = needsAccess ? R.string.settings_desc_all_apps_sort_needs_access
                : sort == AppUsage.SORT_RECENT ? (singleRow
                        ? R.string.settings_desc_all_apps_sort_recent_row
                        : R.string.settings_desc_all_apps_sort_recent)
                : sort == AppUsage.SORT_MOST_USED ? (singleRow
                        ? R.string.settings_desc_all_apps_sort_most_used_row
                        : R.string.settings_desc_all_apps_sort_most_used)
                : R.string.settings_desc_all_apps_sort_custom;
        SettingsSheet.Row row = new SettingsSheet.Row("all_apps_sort",
                getString(R.string.settings_row_all_apps_sort))
                .description(getString(desc))
                .value(stepper(getString(value)), SettingsSheet.VALUE_ACCENT)
                .onStep(this::stepAllAppsSort);
        return needsAccess ? row.onActivate(this::openUsageAccessSettings) : row;
    }

    private void stepAllAppsSort(int direction) {
        allAppsSort = AppUsage.stepSort(allAppsSort, direction);
        prefs.edit().putInt(AppUsage.KEY_ALL_APPS_SORT, allAppsSort).apply();
        refreshUsage();
        if (singleRow) {
            // The row behind the sheet follows the setting now, with the last
            // numbers, and again when the fresh read lands.
            boolean sorted = AppUsage.sortNeedsUsage(allAppsSort);
            rowSortChanged = sorted;
            reorderRow(sorted ? usage : null, null);
        }
        refreshSettingsRows();
    }

    /** "Hold-Home apps": Recent (default), Favorites or Most used. Without
     *  Usage access the bar shows favorites, and OK opens the access screen. */
    private SettingsSheet.Row barAppsRow() {
        int source = barApps();
        boolean needsAccess = AppUsage.barNeedsUsage(source) && !UsageAccess.granted(this);
        int value = source == AppUsage.BAR_FAVORITES ? R.string.settings_value_favorites
                : source == AppUsage.BAR_MOST_USED ? R.string.settings_value_most_used
                : R.string.settings_value_recent;
        int desc = needsAccess ? R.string.settings_desc_bar_apps_needs_access
                : source == AppUsage.BAR_FAVORITES ? R.string.settings_desc_bar_apps_favorites
                : source == AppUsage.BAR_MOST_USED ? R.string.settings_desc_bar_apps_most_used
                : R.string.settings_desc_bar_apps_recent;
        SettingsSheet.Row row = new SettingsSheet.Row("bar_apps",
                getString(R.string.settings_row_bar_apps))
                .description(getString(desc))
                .value(stepper(getString(value)), SettingsSheet.VALUE_ACCENT)
                .dimmed(!holdHomeOn() || !HomeButtonService.isConnected())
                .onStep(this::stepBarApps);
        return needsAccess ? row.onActivate(this::openUsageAccessSettings) : row;
    }

    private void stepBarApps(int direction) {
        prefs.edit().putInt(AppUsage.KEY_BAR_APPS, AppUsage.stepBar(barApps(), direction)).apply();
        refreshUsage();
        refreshSettingsRows();
    }

    /** The system Usage access screen, where Glass is listed by name. */
    private void openUsageAccessSettings() {
        hideSettingsPanel();
        try {
            startActivity(UsageAccess.settingsIntent());
        } catch (Exception e) {
            showError(getString(R.string.toast_no_usage_settings));
        }
    }

    /** Navigation only, so it applies at once instead of on sheet close. */
    private void toggleWrapHomeRow() {
        wrapHomeRow = !wrapHomeRow;
        prefs.edit().putBoolean(KEY_WRAP_HOME_ROW, wrapHomeRow).apply();
        refreshSettingsRows();
    }

    private void toggleSingleRow() {
        singleRow = !singleRow;
        prefs.edit().putBoolean(KEY_SINGLE_ROW, singleRow).apply();
        updateLayoutApplyPending();
        refreshSettingsRows();
    }

    private void updateLayoutApplyPending() {
        layoutApplyPending = layoutColumns != appliedLayoutColumns
                || cardCornerPercent != appliedCardCornerPercent
                || focusBorderEnabled != appliedFocusBorderEnabled
                || focusBorderColor != appliedFocusBorderColor
                || favoritesBackground != appliedFavoritesBackground
                || singleRow != appliedSingleRow
                || customIconBackground != appliedCustomIconBackground;
    }

    /** Keys an open overlay must NOT swallow. Volume / mute / power are
     *  device-control concerns the launcher has no business eating; HOME
     *  already delivers via the platform's HOME route (we are HOME) so
     *  letting it through is harmless and consistent. */
    private static boolean isLetThroughKey(int kc) {
        switch (kc) {
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_POWER:
            case KeyEvent.KEYCODE_SLEEP:
            case KeyEvent.KEYCODE_WAKEUP:
            case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                return true;
            default:
                return false;
        }
    }

    /** Re-place a just-unhidden app at the FIRST drawer slot (immediately past
     *  the home segment) instead of leaving it at its old index — which, if
     *  that index fell inside the home row, would push a current favourite out
     *  to the drawer. The home row keeps exactly the apps it shows now; the
     *  returning app joins the top of the drawer.
     *
     *  <p>Positional model (see {@link HomeDrawerModel}): the home row is the
     *  first {@code effectiveHomeCount} visible apps. We remove the app and
     *  re-insert it at the {@link #appList} index whose visible rank equals
     *  {@code hc}, so its new visible rank is exactly the first drawer slot.
     *  When there aren't enough visible apps to fill the home row it simply
     *  lands at the end (still in the home row — unavoidable, and correct).
     *  The new order is persisted; the shelf/drawer rebuild when the
     *  Hidden apps page closes renders it. */
    private void repositionUnhiddenIntoDrawer(AppInfo app) {
        if (app == null) return;
        int hc = effectiveHomeCount(countVisible(appList));   // app is already un-hidden here
        if (!appList.remove(app)) return;
        int seen = 0, insertAt = appList.size();
        for (int i = 0, n = appList.size(); i < n; i++) {
            if (!hiddenApps.contains(appList.get(i).packageName)) {
                if (seen == hc) { insertAt = i; break; }
                seen++;
            }
        }
        appList.add(insertAt, app);
        saveOrder();
    }

    private long customIconSourceVersion(String packageName) {
        CustomIconStore store = customIconStore;
        return store != null ? store.sourceVersion(packageName) : 0L;
    }

    private void preWarmIcon(AppInfo app) {
        String key = app.packageName;
        if (iconCache.get(key) != null || iconInflight.containsKey(key)) return;
        final long sourceVersion = customIconSourceVersion(key);
        // The waiter-list identity is also the load token. A custom-icon
        // change removes this list before scheduling a replacement, so an old
        // completion can never remove or deliver through the newer load.
        List<IconTarget> waiters = new ArrayList<>(2);
        iconInflight.put(key, waiters);
        try {
            iconExecutor.execute(() -> {
                if (destroyed) return;
                Bitmap bmp = null;
                boolean sourceCurrent = false;
                try {
                    bmp = loadIconBlocking(app);
                    sourceCurrent = customIconSourceVersion(key) == sourceVersion;
                    if (sourceCurrent && bmp != null) iconCache.put(key, bmp);
                } catch (OutOfMemoryError | RuntimeException ignored) {}
                if (destroyed) return;
                final Bitmap fb = bmp;
                final boolean publish = sourceCurrent;
                runOnUiThread(() -> {
                    if (destroyed) return;
                    List<IconTarget> pending = iconInflight.get(key);
                    if (pending != waiters) {
                        if (!publish && fb != null && !fb.isRecycled()) fb.recycle();
                        return;
                    }
                    iconInflight.remove(key);
                    if (!publish) {
                        if (fb != null && !fb.isRecycled()) fb.recycle();
                        preWarmIcon(app);
                        return;
                    }
                    if (fb != null) {
                        for (int i = 0, n = pending.size(); i < n; i++) {
                            IconTarget cell = pending.get(i);
                            if (cell.iconTargetVisible() && key.equals(cell.iconTargetPackage()))
                                cell.setIconBitmap(fb);
                        }
                        // Live-update any open chip strips / slot rows showing
                        // this package after the memory cache is current.
                        onIconLoaded(key, fb);
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException e) { iconInflight.remove(key); }
    }

    /**
     * Background-thread icon loader: try the on-disk cache first, then
     * fall through to the PackageManager + IconRenderer pipeline.
     *
     * <p>This is the consolidated path for both {@link #preWarmIcon} and
     * {@link #loadIconAsync}. It runs on the {@code iconExecutor} (NEVER
     * on the UI thread — disk I/O and PM binder calls combined can run
     * 30-50 ms each, which would skip multiple frames if invoked from
     * {@code cell.bind} or similar).
     *
     * <p>Sequence:
     * <ol>
     *   <li>{@link IconDiskCache#tryRead} — synchronous WEBP decode of
     *       the cached file. ~2-5 ms on hit, 0 ms on miss.</li>
     *   <li>If miss: {@link #resolveIconDrawable} (PM binder +
     *       drawable resolve) → {@link IconRenderer#process}
     *       (AdaptiveIcon compositing / circle clip / plate
     *       detection). ~30-50 ms.</li>
     *   <li>On a fresh PM-resolved bitmap, mirror to disk via
     *       {@link IconDiskCache#writeAsync} so the next cold start
     *       hits the disk fast-path.</li>
     * </ol>
     *
     * <p>Returns {@code null} on any failure — callers handle the null
     * (cell stays at placeholder until a future load succeeds).
     */
    private Bitmap loadIconBlocking(AppInfo app) {
        if (app == null) return null;
        IconDiskCache dc = iconDiskCache;
        // Snapshot the current target pixel size up front. {@link #density}
        // is volatile so the read is coherent on every CPU; capturing
        // once also guarantees the disk-read, the IconRenderer.process
        // output dimensions, AND the disk-write key all agree even if
        // density changes mid-call (HDMI swap, multi-window resize) —
        // without the snapshot, an internal {@code dp(ICON_DP)}
        // re-read could produce a B-sized bitmap that we then store
        // under an A-keyed filename, causing a future read at A to
        // return a wrong-sized bitmap. We call
        // {@link IconRenderer#process} directly with the captured size
        // so every leg of this method shares one resolution.
        final int iconPx = dp(ICON_DP);
        CustomIconStore customStore = customIconStore;
        if (customStore != null) {
            Bitmap custom = customStore.read(app.packageName);
            if (custom != null) {
                try {
                    return IconRenderer.processCustomIcon(custom, iconPx);
                } finally {
                    if (!custom.isRecycled()) custom.recycle();
                }
            }
        }
        // The disk cache names files after the package, and a shortcut's
        // identity has slashes in it, so shortcut icons are never cached.
        if (app.shortcutId != null) dc = null;
        if (dc != null) {
            Bitmap fromDisk = dc.tryRead(app.packageName, iconPx);
            if (fromDisk != null) return fromDisk;
        }
        Drawable d = resolveIconDrawable(app);
        Bitmap fresh = (d != null) ? IconRenderer.process(d, iconPx) : null;
        if (fresh != null && dc != null) dc.writeAsync(app.packageName, iconPx, fresh);
        return fresh;
    }

    /**
     * Resolve the launcher icon Drawable for an {@link AppInfo}.
     *
     * <p>Two paths:
     * <ol>
     *   <li>{@code app.ri != null} — the AppInfo came from a fresh
     *       {@link android.content.pm.PackageManager#queryIntentActivities}
     *       call. {@link android.content.pm.ResolveInfo#loadIcon} returns
     *       the activity's launcher drawable directly.</li>
     *   <li>{@code app.ri == null} — the AppInfo was reconstructed from
     *       the on-disk {@link AppListCache} (which cannot serialise
     *       ResolveInfo). Fall back to
     *       {@link android.content.pm.PackageManager#getActivityIcon(android.content.ComponentName)}
     *       which gives the same drawable via the activity's
     *       ComponentName — same binder cost, same result. Throws
     *       {@link android.content.pm.PackageManager.NameNotFoundException}
     *       when the package vanished between the cache write and the
     *       read; the next package broadcast invalidates the cache so
     *       the stale entry doesn't survive long.</li>
     * </ol>
     *
     * <p>Returns {@code null} on any exception — the icon-load callers
     * already handle null from the previous {@code ri.loadIcon} path
     * (placeholder cell stays until a future cache refresh succeeds).
     */
    private Drawable resolveIconDrawable(AppInfo app) {
        return BannerArt.iconDrawable(this, pm, app, density);
    }

    // ── Banner-tile pipeline (v1.5.0) ────────────────────────────────────
    // Mirrors the icon pipeline (preWarmIcon / loadIconAsync) but produces
    // the TV-style banner tiles the home / drawer cells display, into
    // {@link #bannerCache} / {@link #bannerInflight}. Delivers to the same
    // {@link IconTarget} cells (their display bitmap is the banner). Does NOT
    // fire {@link #onIconLoaded} — that hook is for the round chip icons.

    /** Resolve the app's TV banner ({@code android:banner}) drawable, or
     *  {@code null} if it ships none (the common case for phone-style apps —
     *  those fall back to a generated tile). */
    private Drawable resolveBannerDrawable(AppInfo app) {
        return BannerArt.bannerDrawable(pm, app);
    }

    /** Background-thread banner loader: real banner art (cover-fit) when the
     *  app provides one, else a generated tile (icon on a tinted rounded
     *  rect). Always returns a {@code BANNER_W × BANNER_H} bitmap (or null). */
    private Bitmap loadBannerBlocking(AppInfo app) {
        Bitmap tile = BannerArt.render(this, pm, app, customIconStore, customIconBackground,
                tileWpx, bannerHpx, tileCornerPx, density, freeFormTiles);
        FocusGlow.prepareColor(tile);   // here on the worker, not in onDraw
        return tile;
    }

    private void preWarmBanner(AppInfo app) {
        if (bannerCache == null) return;
        String key = app.packageName;
        if (bannerCache.get(key) != null || bannerInflight.containsKey(key)) return;
        final long sourceVersion = customIconSourceVersion(key);
        List<IconTarget> waiters = new ArrayList<>(2);
        bannerInflight.put(key, waiters);
        try {
            iconExecutor.execute(() -> {
                if (destroyed) return;
                Bitmap bmp = null;
                boolean sourceCurrent = false;
                try {
                    bmp = loadBannerBlocking(app);
                    sourceCurrent = customIconSourceVersion(key) == sourceVersion;
                    if (sourceCurrent && bmp != null) bannerCache.put(key, bmp);
                } catch (OutOfMemoryError | RuntimeException ignored) {}
                if (destroyed) return;
                final Bitmap fb = bmp;
                final boolean publish = sourceCurrent;
                runOnUiThread(() -> {
                    if (destroyed) return;
                    List<IconTarget> pending = bannerInflight.get(key);
                    if (pending != waiters) {
                        if (!publish && fb != null && !fb.isRecycled()) fb.recycle();
                        return;
                    }
                    bannerInflight.remove(key);
                    if (!publish) {
                        if (fb != null && !fb.isRecycled()) fb.recycle();
                        preWarmBanner(app);
                        return;
                    }
                    if (fb != null) {
                        for (int i = 0, n = pending.size(); i < n; i++) {
                            IconTarget cell = pending.get(i);
                            if (cell.iconTargetVisible() && key.equals(cell.iconTargetPackage()))
                                cell.setIconBitmap(fb);
                        }
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException e) { bannerInflight.remove(key); }
    }

    private void loadBannerAsync(AppInfo app, IconTarget target) {
        if (bannerCache == null) return;
        String key = app.packageName;
        Bitmap cached = bannerCache.get(key);
        if (cached != null) { target.setIconBitmap(cached); return; }
        List<IconTarget> waiters = bannerInflight.get(key);
        if (waiters != null) {
            if (!waiters.contains(target)) waiters.add(target);
            return;
        }
        final long sourceVersion = customIconSourceVersion(key);
        waiters = new ArrayList<>(2); waiters.add(target);
        bannerInflight.put(key, waiters);
        final List<IconTarget> fw = waiters;
        try {
            iconExecutor.execute(() -> {
                if (destroyed) return;
                Bitmap bmp = null;
                boolean sourceCurrent = false;
                try {
                    bmp = loadBannerBlocking(app);
                    sourceCurrent = customIconSourceVersion(key) == sourceVersion;
                    if (sourceCurrent && bmp != null) bannerCache.put(key, bmp);
                } catch (OutOfMemoryError | RuntimeException ignored) {}
                if (destroyed) return;
                final Bitmap fb = bmp;
                final boolean publish = sourceCurrent;
                runOnUiThread(() -> {
                    if (destroyed) return;
                    List<IconTarget> pending = bannerInflight.get(key);
                    if (pending != fw) {
                        if (!publish && fb != null && !fb.isRecycled()) fb.recycle();
                        return;
                    }
                    bannerInflight.remove(key);
                    if (!publish) {
                        if (fb != null && !fb.isRecycled()) fb.recycle();
                        for (IconTarget cell : fw) {
                            if (cell.iconTargetVisible() && key.equals(cell.iconTargetPackage()))
                                loadBannerAsync(app, cell);
                        }
                        return;
                    }
                    if (fb == null) return;
                    for (IconTarget cell : fw) {
                        if (cell.iconTargetVisible() && key.equals(cell.iconTargetPackage()))
                            cell.setIconBitmap(fb);
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException e) { bannerInflight.remove(key); }
    }

    /** Root-relative center of a shelf or drawer cell's rendered artwork. */
    private float cellIconCenterYInRoot(View cell) {
        FrameLayout r = root;
        if (cell == null || r == null || !cell.isAttachedToWindow()
                || cell.getWidth() == 0) {
            return Float.NaN;
        }
        cell.getLocationOnScreen(ringCellLoc);
        if (!rootLocCached) {
            r.getLocationOnScreen(ringRootLoc);
            rootLocCached = true;
        }
        float iconCenterY = cachedIcyOffset;
        if (cell instanceof RecyclingShelfView.CellView) {
            iconCenterY = ((RecyclingShelfView.CellView) cell).icyOffset;
        } else if (cell instanceof AppDrawer.DrawerCell) {
            // H2B: every drawer tile, favorites included, is top-aligned.
            iconCenterY = ((AppDrawer.DrawerCell) cell).icyOffset;
        }
        return ringCellLoc[1] - ringRootLoc[1] + iconCenterY * cell.getScaleY();
    }

    private void positionRing(View cell) {
        RingView rv = ringView; FrameLayout r = root;
        if (rv == null || r == null || !cell.isAttachedToWindow()) return;
        if (cell.getWidth() == 0) return;
        float cy = cellIconCenterYInRoot(cell);
        if (!Float.isFinite(cy)) return;
        // Cells animate to scaleX/Y = FOCUS_SCALE on focus around the centre
        // pivot. getLocationOnScreen returns the post-transform VISUAL
        // top-left, which already includes the scale-induced offset.
        float sx = cell.getScaleX();
        float sy = cell.getScaleY();
        float cx = (ringCellLoc[0] - ringRootLoc[0]) + cell.getWidth() * sx / 2f;
        // Keep the ring's own scale in lockstep with the cell so its radius
        // hugs the focused icon — a fixed-size ring sat INSIDE the focused
        // icon by ~2.5dp, which read as misalignment.
        rv.setScaleX(sx);
        rv.setScaleY(sy);
        rv.setX(cx - ringLayoutW / 2f); rv.setY(cy - ringLayoutH / 2f);
        if (rv.getVisibility() != View.VISIBLE) rv.setVisibility(View.VISIBLE);
        // No invalidate() — setX/setY/setScale already mark the view dirty.
    }

    /** Synchronously repositions the ring over the drag-target cell.
     *  Must be called AFTER layout/scroll changes have been applied. */
    private void updateRingAfterMove() {
        RecyclingShelfView s = shelf;
        if (s == null || !s.reorderMode) return;
        RecyclingShelfView.CellView cv = s.attached.get(s.dragIndex);
        if (cv != null && cv.isAttachedToWindow() && cv.getWidth() > 0) positionRing(cv);
    }

    private void startClock() {
        // Re-detect system 12/24-hour preference on every resume.  The user
        // may have changed Settings → Date & time while away; we pick up the
        // new value here without requiring a ContentObserver.
        boolean detected = DateFormat.is24HourFormat(this);
        if (detected != is24Hour) {
            is24Hour = detected;
            clockFmt.reset(); // force repaint with new hour format
        }
        // Audit F4: a zone change is made in TV settings, which pauses Glass,
        // so timeReceiver (off while paused) misses it. Pick it up here.
        java.util.TimeZone zone = java.util.TimeZone.getDefault();
        if (clockFmt.zoneDiffers(zone)) {
            clockFmt.setTimeZone(zone);
            clockFmt.reset();
        }
        if (!showClock) {
            // Toggle is off: ensure the pill is hidden and no tick is
            // scheduled. tickClock would short-circuit anyway, but dropping
            // the postDelayed entirely means zero CPU per minute on installs
            // that opt out of the clock — the configured "0 cost when off"
            // contract from the v1.3.0 design discussion.
            clockRunning = false;
            uiHandler.removeCallbacks(clockTick);
            TextView cv = clockView;
            if (cv != null) cv.setVisibility(View.GONE);
            return;
        }
        TextView cv = clockView;
        if (cv != null) cv.setVisibility(View.VISIBLE);
        if (!clockRunning) {
            clockRunning = true;
            // Fresh start — reset the minute tracker so the very first paint
            // uses the no-fade cold-render path (no spurious pulse on entry).
            clockFmt.reset();
            long now = System.currentTimeMillis();
            tickClock(now);
            uiHandler.postDelayed(clockTick, ClockFormatter.nextMinuteDelay(now));
        }
    }

    private void stopClock() { clockRunning = false; uiHandler.removeCallbacks(clockTick); }

    // ── Per-app custom icons (SAF picker, private normalized source) ──────

    /** Open the system image picker for an app or TV input. */
    @SuppressWarnings("deprecation")
    private boolean openCustomIconPicker(AppInfo app) {
        if (app == null) return false;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        pendingCustomIconPackage = app.packageName;
        pendingCustomIconLabel = app.label;
        try {
            startActivityForResult(intent, REQ_PICK_ICON);
            return true;
        } catch (Exception ignored) {
            pendingCustomIconPackage = null;
            pendingCustomIconLabel = null;
            showError(getString(R.string.toast_no_file_picker));
            return false;
        }
    }

    /** Decode and copy a selected icon on the existing icon worker pool. */
    private void saveCustomIcon(Uri uri, String packageName, String label) {
        CustomIconStore store = customIconStore;
        ThreadPoolExecutor executor = iconExecutor;
        if (store == null || executor == null || uri == null || packageName == null) {
            showError(getString(R.string.toast_custom_icon_failed));
            return;
        }
        try {
            executor.execute(() -> {
                boolean saved = store.save(getContentResolver(), uri, packageName);
                if (destroyed) return;
                runOnUiThread(() -> {
                    if (destroyed) return;
                    AppInfo current = findAppByPackage(packageName);
                    if (saved && isArtworkTargetPresent(packageName)) {
                        if (current != null) refreshAppArtwork(current);
                        else loadApps();
                        showToast(getString(R.string.toast_custom_icon_set,
                                label != null ? label : packageName));
                    } else {
                        // The app may have been removed while its picker was open.
                        // Do not retain an unreachable custom image in that case.
                        if (saved) store.delete(packageName);
                        showError(getString(R.string.toast_custom_icon_failed));
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            showError(getString(R.string.toast_custom_icon_failed));
        }
    }

    /** Remove an override and repaint the selected app or input with default artwork. */
    private void resetCustomIcon(AppInfo app) {
        if (app == null) return;
        CustomIconStore store = customIconStore;
        ThreadPoolExecutor executor = iconExecutor;
        if (store == null || executor == null) {
            showError(getString(R.string.toast_custom_icon_failed));
            return;
        }
        try {
            executor.execute(() -> {
                boolean deleted = store.delete(app.packageName);
                if (destroyed) return;
                runOnUiThread(() -> {
                    if (destroyed) return;
                    AppInfo current = findAppByPackage(app.packageName);
                    if (deleted) {
                        if (isArtworkTargetPresent(app.packageName)) {
                            if (current != null) refreshAppArtwork(current);
                            else loadApps();
                        }
                        showToast(getString(R.string.toast_custom_icon_reset));
                    } else {
                        showError(getString(R.string.toast_custom_icon_failed));
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            showError(getString(R.string.toast_custom_icon_failed));
        }
    }

    /** Evict both artwork shapes and repaint only cells bound to this identity. */
    private void refreshAppArtwork(AppInfo app) {
        if (app == null) return;
        String identity = app.packageName;
        if (iconCache != null) iconCache.remove(identity);
        if (bannerCache != null) bannerCache.remove(identity);
        iconInflight.remove(identity);
        bannerInflight.remove(identity);
        RecyclingShelfView currentShelf = shelf;
        if (currentShelf != null) currentShelf.refreshBanner(identity);
        AppDrawer currentDrawer = drawer;
        if (currentDrawer != null) currentDrawer.refreshBanner(identity);
        preWarmIcon(app);
    }

    private void showRenameDialog(AppInfo app, boolean fromDrawer, int focusHint) {
        if (app == null) return;
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setSelectAllOnFocus(true);
        input.setHint(R.string.rename_hint);
        input.setContentDescription(getString(R.string.rename_hint));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setFilters(new InputFilter[] {
                new InputFilter.LengthFilter(CustomNameStore.MAX_NAME_CODE_POINTS * 2)
        });
        input.setText(app.label);
        input.selectAll();

        FrameLayout inputContainer = new FrameLayout(this);
        inputContainer.setPadding(dp(24), dp(8), dp(24), 0);
        inputContainer.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.rename_title, app.label))
                .setView(inputContainer)
                .setPositiveButton(R.string.rename_save, (dialog, which) ->
                        applyCustomNameOverride(app, input.getText().toString()))
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> { });
        if (customNames.containsKey(app.packageName)) {
            builder.setNeutralButton(R.string.rename_reset, (dialog, which) ->
                    applyCustomNameOverride(app, null));
        }
        AlertDialog dialog = builder.create();
        renameDialog = dialog;
        renameInput = input;
        input.setOnEditorActionListener((view, actionId, event) -> {
            boolean isDone = actionId == EditorInfo.IME_ACTION_DONE;
            boolean isEnter = event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_UP;
            if (!isDone && !isEnter) return false;
            hideRenameKeyboard(dialog, input);
            return true;
        });
        dialog.setOnDismissListener(ignored -> {
            if (renameDialog == dialog) {
                renameDialog = null;
                renameInput = null;
            }
            if (!destroyed) {
                restoreCustomizationFocus(fromDrawer, app.packageName, focusHint);
            }
        });
        dialog.setOnShowListener(ignored -> {
            View save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            View cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
            View reset = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (save != null) {
                save.setFocusable(true);
                save.setFocusableInTouchMode(true);
            }
            if (cancel != null) {
                cancel.setFocusable(true);
                cancel.setFocusableInTouchMode(true);
            }
            if (reset != null) {
                reset.setFocusable(true);
                reset.setFocusableInTouchMode(true);
            }
            input.requestFocus();
            Window window = dialog.getWindow();
            if (window != null) {
                window.setSoftInputMode(
                        android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dialog.show();
    }

    /** Hide the IME after Done/Enter and return D-pad focus to the dialog actions. */
    private void hideRenameKeyboard(AlertDialog dialog, EditText input) {
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        InputMethodManager keyboard =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) {
            keyboard.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
        input.clearFocus();
        View save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (save != null) {
            save.setFocusableInTouchMode(true);
            save.post(save::requestFocus);
        }
    }

    private void applyCustomNameOverride(AppInfo app, String requestedName) {
        if (app == null) return;
        String name = CustomNameStore.sanitize(requestedName);
        if (name != null && name.equals(app.sourceLabel)) name = null;
        String previous = customNames.get(app.packageName);
        boolean unchanged = previous == null ? name == null : previous.equals(name);
        if (!unchanged) {
            if (name == null) customNames.remove(app.packageName);
            else customNames.put(app.packageName, name);
            saveCustomNames();
            app.setCustomLabel(name);

            RecyclingShelfView currentShelf = shelf;
            if (currentShelf != null) currentShelf.refreshLabel(app.packageName);
            AppDrawer currentDrawer = drawer;
            if (currentDrawer != null) currentDrawer.refreshLabel(app.packageName);
            // The fallback TV-input tile draws its label inside the bitmap,
            // so a rename must rebuild that tile as well as the text below it.
            if (app.tvInputId != null) refreshAppArtwork(app);
            refreshSettingsRows();
        }
        showToast(getString(name == null
                ? R.string.toast_name_reset : R.string.toast_name_set,
                app.label));
    }

    private void restoreCustomizationFocus(boolean fromDrawer, String identity, int fallback) {
        AppDrawer currentDrawer = drawer;
        if (fromDrawer && currentDrawer != null
                && currentDrawer.getVisibility() == View.VISIBLE) {
            // Look the app up where it is shown: a usage sort reorders the
            // grid, so its place in the custom order is a different card.
            int target = shownIndexOf(currentDrawer.displayed, identity, fallback);
            currentDrawer.post(() -> {
                if (currentDrawer.getVisibility() == View.VISIBLE) {
                    currentDrawer.requestFocusOnIndex(target, true);
                }
            });
            return;
        }
        RecyclingShelfView currentShelf = shelf;
        if (currentShelf != null && currentShelf.getVisibility() == View.VISIBLE) {
            int homeTarget = Math.min(shownIndexOf(currentShelf.displayed, identity, fallback),
                    currentShelf.lastIndex());
            currentShelf.post(() -> currentShelf.requestFocusOnIndex(homeTarget, true));
        }
    }

    private static int shownIndexOf(List<AppInfo> shown, String identity, int fallback) {
        int i = indexOfApp(shown, identity);
        if (i >= 0) return i;
        return Math.max(0, Math.min(fallback, Math.max(0, shown.size() - 1)));
    }

    private boolean isArtworkTargetPresent(String identity) {
        if (AppInfo.isTvInputIdentity(identity) || AppInfo.isShortcutIdentity(identity)) {
            return findAppByPackage(identity) != null;
        }
        return isPackageInstalled(identity);
    }

    /** PackageManager is authoritative when the in-memory app list is rebuilding. */
    @SuppressWarnings("deprecation")
    private boolean isPackageInstalled(String packageName) {
        if (packageName == null || pm == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName,
                        PackageManager.ApplicationInfoFlags.of(
                                PackageManager.MATCH_DISABLED_COMPONENTS));
            } else {
                pm.getApplicationInfo(packageName, PackageManager.MATCH_DISABLED_COMPONENTS);
            }
            return true;
        } catch (PackageManager.NameNotFoundException ignored) {
            return false;
        } catch (RuntimeException ignored) {
            // A binder or ROM failure is not proof of uninstall. Retain user
            // data and let the next app-list reconcile settle visibility.
            return true;
        }
    }

    // Wallpaper subsystem — the entire bitmap-loading / cross-fade / decode
    // state machine lives in {@link WallpaperController}. The controller is
    // built in {@link #buildLayout()} after the two stacked ImageViews are
    // attached, and torn down in {@link #onDestroy()}. Activity now only
    // forwards the four lifecycle / interaction calls below.

    private void loadWallpaper() {
        if (wallpaperCtl != null && !systemWallpaper) wallpaperCtl.loadStored();
    }

    private void loadSystemWallpaper() {
        if (wallpaperCtl != null) wallpaperCtl.loadSystem();
    }

    private void applyWallpaperFromUri(Uri uri) {
        if (wallpaperCtl != null) wallpaperCtl.applyFromUri(uri);
    }

    @SuppressWarnings("deprecation")
    private void openStoragePicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("image/*"); i.addCategory(Intent.CATEGORY_OPENABLE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(i, REQ_PICK_WP); }
        catch (Exception e) { showError(getString(R.string.toast_no_file_picker)); }
    }

    // ── Settings backup / restore (SAF, dependency-free) ─────────────────

    /** Launch the system "create document" UI to save the settings backup. */
    @SuppressWarnings("deprecation")
    private void exportSettings() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/zip");
        i.putExtra(Intent.EXTRA_TITLE, BACKUP_FILENAME);
        try { startActivityForResult(i, REQ_BACKUP_EXPORT); }
        catch (Exception e) { showError(getString(R.string.toast_no_file_picker)); }
    }

    /** Launch the system "open document" UI to pick a backup file to restore.
     *  Accepts any type, so older .txt backups stay selectable; the content is
     *  validated by its header, not its MIME. */
    @SuppressWarnings("deprecation")
    private void importSettings() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try { startActivityForResult(i, REQ_BACKUP_IMPORT); }
        catch (Exception e) { showError(getString(R.string.toast_no_file_picker)); }
    }

    /** Write the settings and every custom icon to the chosen document URI. The
     *  state is captured here; the file I/O runs on a one-shot thread so a slow
     *  document provider can't stall the UI. */
    private void writeBackup(Uri uri) {
        int hc = (homeCount >= 0) ? homeCount : prefs.getInt(KEY_HOME_COUNT, -1);
        String text = SettingsBackup.serialize(
                prefs.getString(KEY_APP_ORDER, ""),
                hc,
                prefs.getString(KEY_KEYMAP, ""),
                prefs.getString(KEY_HIDDEN, ""),
                clockMode,
                layoutColumns,
                cardCornerPercent,
                focusBorderEnabled,
                focusBorderColor,
                favoritesBackground,
                singleRow,
                wrapHomeRow,
                customIconBackground,
                homeOpensAllApps,
                allAppsSort,
                prefs.getString(KEY_CUSTOM_NAMES, ""),
                holdHomeOn(),
                barApps(),
                shortcutsAnyAppOn());
        List<String> identities = new ArrayList<>(appList.size());
        for (int i = 0, n = appList.size(); i < n; i++) identities.add(appList.get(i).packageName);
        CustomIconStore store = customIconStore;
        BackupArchive.IconBytes icons = store != null ? store::readEncoded : identity -> null;
        android.content.ContentResolver resolver = getContentResolver();
        try {
            new Thread(() -> {
                boolean saved;
                try (java.io.OutputStream os = resolver.openOutputStream(uri, "w")) {
                    if (os == null) {
                        saved = false;
                    } else {
                        BackupArchive.write(os, text, identities, icons);
                        saved = true;
                    }
                } catch (Exception | OutOfMemoryError e) {
                    saved = false;
                }
                final boolean ok = saved;
                uiHandler.post(() -> {
                    if (destroyed) return;
                    showMessage(getString(ok ? R.string.toast_backup_saved
                                             : R.string.toast_backup_failed), !ok);
                });
            }, "settings-backup").start();
        } catch (Exception e) {
            showError(getString(R.string.toast_backup_failed));
        }
    }

    /** Read a zip or an older text backup on a one-shot thread and store the
     *  icons it carries, then apply the settings on the UI thread. A file whose
     *  settings don't parse changes nothing, icons included. */
    private void readBackup(Uri uri) {
        CustomIconStore store = customIconStore;
        android.content.ContentResolver resolver = getContentResolver();
        try {
            new Thread(() -> {
                BackupArchive.Contents contents = null;
                boolean readFailed = false;
                try (java.io.InputStream is = resolver.openInputStream(uri)) {
                    if (is == null) readFailed = true;
                    else contents = BackupArchive.readAny(is);
                } catch (Exception | OutOfMemoryError e) {
                    readFailed = true;
                }
                SettingsBackup.Parsed parsed =
                        contents != null ? SettingsBackup.parse(contents.settings) : null;
                List<String> restoredIcons = new ArrayList<>();
                if (parsed != null && store != null) {
                    for (BackupArchive.Icon icon : contents.icons) {
                        if (store.save(icon.data, icon.identity)) restoredIcons.add(icon.identity);
                    }
                }
                final boolean failed = readFailed;
                uiHandler.post(() -> {
                    if (destroyed) return;
                    if (failed) { showError(getString(R.string.toast_restore_failed)); return; }
                    if (parsed == null) { showError(getString(R.string.toast_restore_invalid)); return; }
                    for (int i = 0, n = restoredIcons.size(); i < n; i++) {
                        AppInfo app = findAppByPackage(restoredIcons.get(i));
                        if (app != null) refreshAppArtwork(app);
                    }
                    applyBackup(parsed);
                });
            }, "settings-restore").start();
        } catch (Exception e) {
            showError(getString(R.string.toast_restore_failed));
        }
    }

    /** Apply a validated backup: write the prefs in one commit, then reload
     *  the in-memory state and re-render the shelf / drawer / clock. Atomic in
     *  the sense that a malformed file never reaches here (parse rejected it),
     *  and package names not installed on this device are silently skipped by
     *  the existing order / hidden / keymap parsers. */
    private void applyBackup(SettingsBackup.Parsed p) {
        android.content.SharedPreferences.Editor ed = prefs.edit();
        if (p.has(SettingsBackup.K_APP_ORDER)) ed.putString(KEY_APP_ORDER, p.str(SettingsBackup.K_APP_ORDER));
        if (p.has(SettingsBackup.K_KEY_MAP))   ed.putString(KEY_KEYMAP,    p.str(SettingsBackup.K_KEY_MAP));
        if (p.has(SettingsBackup.K_HIDDEN))      ed.putString(KEY_HIDDEN, p.str(SettingsBackup.K_HIDDEN));
        if (p.has(SettingsBackup.K_CUSTOM_NAMES)) {
            ed.putString(KEY_CUSTOM_NAMES, p.str(SettingsBackup.K_CUSTOM_NAMES));
        }
        int hc = p.intVal(SettingsBackup.K_HOME_COUNT, -1);
        if (hc >= 1) ed.putInt(KEY_HOME_COUNT, hc);
        int cm = p.intVal(SettingsBackup.K_CLOCK_MODE, -1);
        boolean applyClock = (cm >= CLOCK_FULL && cm <= CLOCK_STATUS);
        if (applyClock) {
            ed.putInt(KEY_CLOCK_MODE, cm);
            ed.putBoolean(KEY_SHOW_CLOCK, cm != CLOCK_OFF);   // keep legacy key in sync
        }
        int restoredColumns = LayoutOptions.sanitizeColumns(p.intVal(
                SettingsBackup.K_LAYOUT_COLUMNS, layoutColumns));
        int restoredCorner = LayoutOptions.sanitizeCornerPercent(p.intVal(
                SettingsBackup.K_CARD_CORNER_PERCENT, cardCornerPercent));
        boolean restoredFocusBorder = p.intVal(SettingsBackup.K_FOCUS_BORDER_ENABLED,
                focusBorderEnabled ? 1 : 0) != 0;
        int restoredFocusColor = LayoutOptions.sanitizeFocusColor(p.intVal(
                SettingsBackup.K_FOCUS_BORDER_COLOR, focusBorderColor));
        boolean restoredFavoritesBackground = p.intVal(SettingsBackup.K_FAVORITES_BACKGROUND,
                favoritesBackground ? 1 : 0) != 0;
        boolean restoredSingleRow = p.intVal(SettingsBackup.K_SINGLE_ROW,
                singleRow ? 1 : 0) != 0;
        boolean restoredCustomIconBackground = p.intVal(SettingsBackup.K_CUSTOM_ICON_BACKGROUND,
                customIconBackground ? 1 : 0) != 0;
        boolean applyLayout = (p.has(SettingsBackup.K_LAYOUT_COLUMNS)
                || p.has(SettingsBackup.K_CARD_CORNER_PERCENT)
                || p.has(SettingsBackup.K_FOCUS_BORDER_ENABLED)
                || p.has(SettingsBackup.K_FOCUS_BORDER_COLOR)
                || p.has(SettingsBackup.K_FAVORITES_BACKGROUND)
                || p.has(SettingsBackup.K_SINGLE_ROW)
                || p.has(SettingsBackup.K_CUSTOM_ICON_BACKGROUND))
                && (restoredColumns != appliedLayoutColumns
                || restoredCorner != appliedCardCornerPercent
                || restoredFocusBorder != appliedFocusBorderEnabled
                || restoredFocusColor != appliedFocusBorderColor
                || restoredFavoritesBackground != appliedFavoritesBackground
                || restoredSingleRow != appliedSingleRow
                || restoredCustomIconBackground != appliedCustomIconBackground);
        if (p.has(SettingsBackup.K_LAYOUT_COLUMNS)) {
            ed.putInt(KEY_LAYOUT_COLUMNS, restoredColumns);
        }
        if (p.has(SettingsBackup.K_CARD_CORNER_PERCENT)) {
            ed.putInt(KEY_CARD_CORNER_PERCENT, restoredCorner);
        }
        if (p.has(SettingsBackup.K_FOCUS_BORDER_ENABLED)) {
            ed.putBoolean(KEY_FOCUS_BORDER_ENABLED, restoredFocusBorder);
        }
        if (p.has(SettingsBackup.K_FOCUS_BORDER_COLOR)) {
            ed.putInt(KEY_FOCUS_BORDER_COLOR, restoredFocusColor);
        }
        if (p.has(SettingsBackup.K_FAVORITES_BACKGROUND)) {
            ed.putBoolean(KEY_FAVORITES_BACKGROUND, restoredFavoritesBackground);
        }
        if (p.has(SettingsBackup.K_SINGLE_ROW)) {
            ed.putBoolean(KEY_SINGLE_ROW, restoredSingleRow);
        }
        if (p.has(SettingsBackup.K_CUSTOM_ICON_BACKGROUND)) {
            customIconBackground = restoredCustomIconBackground;
            ed.putBoolean(KEY_CUSTOM_ICON_BACKGROUND, restoredCustomIconBackground);
        }
        if (p.has(SettingsBackup.K_HOME_OPENS_ALL_APPS)) {
            homeOpensAllApps = p.intVal(SettingsBackup.K_HOME_OPENS_ALL_APPS,
                    homeOpensAllApps ? 1 : 0) != 0;
            ed.putBoolean(KEY_HOME_OPENS_ALL_APPS, homeOpensAllApps);
        }
        if (p.has(SettingsBackup.K_ALL_APPS_SORT)) {
            allAppsSort = AppUsage.sanitizeSort(
                    p.intVal(SettingsBackup.K_ALL_APPS_SORT, allAppsSort));
            ed.putInt(AppUsage.KEY_ALL_APPS_SORT, allAppsSort);
        }
        if (p.has(SettingsBackup.K_WRAP_HOME_ROW)) {
            wrapHomeRow = p.intVal(SettingsBackup.K_WRAP_HOME_ROW, wrapHomeRow ? 1 : 0) != 0;
            ed.putBoolean(KEY_WRAP_HOME_ROW, wrapHomeRow);
        }
        if (p.has(SettingsBackup.K_HOLD_HOME)) {
            ed.putBoolean(HoldHomePanel.KEY_HOLD_HOME, p.intVal(SettingsBackup.K_HOLD_HOME,
                    holdHomeOn() ? 1 : 0) != 0);
        }
        if (p.has(SettingsBackup.K_BAR_APPS)) {
            ed.putInt(AppUsage.KEY_BAR_APPS, AppUsage.sanitizeBar(
                    p.intVal(SettingsBackup.K_BAR_APPS, barApps())));
        }
        if (p.has(SettingsBackup.K_SHORTCUTS_ANY_APP)) {
            ed.putBoolean(KEY_SHORTCUTS_ANY_APP, p.intVal(SettingsBackup.K_SHORTCUTS_ANY_APP,
                    shortcutsAnyAppOn() ? 1 : 0) != 0);
        }
        ed.apply();
        if (p.has(SettingsBackup.K_SINGLE_ROW)) singleRow = restoredSingleRow;
        if (p.has(SettingsBackup.K_LAYOUT_COLUMNS)) layoutColumns = restoredColumns;
        if (p.has(SettingsBackup.K_CARD_CORNER_PERCENT)) cardCornerPercent = restoredCorner;
        if (p.has(SettingsBackup.K_FOCUS_BORDER_ENABLED)) {
            focusBorderEnabled = restoredFocusBorder;
        }
        if (p.has(SettingsBackup.K_FOCUS_BORDER_COLOR)) focusBorderColor = restoredFocusColor;
        if (p.has(SettingsBackup.K_FAVORITES_BACKGROUND)) {
            favoritesBackground = restoredFavoritesBackground;
        }

        // Reload in-memory state from the freshly-written prefs.
        loadKeyMap();
        loadHiddenApps();
        loadCustomNames();
        applyCustomNames(appList);
        for (int i = 0, n = appList.size(); i < n; i++) {
            AppInfo app = appList.get(i);
            if (app.tvInputId == null) continue;
            if (bannerCache != null) bannerCache.remove(app.packageName);
            bannerInflight.remove(app.packageName);
        }
        homeCount = (hc >= 1) ? hc : -1;   // -1 lets resolveHomeCount re-read / clamp

        // Re-order the live app list by the restored order and rebuild both
        // surfaces. applyStoredOrder leaves apps the backup didn't mention at
        // the end (alphabetical); packages in the backup not installed here are
        // simply never matched. appByPackage is order-independent — no rebuild.
        applyStoredOrder(appList);
        RecyclingShelfView s = shelf;
        if (s != null) {
            resolveHomeCount(countVisible(appList));
            applyShelfApps(s);
        }
        // Converge the on-disk order cache with the restored order.
        saveOrder();
        // A restored usage sort needs data for the next grid open, and the
        // single row takes the read when it lands. Hold Home and Quick bar
        // apps can need it too.
        if (singleRow && AppUsage.sortNeedsUsage(allAppsSort)) rowSortChanged = true;
        refreshUsage();
        // The Home button service reads the key map, Hold Home and Works in
        // any app from prefs only when asked.
        HomeButtonService.refreshIfRunning();

        if (applyClock) {
            clockMode = cm;
            showClock = (cm != CLOCK_OFF);
            applyClockPlacement();
            if (showClock) {
                clockFmt.reset();
                TextView cv = clockView; if (cv != null) cv.setVisibility(View.VISIBLE);
                startClock();
                tickClock(System.currentTimeMillis());
            } else {
                stopClock();
                TextView cv = clockView; if (cv != null) cv.setVisibility(View.GONE);
            }
        }
        int buttons = assignedRemoteButtons().size();
        showToast(buttons > 0
                ? getResources().getQuantityString(R.plurals.toast_restore_done_buttons, buttons, buttons)
                : getString(R.string.toast_restore_done));
        if (applyLayout && !destroyed) recreate();
    }

    // ── Wallpaper slideshow engine ───────────────────────────────────────

    /** Load persisted slideshow state into the in-memory fields. Called once
     *  from {@link #initCaches}. */
    private void loadSlideshowPrefs() {
        slideshowFolderUri   = prefs.getString(KEY_SLIDESHOW_FOLDER, null);
        slideshowDurationSec = prefs.getInt(KEY_SLIDESHOW_DURATION, 0);
        slideshowRestart     = prefs.getBoolean(KEY_SLIDESHOW_RESTART, false);
        systemWallpaper      = prefs.getBoolean(KEY_SYSTEM_WALLPAPER, false);
        slideshowIndex       = Math.max(0, prefs.getInt(KEY_SLIDESHOW_INDEX, 0));
        if (prefs.contains(KEY_SLIDESHOW_SEED)) {
            slideshowSeed = prefs.getLong(KEY_SLIDESHOW_SEED, 0L);
        } else {
            slideshowSeed = new java.util.Random().nextLong();
            prefs.edit().putLong(KEY_SLIDESHOW_SEED, slideshowSeed).apply();
        }
        // Sanitise an out-of-range stored duration to Off.
        if (!WallpaperModes.isValidInterval(slideshowDurationSec)) slideshowDurationSec = 0;
        // Idle-hide timeout.
        idleHideSec = prefs.getInt(KEY_IDLE_HIDE, 0);
        boolean legalIdle = false;
        for (int s : IDLE_HIDE_STEPS_SEC) if (s == idleHideSec) { legalIdle = true; break; }
        if (!legalIdle) idleHideSec = 0;
    }

    /** {@code true} when the slideshow controls the wallpaper: a folder is set
     *  and at least one rotation trigger (timer or each-restart) is on. */
    private boolean slideshowActive() {
        return slideshowFolderUri != null && (slideshowDurationSec > 0 || slideshowRestart);
    }

    /** Whether the media-read permission needed to browse image folders is
     *  granted: READ_EXTERNAL_STORAGE on API 26–32, READ_MEDIA_IMAGES on 33+.
     *  A folder slideshow needs the whole library, so Android 14's partial
     *  "selected photos" grant does not count. */
    private boolean hasMediaReadPermission() {
        String p = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                ? android.Manifest.permission.READ_MEDIA_IMAGES
                : android.Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** Open the slideshow folder picker: a custom, TV-native list of image
     *  folders from MediaStore (no SAF folder picker, which Google TV lacks).
     *  Requests the media-read permission first if needed. */
    private void pickSlideshowFolder() {
        if (hasMediaReadPermission()) { scanAndShowFolderPicker(); return; }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(new String[]{ android.Manifest.permission.READ_MEDIA_IMAGES },
                        REQ_PERM_MEDIA);
            } else {
                requestPermissions(new String[]{ android.Manifest.permission.READ_EXTERNAL_STORAGE },
                        REQ_PERM_MEDIA);
            }
        } catch (Exception e) { showError(getString(R.string.toast_slideshow_need_permission)); }
    }

    /** Scan image folders off the UI thread, then show the picker. Uses a
     *  dedicated one-shot thread (not the bounded app executor) so this
     *  user-initiated action is never silently dropped. */
    private void scanAndShowFolderPicker() {
        new Thread(() -> {
            indexSharedStorage();
            final java.util.List<String[]> folders = scanImageFolders();
            uiHandler.post(() -> { if (!destroyed) showSlideshowFolders(folders); });
        }, "wp-folder-scan").start();
    }

    /** Open the folder list in the settings sheet with the scanned folders. */
    private void showSlideshowFolders(java.util.List<String[]> folders) {
        if (folders == null || folders.isEmpty()) {
            showError(getString(R.string.toast_slideshow_no_folders));
            return;
        }
        folderPickerData.clear();
        folderPickerData.addAll(folders);
        SettingsSheet sheet = settingsSheet;
        if (sheet == null || !sheet.isShowing()) return;
        if ("folders".equals(sheet.pageId())) sheet.refresh();
        else sheet.push(settingsFoldersPage());
    }

    /** Ask the media scanner to index shared storage and wait for it, capped
     *  at {@link #MEDIA_SCAN_TIMEOUT_SEC}. Images copied with {@code adb push}
     *  or a file manager are not in MediaStore until something scans them,
     *  so without this the picker misses them until the next reboot.
     *  Unchanged files are skipped by the scanner, so repeat scans are quick.
     *  Background thread only. */
    private void indexSharedStorage() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        try {
            //noinspection deprecation -- the scanner needs a path, not a SAF Uri
            String root = android.os.Environment.getExternalStorageDirectory().getPath();
            android.media.MediaScannerConnection.scanFile(getApplicationContext(),
                    new String[]{ root }, null, (path, uri) -> done.countDown());
            done.await(MEDIA_SCAN_TIMEOUT_SEC, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) { /* scan unavailable: query what is indexed */ }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == REQ_PERM_MEDIA) {
            if (results != null && results.length > 0
                    && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                scanAndShowFolderPicker();
            } else {
                showError(getString(R.string.toast_slideshow_need_permission));
            }
        } else if (req == REQ_PERM_BT) {
            refreshBtState();
            showBtPage();
        }
    }

    /** Switch between the system wallpaper, which Android draws behind a
     *  transparent window, and the launcher's own wallpaper or slideshow.
     *  Picking a wallpaper or slideshow folder switches it off with
     *  {@code repaint} false, since that pick paints the next image itself. */
    private void setSystemWallpaper(boolean on, boolean repaint) {
        if (on == systemWallpaper) return;
        if (on && !WallpaperManager.getInstance(this).isWallpaperSupported()) {
            showError(getString(R.string.toast_system_wallpaper_unsupported));
            return;
        }
        systemWallpaper = on;
        prefs.edit().putBoolean(KEY_SYSTEM_WALLPAPER, on).apply();
        applySystemWallpaperWindow(on);
        FrameLayout r = root;
        if (r != null) r.setBackgroundColor(on ? Color.TRANSPARENT : Color.BLACK);
        int visibility = on ? View.GONE : View.VISIBLE;
        if (wallpaperFront != null) wallpaperFront.setVisibility(visibility);
        if (wallpaperBack != null) wallpaperBack.setVisibility(visibility);
        AppDrawer d = drawer;
        if (d != null) d.applyVeil();
        WallpaperBlurView favorites = favoritesBlurLayer;
        if (favorites != null) favorites.invalidate();
        legacyGridBlurDirty = true;
        if (on) {
            uiHandler.removeCallbacks(slideshowTick);
            applyDrawerBlur(false, false);
            if (wallpaperCtl != null) wallpaperCtl.suspend();
        } else {
            if (wallpaperCtl != null) wallpaperCtl.resume();
            if (repaint) {
                if (slideshowActive()) {
                    kickSlideshowNow();
                    restartSlideshowTimer();
                } else {
                    loadWallpaper();
                }
            }
        }
        refreshSettingsRows();
    }

    private void applySystemWallpaperWindow(boolean on) {
        Window w = getWindow();
        if (on) {
            w.setFormat(PixelFormat.TRANSLUCENT);
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
        } else {
            w.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
            w.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
            w.setFormat(PixelFormat.OPAQUE);
        }
    }

    /** Show an image right away when the slideshow is first switched on. */
    private void kickSlideshowNow() {
        if (slideshowFolderUri == null) return;
        if (slideshowImages == null) enumerateSlideshowAsync(this::applyFirstSlideshowImage);
        else                         applyFirstSlideshowImage();
    }

    /** {@link #applyCurrentSlideshowImage}, or say so when the folder the
     *  user just chose has no pictures, instead of silently keeping the old
     *  wallpaper. */
    private void applyFirstSlideshowImage() {
        String[] imgs = slideshowImages;
        if (imgs != null && imgs.length == 0 && !systemWallpaper) {
            showError(getString(R.string.toast_slideshow_no_pictures));
            return;
        }
        applyCurrentSlideshowImage();
    }

    /** Enumerate the folder's images on a dedicated one-shot thread, then run
     *  {@code onReady} on the UI thread. No-op if no folder is set.
     *  <p>Deliberately NOT on {@link #appExecutor}: a slideshow scan queued
     *  there would wait behind the cold-start app scan. A short-lived thread
     *  (the same pattern as the folder-picker scan) starts at once, costs
     *  nothing once it exits, and never contends with the app scan. */
    private void enumerateSlideshowAsync(Runnable onReady) {
        final String folder = slideshowFolderUri;
        final long seed = slideshowSeed;
        if (folder == null) return;
        try {
            new Thread(() -> {
                final String[] imgs = listSlideshowImages(folder);
                if (imgs != null) shuffleSlideshow(imgs, seed);
                uiHandler.post(() -> {
                    if (destroyed) return;
                    // Treat a failed enumeration (null — revoked permission /
                    // unmounted storage) as an empty list, NOT "not yet loaded".
                    // Otherwise advanceSlideshow's onReady=advance would see
                    // null and re-enumerate forever. Empty stops cleanly; a
                    // folder re-pick resets this back to null to retry.
                    slideshowImages = (imgs != null) ? imgs : new String[0];
                    // Reset retry counter on success (non-empty array) so future
                    // retries work if MediaStore temporarily fails again.
                    if (imgs != null && imgs.length > 0) {
                        slideshowEnumerationRetries = 0;
                    }
                    if (onReady != null) onReady.run();
                });
            }, "wp-slideshow-scan").start();
        } catch (Exception ignored) { /* thread create failed — extremely rare */ }
    }

    /** List the images in the chosen folder and every folder under it,
     *  sorted by path for a stable sequential order. Runs on a background
     *  thread. {@code folderKey} is a {@link SlideshowFolders} directory key,
     *  or the MediaStore {@code bucket_id} older versions stored (that one
     *  folder only, until the user picks again). Returns {@code null} on any
     *  failure (e.g. the media permission was revoked) so the caller treats
     *  it as "no images". */
    @SuppressWarnings("deprecation")   // DATA: still populated for reads on every API level
    private String[] listSlideshowImages(String folderKey) {
        if (folderKey == null || folderKey.isEmpty()) return new String[0];
        Uri base = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String selection;
        String[] args;
        String order;
        if (SlideshowFolders.isDirectoryKey(folderKey)) {
            selection = android.provider.MediaStore.Images.Media.DATA + " LIKE ? ESCAPE '\\'";
            args = new String[]{ SlideshowFolders.likePatternUnder(
                    SlideshowFolders.directoryOf(folderKey)) };
            order = android.provider.MediaStore.Images.Media.DATA + " ASC";
        } else {
            selection = android.provider.MediaStore.Images.ImageColumns.BUCKET_ID + " = ?";
            args = new String[]{ folderKey };
            order = android.provider.MediaStore.Images.Media.DISPLAY_NAME + " ASC";
        }
        ArrayList<String> out = new ArrayList<>();
        try (android.database.Cursor cur = getContentResolver().query(
                base,
                new String[]{ android.provider.MediaStore.Images.Media._ID },
                selection, args, order)) {
            if (cur != null) {
                int idCol = cur.getColumnIndexOrThrow(android.provider.MediaStore.Images.Media._ID);
                while (cur.moveToNext()) {
                    long id = cur.getLong(idCol);
                    out.add(android.content.ContentUris.withAppendedId(base, id).toString());
                }
            }
        } catch (Exception e) {
            return null;
        }
        return out.toArray(new String[0]);
    }

    /** Scan MediaStore for image folders. Returns {@code {key, displayName,
     *  count}} rows from {@link SlideshowFolders#fromImagePaths}, which also
     *  lists parent folders and counts their subfolders. Background thread;
     *  one query. Returns whatever was gathered on failure. */
    @SuppressWarnings("deprecation")   // DATA: still populated for reads on every API level
    private java.util.List<String[]> scanImageFolders() {
        ArrayList<String> imagePaths = new ArrayList<>();
        String colData = android.provider.MediaStore.Images.Media.DATA;
        try (android.database.Cursor cur = getContentResolver().query(
                android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                new String[]{ colData }, null, null, null)) {
            if (cur != null) {
                int dataCol = cur.getColumnIndex(colData);
                if (dataCol >= 0) {
                    while (cur.moveToNext()) imagePaths.add(cur.getString(dataCol));
                }
            }
        } catch (Exception ignored) { /* return whatever we gathered */ }
        return SlideshowFolders.fromImagePaths(imagePaths);
    }

    /** Apply the image at the current index via the wallpaper cross-fade
     *  pipeline. Uses {@code crossfadeUri} (not {@code applyFromUri}) so
     *  the slideshow rotation never writes a snapshot or updates prefs —
     *  that work is for user-picks only.
     *  <p>No {@code resetUserLoadingGuard()} call here — if the previous
     *  image is still decoding, we let the guard silently drop this tick.
     *  Resetting it would start two concurrent decodes that race to call
     *  {@code crossfade()}, the second cancels the first's in-flight
     *  animation, and the 200 ms fade never completes visibly. The timer
     *  fires again at the next interval when the executor is clear. */
    private void applyCurrentSlideshowImage() {
        String[] imgs = slideshowImages;
        if (imgs == null || imgs.length == 0 || wallpaperCtl == null || systemWallpaper) return;
        int idx = ((slideshowIndex % imgs.length) + imgs.length) % imgs.length;
        try {
            Uri u = Uri.parse(imgs[idx]);
            wallpaperCtl.crossfadeUri(u);
        } catch (Exception ignored) { /* bad uri — skip */ }
    }

    /** Advance to the next image and apply it. Re-enumerates first if the
     *  list isn't ready yet (then retries via the onReady callback). */
    private void advanceSlideshow() {
        String[] imgs = slideshowImages;
        if (imgs == null) { enumerateSlideshowAsync(this::advanceSlideshow); return; }
        // Empty array means MediaStore query failed. Reset to null so the next
        // timer tick will re-enumerate. The timer provides natural retry spacing.
        if (imgs.length == 0) {
            slideshowImages = null;
            return;
        }
        stepSlideshowIndex(imgs);
        applyCurrentSlideshowImage();
    }

    /** Shuffle the name-sorted image list into this pass's order. The same
     *  seed always gives the same order for the same folder contents. */
    private static void shuffleSlideshow(String[] imgs, long seed) {
        Collections.shuffle(java.util.Arrays.asList(imgs), new java.util.Random(seed));
    }

    /** Move to the next image in the shuffled order. At the end of a pass,
     *  reshuffle with a new seed so every pass has a fresh order, and keep the
     *  image just shown from opening the next pass. Persists index and seed. */
    private void stepSlideshowIndex(String[] imgs) {
        int cur = ((slideshowIndex % imgs.length) + imgs.length) % imgs.length;
        int next = cur + 1;
        if (next >= imgs.length) {
            String last = imgs[cur];
            slideshowSeed = new java.util.Random().nextLong();
            shuffleSlideshow(imgs, slideshowSeed);
            if (imgs.length > 1 && imgs[0].equals(last)) {
                imgs[0] = imgs[1];
                imgs[1] = last;
            }
            next = 0;
        }
        slideshowIndex = next;
        prefs.edit()
                .putInt(KEY_SLIDESHOW_INDEX, slideshowIndex)
                .putLong(KEY_SLIDESHOW_SEED, slideshowSeed)
                .apply();
    }

    /** (Re)arm the foreground interval timer for the current setting, or cancel
     *  it when off / paused / no folder. Cheap: one pending message at most.
     *  Does NOT enumerate or show an image — that's handled by
     *  {@link #slideshowRestartAdvanceOnce} on the first resume after process
     *  start. This only arms the NEXT rotation. */
    private void restartSlideshowTimer() {
        uiHandler.removeCallbacks(slideshowTick);
        if (uiPaused || systemWallpaper
                || slideshowFolderUri == null || slideshowDurationSec <= 0) return;
        uiHandler.postDelayed(slideshowTick, slideshowDurationSec * 1000L);
    }

    /** Once per process: when in "each restart" mode, roll to the next image
     *  after the instant snapshot has already painted. When "each restart" is
     *  off but the slideshow is active, restore the current image so a cold
     *  restart doesn't leave the stock wallpaper visible. */
    private void slideshowRestartAdvanceOnce() {
        if (slideshowRestartApplied || systemWallpaper) return;
        if (slideshowFolderUri == null) return;
        if (!slideshowRestart && slideshowDurationSec <= 0) return;
        slideshowRestartApplied = true;
        if (slideshowRestart) {
            // "Change on each restart" mode - advance with aggressive retry.
            // On device reboot, MediaStore might not be ready yet, so we need
            // the same retry logic as the duration-only path.
            advanceSlideshowWithRetry();
        } else {
            // Duration is set but "each restart" is off — just show the current
            // saved image without advancing the index.
            if (slideshowImages == null) {
                // On device reboot, MediaStore might not be ready yet. The enumeration
                // will retry automatically when the first timer tick fires. But we
                // still attempt the load here so it works when MediaStore IS ready.
                enumerateSlideshowAsync(this::applyCurrentSlideshowImageWithRetry);
            } else {
                applyCurrentSlideshowImage();
            }
        }
    }

    /** Advance to next image with aggressive retry for cold-start scenarios. */
    private void advanceSlideshowWithRetry() {
        String[] imgs = slideshowImages;
        if (imgs == null) { 
            enumerateSlideshowAsync(this::advanceSlideshowWithRetry); 
            return; 
        }
        if (imgs.length == 0) {
            // Empty array means MediaStore query failed (likely device reboot).
            // Use the shared retry helper.
            retryMediaStoreEnumerationIfNeeded(this::advanceSlideshowWithRetry);
            return;
        }
        // Success - advance and apply
        stepSlideshowIndex(imgs);
        applyCurrentSlideshowImage();
    }

    /** Apply the current slideshow image, and if the images array is empty
     *  (MediaStore not ready on device reboot), schedule a retry after a delay. */
    private void applyCurrentSlideshowImageWithRetry() {
        String[] imgs = slideshowImages;
        if (imgs != null && imgs.length == 0) {
            // Empty array means MediaStore query failed (likely device reboot).
            // Use the shared retry helper.
            retryMediaStoreEnumerationIfNeeded(this::applyCurrentSlideshowImageWithRetry);
            return;
        }
        applyCurrentSlideshowImage();
    }

    /** Max retries / spacing for {@link #retryMediaStoreEnumerationIfNeeded}.
     *  6 retries at 3 s each gives a slow TV box up to 18 s after boot for
     *  MediaStore to come up before the slideshow gives up for the session. */
    private static final int  SLIDESHOW_ENUM_MAX_RETRIES = 6;
    private static final long SLIDESHOW_ENUM_RETRY_MS    = 3000L;

    /** Shared retry helper for MediaStore enumeration failures. Retries up to
     *  {@link #SLIDESHOW_ENUM_MAX_RETRIES} times, spaced
     *  {@link #SLIDESHOW_ENUM_RETRY_MS} apart. MediaStore is usually ready
     *  within 1-6 seconds of device boot, but slower TV boxes can take longer. */
    private void retryMediaStoreEnumerationIfNeeded(Runnable onReady) {
        if (slideshowEnumerationRetries < SLIDESHOW_ENUM_MAX_RETRIES
                && slideshowFolderUri != null && !destroyed) {
            slideshowEnumerationRetries++;
            uiHandler.postDelayed(() -> {
                if (!destroyed && slideshowFolderUri != null) {
                    slideshowImages = null;  // Force re-enumeration
                    enumerateSlideshowAsync(onReady);
                }
            }, SLIDESHOW_ENUM_RETRY_MS);
        }
        // Exceeded retry limit - MediaStore is broken or folder is empty.
        // The caller will handle this gracefully (no-op or fallback).
    }

    // ── Idle UI hide ───────────────────────────────────────────────────────

    /** Cycle the idle-hide timeout. {@code dir} is +1 (forward) or -1 (back). */
    private void stepIdleHide(int dir) {
        int idx = 0;
        for (int i = 0; i < IDLE_HIDE_STEPS_SEC.length; i++) {
            if (IDLE_HIDE_STEPS_SEC[i] == idleHideSec) { idx = i; break; }
        }
        idx = (idx + dir + IDLE_HIDE_STEPS_SEC.length) % IDLE_HIDE_STEPS_SEC.length;
        idleHideSec = IDLE_HIDE_STEPS_SEC[idx];
        prefs.edit().putInt(KEY_IDLE_HIDE, idleHideSec).apply();
        refreshSettingsRows();
        scheduleIdleHide();
    }

    /** Start idle mode only if the timer that requested it is still current.
     *  The app grid is a full-screen surface, so fade it away first; otherwise
     *  the old Home-only fade is invisible and idle mode appears broken. */
    private void beginIdleHide(int generation) {
        if (generation != idleHideGeneration || destroyed || uiPaused
                || idleHideSec <= 0 || anyOverlayLogicallyOpen()) {
            return;
        }
        if (idleHideHeldOff()) {
            scheduleIdleHide();   // try again after another full timeout
            return;
        }
        AppDrawer d = drawer;
        if (d != null && d.getVisibility() == View.VISIBLE) {
            if (d.closing) {
                uiHandler.postDelayed(() -> beginIdleHide(generation), DRAWER_ANIM_MS);
                return;
            }
            closeDrawer(() -> {
                if (generation == idleHideGeneration && !destroyed && !uiPaused
                        && idleHideSec > 0 && !anyOverlayLogicallyOpen() && !idleHideHeldOff()) {
                    applyIdleHide(true);
                }
            });
            return;
        }
        applyIdleHide(true);
    }

    /** Audit F12: idle mode waits while a move, the Hold OK menu or the
     *  rename dialog is open. It doesn't fade the menu, a drawer move would
     *  be dropped by the drawer close, and keys typed in the dialog never
     *  re-arm the timer. */
    private boolean idleHideHeldOff() {
        RecyclingShelfView s = shelf; AppDrawer d = drawer; FrameLayout m = menuOverlay;
        return (s != null && s.reorderMode) || (d != null && d.reorderMode)
                || renameDialog != null || (m != null && m.getVisibility() == View.VISIBLE);
    }

    /** (Re)arm the idle-hide timer. Safe to call on every key press —
     *  cancels any pending trigger and posts a fresh one when enabled.
     *  It intentionally works with both static wallpapers and slideshows. */
    private void scheduleIdleHide() {
        uiHandler.removeCallbacks(idleHideTrigger);
        idleHideGeneration++;
        if (idleHideSec > 0 && !uiPaused)
            uiHandler.postDelayed(idleHideTrigger, idleHideSec * 1000L);
    }

    /** Cancel the timer and, if the UI is hidden, restore it immediately
     *  (no animation — used by onPause / overlay open). */
    private void cancelAndRestoreIdleHide() {
        uiHandler.removeCallbacks(idleHideTrigger);
        idleHideGeneration++;
        if (idleHideActive) applyIdleHide(false);
    }

    /** Fade home UI in (active=false) or out (active=true).
     *  Views hidden: shelf and its blur layer, btBtn, netBtn, mapperBtnView, ringView.
     *  Views kept visible: wallpaper (always), clockView (always). The clock
     *  bubble closes around the time and the network-lost badge, or fades
     *  when it holds neither (see {@link StatusBubble}).
     *  Duration: 500 ms out, 250 ms in — smooth but snappy. */
    private void applyIdleHide(boolean hide) {
        if (idleHideActive == hide) return;
        idleHideActive = hide;
        float target = hide ? 0f : 1f;
        long dur     = hide ? 500L : 250L;
        RecyclingShelfView s = shelf;
        WallpaperBlurView blur = favoritesBlurLayer;
        View bb = btBtn, nb = netBtn, mb = mapperBtnView;
        RingView rv = ringView;
        if (s    != null) s   .animate().alpha(target).setDuration(dur).start();
        if (blur != null) blur.animate().alpha(target).setDuration(dur).start();
        if (bb   != null) bb  .animate().alpha(hide ? 0f : 0.6f).setDuration(dur).start();
        if (nb   != null) nb  .animate().alpha(hide ? 0f : 0.6f).setDuration(dur).start();
        // The gear goes before the bubble closes over its place and comes
        // back after it opens, so it never shows outside the glass.
        if (mb   != null) {
            mb.animate().alpha(hide ? 0f : GEAR_IDLE_ALPHA)
                    .setStartDelay(hide ? 0L : IDLE_GEAR_SHOW_DELAY_MS)
                    .setDuration(hide ? IDLE_GEAR_HIDE_MS : dur - IDLE_GEAR_SHOW_DELAY_MS).start();
            // The animator keeps its delay; the gear's focus scale must not.
            mb.animate().setStartDelay(0L);
        }
        if (rv   != null) rv  .animate().alpha(target).setDuration(dur).start();
        animateStatusBubbleIdle(hide, dur);
        // Clock stays fully visible — it is the reason idle-hide exists
        // (wallpaper + clock, nothing else).
    }

    /** Idle mode: the gear fades out over this, and the clock bubble starts
     *  closing around the time just before it ends. */
    private static final long IDLE_GEAR_HIDE_MS = 250L;
    private static final long IDLE_BUBBLE_CLOSE_DELAY_MS = 150L;
    /** Waking: the bubble opens first, and the gear fades in after this. */
    private static final long IDLE_GEAR_SHOW_DELAY_MS = 100L;
    private static final long IDLE_BUBBLE_OPEN_MS = 200L;

    /** Close the clock bubble around the time for idle mode (it ends with
     *  the other fades, {@code dur}), or open it again. */
    private void animateStatusBubbleIdle(boolean hide, long dur) {
        android.animation.ValueAnimator old = statusIdleAnim;
        if (old != null) old.cancel();
        statusIdleAnim = null;
        StatusBubble bubble = statusCapsule;
        if (bubble == null) return;
        android.animation.ValueAnimator a =
                android.animation.ValueAnimator.ofFloat(bubble.idle(), hide ? 1f : 0f);
        a.setStartDelay(hide ? IDLE_BUBBLE_CLOSE_DELAY_MS : 0L);
        a.setDuration(hide ? dur - IDLE_BUBBLE_CLOSE_DELAY_MS : IDLE_BUBBLE_OPEN_MS);
        a.addUpdateListener(v -> bubble.setIdle((float) v.getAnimatedValue()));
        statusIdleAnim = a;
        a.start();
    }

    /** Commit the chosen folder: store its key, start the slideshow.
     *  If the slideshow was completely off (no interval, no each-restart),
     *  auto-enable a sensible default interval so picking a folder visibly
     *  starts the rotation — the user shouldn't have to set a duration too.
     *  Similarly, if idle-hide is off, auto-enable it to the default 2-min
     *  timeout so the slideshow gets the "clean wallpaper + clock" experience
     *  without requiring extra configuration. */
    private void selectFolder(int index) {
        if (index < 0 || index >= folderPickerData.size()) return;
        String folderKey = folderPickerData.get(index)[0];
        slideshowFolderUri = folderKey;
        slideshowIndex     = 0;
        slideshowSeed      = new java.util.Random().nextLong();
        slideshowImages    = null;
        android.content.SharedPreferences.Editor ed = prefs.edit()
                .putString(KEY_SLIDESHOW_FOLDER, folderKey)
                .putString(KEY_SLIDESHOW_FOLDER_NAME, folderPickerData.get(index)[1])
                .putInt(KEY_SLIDESHOW_INDEX, 0)
                .putLong(KEY_SLIDESHOW_SEED, slideshowSeed);
        if (slideshowDurationSec == 0 && !slideshowRestart) {
            int change = rememberedSlideshowChange;
            slideshowRestart = change == WallpaperModes.EACH_RESTART;
            slideshowDurationSec = slideshowRestart ? 0
                    : change > 0 && WallpaperModes.isValidInterval(change) ? change : SLIDESHOW_DEFAULT_SEC;
            ed.putInt(KEY_SLIDESHOW_DURATION, slideshowDurationSec)
                    .putBoolean(KEY_SLIDESHOW_RESTART, slideshowRestart);
        }
        if (idleHideSec == 0) {
            idleHideSec = IDLE_HIDE_DEFAULT_SEC;
            ed.putInt(KEY_IDLE_HIDE, idleHideSec);
        }
        ed.apply();
        setSystemWallpaper(false, false);
        SettingsSheet sheet = settingsSheet;
        if (sheet != null && "folders".equals(sheet.pageId())) sheet.back();
        refreshSettingsRows();   // reflect a duration we may have just auto-set
        // Show the first image now and arm the interval timer.
        enumerateSlideshowAsync(this::applyCurrentSlideshowImage);
        restartSlideshowTimer();
        scheduleIdleHide();      // arm idle-hide timer if it was just enabled
    }


    @Override @SuppressWarnings("deprecation")
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK_ICON) {
            String packageName = pendingCustomIconPackage;
            String label = pendingCustomIconLabel;
            pendingCustomIconPackage = null;
            pendingCustomIconLabel = null;
            if (res == RESULT_OK && data != null && packageName != null) {
                Uri uri = data.getData();
                if (uri != null) saveCustomIcon(uri, packageName, label);
            }
            return;
        }
        if (req == REQ_BACKUP_EXPORT && res == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) writeBackup(uri);
            return;
        }
        if (req == REQ_BACKUP_IMPORT && res == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) readBackup(uri);
            return;
        }
        if (req == REQ_PICK_WP && res == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) {
                try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
                catch (SecurityException e) { showError(getString(R.string.toast_wallpaper_no_permission)); return; }
                // Picking a single wallpaper means "I want exactly this" — turn
                // the slideshow off so it can't override the chosen image. The
                // folder selection is kept so it's easy to re-enable.
                if (slideshowActive()) {
                    rememberedSlideshowChange =
                            WallpaperModes.changeValue(slideshowDurationSec, slideshowRestart);
                }
                stopSlideshowRotation();
                setSystemWallpaper(false, false);
                if (wallpaperCtl != null) {
                    wallpaperCtl.resetUserLoadingGuard();
                    wallpaperCtl.applyFromUri(uri);
                }
            }
        }
    }

    private void registerPkgReceiver() {
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED); f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED); f.addAction(Intent.ACTION_PACKAGE_REPLACED);
        f.addDataScheme("package");
        // Best-effort registration. Hardened TV ROMs (and rare cases after
        // a system_server restart) have been observed throwing
        // SecurityException out of registerReceiver even though the
        // launcher is the active home and the receiver is RECEIVER_NOT_EXPORTED.
        // Without this catch the throwable bubbles up through onCreate
        // and the activity dies before setContentView's view tree is
        // visible — which on TV ROMs flashes the system home picker.
        // Catching here lets the launcher come up; the user-visible
        // consequence is that package-add / -remove won't auto-refresh
        // the shelf until the next onResume (which retries the listener
        // wiring via the standard lifecycle).
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                registerReceiver(packageReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else
                registerReceiver(packageReceiver, f);
        } catch (SecurityException | IllegalStateException ignored) {
            // logged via CrashLogger if it fires anywhere above this frame
        }
        try {
            LauncherApps launcherApps = getSystemService(LauncherApps.class);
            if (launcherApps != null) launcherApps.registerCallback(shortcutCallback, uiHandler);
        } catch (RuntimeException ignored) { /* shortcuts then refresh on the next resume */ }
        // HDMI and other inputs that appear, go away or are renamed (audit F15).
        if (tvInputCallback == null)
            tvInputCallback = TvInputs.watch(this, this::scheduleAppReload, uiHandler);
    }

    private void unregisterPkgReceiver() {
        // Catch IllegalArgumentException for "receiver not registered"
        // (the normal case if registration above failed) AND catch
        // SecurityException for parity with the register path on the
        // same hardened ROMs that throw on the receive side.
        try { unregisterReceiver(packageReceiver); }
        catch (IllegalArgumentException | SecurityException ignored) {}
        try {
            LauncherApps launcherApps = getSystemService(LauncherApps.class);
            if (launcherApps != null) launcherApps.unregisterCallback(shortcutCallback);
        } catch (RuntimeException ignored) { }
        TvInputs.unwatch(this, tvInputCallback);
        tvInputCallback = null;
    }

    /** Registered by {@link #registerPkgReceiver}; null when none. */
    private android.media.tv.TvInputManager.TvInputCallback tvInputCallback;

    /** Register {@link #timeReceiver} for the system's clock-change
     *  broadcasts. Idempotent — the registered flag prevents double
     *  registration on rapid {@code onResume → onResume} paths some TV
     *  ROMs emit during fast configuration transitions (the same shape
     *  of bug the {@code globalFocusListener} dedupe defends against). */
    private void registerTimeReceiver() {
        if (timeReceiverRegistered) return;
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        f.addAction(Intent.ACTION_DATE_CHANGED);
        // No data scheme — these are broadcast as plain action intents.
        // RECEIVER_NOT_EXPORTED is appropriate on Tiramisu+ since these
        // are system-only broadcasts; locking the receiver keeps any
        // future third-party app from spoofing a fake clock change.
        //
        // Best-effort registration — same defensive pattern as
        // registerPkgReceiver. If the system refuses (very rare; some
        // hardened ROMs gate even system-only broadcasts on a SELinux
        // domain) the launcher still runs; the user-visible consequence
        // is a clock that lags a flight / DST transition by up to 60 s
        // (the natural one-minute tick still fires).
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                registerReceiver(timeReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else
                registerReceiver(timeReceiver, f);
            timeReceiverRegistered = true;
        } catch (SecurityException | IllegalStateException ignored) {
            timeReceiverRegistered = false;
        }
    }

    private void unregisterTimeReceiver() {
        if (!timeReceiverRegistered) return;
        try { unregisterReceiver(timeReceiver); }
        catch (IllegalArgumentException | SecurityException ignored) {}
        timeReceiverRegistered = false;
    }

    /** A remote button's name, as in "Netflix button": the color keys,
     *  Menu and Subtitle from string resources, TCL's own codes on a TCL TV,
     *  then Android's key name, then "Button 285". */
    private String remoteButtonName(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_PROG_RED:    return getString(R.string.key_red);
            case KeyEvent.KEYCODE_PROG_GREEN:  return getString(R.string.key_green);
            case KeyEvent.KEYCODE_PROG_YELLOW: return getString(R.string.key_yellow);
            case KeyEvent.KEYCODE_PROG_BLUE:   return getString(R.string.key_blue);
            case KeyEvent.KEYCODE_MENU:        return getString(R.string.key_menu);
            case KeyEvent.KEYCODE_CAPTIONS:    return getString(R.string.key_subtitle);
            default: break;
        }
        if (isTclTv()) {
            String tcl = RemoteButtons.tclName(keyCode);
            if (tcl != null) return tcl;
        }
        String common = RemoteButtons.commonName(keyCode);
        if (common != null) return common;
        String name = RemoteButtons.prettyKeyName(KeyEvent.keyCodeToString(keyCode));
        return name != null ? name : getString(R.string.remote_button_number, keyCode);
    }

    /** "Netflix button", or "Button 285" for a button Android can't name. */
    private String remoteButtonLabel(int keyCode) {
        String name = remoteButtonName(keyCode);
        if (name.equals(getString(R.string.remote_button_number, keyCode))) return name;
        return getString(R.string.settings_row_shortcut_button, name);
    }

    /** TCL's TVs: TCL as the maker or brand, or TCL Guard's Auto Launch
     *  permission on the system (see {@link TclAutoLaunch}). */
    private boolean isTclTv() {
        Boolean known = tclTv;
        if (known != null) return known;
        String maker = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(java.util.Locale.US);
        boolean tcl = maker.contains("tcl") || TclAutoLaunch.mode(this) != TclAutoLaunch.ABSENT;
        tclTv = tcl;
        return tcl;
    }

    private void initCaches() {
        // Trigger the SharedPreferences async-load thread early so the
        // first synchronous {@code .getString()} / {@code .getInt()}
        // call later in onCreate (loadKeyMap, loadHiddenApps, the
        // KEY_SCROLL_IDX read in onResume) does not block on disk I/O.
        // SharedPreferencesImpl spawns a "SharedPreferencesImpl-load"
        // background thread inside its constructor; this single call
        // returns immediately, but the file-parse runs in parallel
        // with the slowest cold-start step ({@link #buildLayout()}).
        // By the time the first reader hits, the parsed Map is in
        // memory and the synchronous wait inside getString completes
        // in a single CountDownLatch await. Net effect: ~5-30 ms
        // less UI-thread blocking on slow ROMs at cold start, with
        // zero behavioural change (the load was always going to
        // happen — just now in parallel).
        //
        // Stash the returned handle as {@link #prefs} so every
        // {@code getString} / {@code edit} site reuses one instance —
        // see the field's javadoc for the cumulative-savings rationale.
        if (prefs == null) prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        loadCustomNames();
        // {@link Context#getSystemService(String)} is documented to
        // return {@code null} when the named service does not exist.
        // {@code ACTIVITY_SERVICE} is a core Android service that
        // should always be present, but stripped TV firmware (some
        // Wear OS / IoT-derived ROMs that have ended up running on
        // cheap TV boxes) have been observed missing it. Without this
        // guard the launcher NPEs inside onCreate and dies on launch
        // — user gets a black home screen with no recovery short of
        // a factory reset. Fall back to a 64 MB heap-class default
        // so the LruCache cap math below still produces a sensible
        // value (~8 MB cache).
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        int memMb   = (am != null) ? am.getMemoryClass() : 64;
        int cacheMb = Math.min(memMb / 8, 16);
        // User-selected icon sources. Construct before either rendering cache
        // so every worker sees custom artwork from its first lookup.
        customIconStore = new CustomIconStore(this);
        // The on-disk icon cache. Constructed BEFORE iconCache so the
        // icon-load executor tasks can read from / write to it. Owns
        // its own write executor; shut down in onDestroy().
        iconDiskCache = new IconDiskCache(this, dp(ICON_DP));
        // The in-memory icon cache. Pure LRU, no create() fallback —
        // the disk lookup is performed inside {@link #loadIconBlocking}
        // on the iconExecutor's worker thread. Earlier drafts wired the
        // disk cache as a {@code LruCache.create()} override; that path
        // ran synchronously on the calling thread, which on cold start
        // meant {@code preWarmIcon}'s early-return check
        // ({@code iconCache.get(key)}) blocked on a disk read for every
        // missing app — ~5 ms × 50 apps = 250 ms of UI-thread blocking
        // inside {@code setApps}. Doing the disk read in the executor
        // task keeps every UI-thread {@code iconCache.get} memory-only
        // (instant) and lets the disk reads run in parallel across the
        // pool's cores-1 workers.
        iconCache = new LruCache<String, Bitmap>(cacheMb * 1024 * 1024) {
            @Override protected int sizeOf(String k, Bitmap v) { return v.getByteCount(); }
        };
        // Banner-tile cache (v1.5.0). Tiles are larger than chip icons but
        // far fewer are alive at once (only on-screen home/drawer cells), so
        // a third of the icon budget is ample. In-memory only — no disk tier.
        bannerCache = new LruCache<String, Bitmap>(Math.max(2, cacheMb / 3) * 1024 * 1024) {
            @Override protected int sizeOf(String k, Bitmap v) { return v.getByteCount(); }
        };
        int cores = Runtime.getRuntime().availableProcessors();
        // Icon executor: {@code cores} worker threads handle the cold-start
        // icon flood (typically 50 apps × ~20 ms decode each ≈ 1 s of work
        // distributed across the pool). After the flood the queue stays
        // empty for the rest of the session — package broadcasts and
        // onTrimMemory are the only events that re-fire icon work, and
        // they're rare.
        //
        // 1.4.2 audit: pool size raised from {@code Math.max(2, cores - 1)}
        // to {@code Math.max(2, cores)}. The previous "cores − 1" tuning
        // assumed leaving a core free for the UI thread would smooth
        // cold-start frame paints. In practice Android's CFS scheduler
        // rotates threads at sub-millisecond granularity and the UI
        // thread's foreground priority class gets its fair share
        // regardless of how many CPU-bound workers are running. On a
        // 4-core TV the change lifts the cold-start icon-decode wall
        // clock from ~333 ms (3 workers) to ~250 ms (4 workers) — a
        // ~25 % reduction in time-to-fully-rendered-shelf, with no
        // measurable UI-thread regression in profiling. The
        // {@code Math.max(2, ...)} floor also avoids the latent
        // IllegalArgumentException that {@code cores - 1 = 0 < max = cores}
        // would have triggered on a hypothetical single-core device
        // (Android always reports ≥ 2 logical cores in practice, but
        // the contract is now defensively safe by construction).
        //
        // allowCoreThreadTimeOut(true) lets the core threads exit after
        // the 30 s keepAlive elapses. Without this they sit in WAITING
        // forever, holding ~0.5–1 MB of stack each and showing up in
        // StrictMode / heap dumps as live launcher state. The platform
        // re-creates them on the next executor.execute() call, so the
        // observable behaviour for the next icon flood is identical
        // (other than a one-time thread-creation cost in the µs range).
        //
        // Queue capacity: RecyclingShelfView.setApps() submits ONE
        // preWarmIcon() task per app, synchronously, in a tight loop —
        // every cold-start app count lands on this queue essentially at
        // once. A 128-deep bound was tight enough that TV boxes shipping
        // with large pre-installed app catalogues (150-300+ streaming
        // apps is common on cheap Android TV hardware) could overflow it.
        // DiscardOldestPolicy silently drops the OLDEST *queued* task to
        // make room for the new one — it does not throw, so the
        // RejectedExecutionException cleanup below never runs for the
        // discarded task, and that task's iconInflight entry is never
        // removed. The affected package's icon then stays stuck on the
        // placeholder for the rest of the session (nothing re-queues it
        // until a package broadcast for that exact app, or a
        // TRIM_MEMORY_COMPLETE clear, frees the orphaned entry). Bumped
        // to 1024 — comfortably above any realistic installed-app count
        // (a queued task is just a tiny Runnable closure, so the memory
        // cost of the higher bound is negligible and transient) — so the
        // discard path is no longer reachable in practice while still
        // keeping the queue bounded against a genuinely runaway producer.
        int iconWorkers = Math.max(2, cores);
        iconExecutor = new ThreadPoolExecutor(iconWorkers, iconWorkers, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(1024), new ThreadPoolExecutor.DiscardOldestPolicy());
        iconExecutor.allowCoreThreadTimeOut(true);
        // Wallpaper executor is now owned by {@link WallpaperController}
        // (constructed later inside {@link #buildLayout()}). The activity
        // no longer manages the wallpaper-thread lifecycle directly.
        //
        // App-list executor: single thread, exists only to run the
        // PackageManager scan off the UI. The previous keepAlive of 0
        // meant the thread, once spawned, lived forever even though
        // it's idle for 99.99 % of the session. 30 s + core-thread-
        // timeout matches the icon executor's discipline.
        // Unbounded queue (audit F6): the tasks are one scan and a few small
        // cache writes, and a dropped scan would leave appsLoading set for
        // the rest of the session. Every execute() still catches
        // RejectedExecutionException for the post-shutdown case.
        ThreadPoolExecutor app = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<>());
        app.allowCoreThreadTimeOut(true);
        appExecutor = app;

        // Show-clock preference (v1.3.0). Cheap synchronous read after the
        // pre-warm above guarantees the parsed map is already in memory.
        // Default true so existing v1.2.x installs continue to render the
        // clock pill on first launch without any opt-in step. The "show
        // clock" toggle is a single bundled control: when true the formatter
        // renders day-of-week + time, when false the pill is hidden and no
        // minute tick is scheduled (zero CPU per minute).
        // Clock display preference. v1.4.9 replaced the boolean show/hide with
        // a 3-state mode (full → time-only → off), persisted as an int under
        // KEY_CLOCK_MODE. Pre-1.4.9 installs only have the boolean KEY_SHOW_CLOCK,
        // so migrate from it the first time (true → FULL, false → OFF).
        int storedMode = prefs.getInt(KEY_CLOCK_MODE, -1);
        if (storedMode < CLOCK_FULL || storedMode > CLOCK_STATUS) {
            storedMode = prefs.getBoolean(KEY_SHOW_CLOCK, true) ? CLOCK_STATUS : CLOCK_OFF;
        }
        // The liquid glass update makes the status capsule the default. Move
        // the old default (the big clock) over once; a later pick sticks.
        if (!prefs.getBoolean(KEY_STATUS_CLOCK_MIGRATED, false)) {
            if (storedMode == CLOCK_FULL) storedMode = CLOCK_STATUS;
            prefs.edit()
                    .putBoolean(KEY_STATUS_CLOCK_MIGRATED, true)
                    .putInt(KEY_CLOCK_MODE, storedMode)
                    .apply();
        }
        clockMode = storedMode;
        showClock = (clockMode != CLOCK_OFF);   // convenience gate for existing tick/visibility code
        loadSlideshowPrefs();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUI() {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Modern WindowInsetsController path (API 30+, R). Hides system
            // bars, lets the user swipe them in transiently. The launcher
            // needs immersive sticky because the user spends most of their
            // foreground time on it; the bars would otherwise eat ~80 dp
            // of vertical space on phones, and on TV would draw a visible
            // overlay strip on top of the wallpaper during input events.
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            // Legacy SystemUiVisibility path (API 26-29). Same effect as
            // the modern branch above but routed through the deprecated
            // flag-based API. The flags are deprecated since API 30 but
            // the platform team kept the constants working forever for
            // exactly this shape of cross-version code — the
            // @SuppressWarnings("deprecation") on the method covers the
            // unavoidable build-time warning. android:windowFullscreen
            // in styles.xml hides the status bar via FLAG_FULLSCREEN
            // independently; the visibility flags here are what hide the
            // navigation bar AND keep both bars hidden when the user
            // touches the screen (IMMERSIVE_STICKY behaviour). The
            // LAYOUT_* flags pre-allocate the layout under the bars so
            // the launcher's content doesn't reflow when the bars
            // appear / disappear during transient swipes.
            View dv = w.getDecorView();
            dv.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            );
        }
    }

    private int dp(int v) { return Math.round(v * density); }

    private void loadLayoutOptions() {
        layoutColumns = LayoutOptions.sanitizeColumns(prefs.getInt(
                KEY_LAYOUT_COLUMNS, LayoutOptions.DEFAULT_COLUMNS));
        cardCornerPercent = LayoutOptions.sanitizeCornerPercent(prefs.getInt(
                KEY_CARD_CORNER_PERCENT, LayoutOptions.DEFAULT_CORNER_PERCENT));
        focusBorderEnabled = prefs.getBoolean(
                KEY_FOCUS_BORDER_ENABLED, LayoutOptions.DEFAULT_FOCUS_BORDER_ENABLED);
        focusBorderColor = LayoutOptions.sanitizeFocusColor(prefs.getInt(
                KEY_FOCUS_BORDER_COLOR, LayoutOptions.DEFAULT_FOCUS_COLOR));
        favoritesBackground = prefs.getBoolean(
                KEY_FAVORITES_BACKGROUND, LayoutOptions.DEFAULT_FAVORITES_BACKGROUND);
        appliedLayoutColumns = layoutColumns;
        appliedCardCornerPercent = cardCornerPercent;
        appliedFocusBorderEnabled = focusBorderEnabled;
        appliedFocusBorderColor = focusBorderColor;
        singleRow = prefs.getBoolean(KEY_SINGLE_ROW, LayoutOptions.DEFAULT_SINGLE_ROW);
        appliedFavoritesBackground = favoritesBackground;
        appliedSingleRow = singleRow;
        customIconBackground = prefs.getBoolean(
                KEY_CUSTOM_ICON_BACKGROUND, LayoutOptions.DEFAULT_CUSTOM_ICON_BACKGROUND);
        appliedCustomIconBackground = customIconBackground;
        wrapHomeRow = prefs.getBoolean(KEY_WRAP_HOME_ROW, LayoutOptions.DEFAULT_WRAP_HOME_ROW);
        homeOpensAllApps = prefs.getBoolean(
                KEY_HOME_OPENS_ALL_APPS, LayoutOptions.DEFAULT_HOME_OPENS_ALL_APPS);
        allAppsSort = AppUsage.sanitizeSort(
                prefs.getInt(AppUsage.KEY_ALL_APPS_SORT, AppUsage.SORT_CUSTOM));
        rowUsage = singleRow && AppUsage.sortNeedsUsage(allAppsSort) ? lastRowUsage : null;
        layoutApplyPending = false;
    }

    /** Compute 5:3 tvOS-style app cards for both the favorites shelf and the
     *  lower grid from the selected icons per row (PerRowLayout, P1). */
    private void computeTileDims() {
        rowLayout    = PerRowLayout.of(layoutColumns, screenW, density, cardCornerPercent);
        tileWpx      = rowLayout.tileW;
        bannerHpx    = rowLayout.tileH;
        tileCornerPx = rowLayout.tileCorner;
        cellHpx      = rowLayout.cellH;
        plateHpx     = rowLayout.plateH;
    }

    /** Home row and All apps geometry for the selected icons per row; the
     *  shelf, the drawer and their plates all read it. */
    private PerRowLayout rowLayout;

    /** The clock bubble (H1B). Its width comes from the time and the gear
     *  spacer only. In idle mode ({@link #setIdle}) the gear is hidden, so
     *  the glass closes around what stays (the time, the network-lost
     *  badge) and keeps its start edge, so the time doesn't move; with
     *  nothing left (the big clock), the glass fades instead. The bubble's
     *  bounds don't change, only its glass layers', so nothing else on the
     *  home screen moves. */
    private final class StatusBubble extends FrameLayout {
        /** Full-size glass layers: the blur and the rim. */
        final List<View> glass = new ArrayList<>(2);
        /** Holds the bubble open around the gear; hidden in idle mode. */
        View gearSpacer;
        private final float radius;
        /** 0 awake .. 1 idle. */
        private float idle;
        private int glassLeft, glassRight;

        StatusBubble(Context context, float radius) {
            super(context);
            this.radius = radius;
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(glassLeft, 0, glassRight, view.getHeight(),
                            StatusBubble.this.radius);
                }
            });
            setClipToOutline(true);
        }

        float idle() { return idle; }

        void setIdle(float t) {
            if (t == idle) return;
            idle = t;
            requestLayout();
        }

        /** The full-size glass layers would otherwise claim the whole
         *  screen width under a wrap-content measure. */
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = getPaddingLeft() + getPaddingRight();
            int content = 0;
            for (int i = 0, n = getChildCount(); i < n; i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == View.GONE) continue;
                ViewGroup.MarginLayoutParams clp =
                        (ViewGroup.MarginLayoutParams) child.getLayoutParams();
                if (clp.width == ViewGroup.LayoutParams.MATCH_PARENT) continue;
                measureChildWithMargins(child, widthSpec, 0, heightSpec, 0);
                content = Math.max(content, child.getMeasuredWidth()
                        + clp.getMarginStart() + clp.getMarginEnd());
            }
            width += content;
            width = Math.max(width, getMinimumWidth());
            if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) {
                width = Math.min(width, MeasureSpec.getSize(widthSpec));
            }
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    heightSpec);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            int w = r - l, h = b - t;
            boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            // How far the content that stays reaches from the start edge.
            int contentEnd = 0;
            for (int i = 0, n = getChildCount(); i < n; i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == View.GONE || child == gearSpacer
                        || glass.contains(child)) continue;
                contentEnd = Math.max(contentEnd, rtl ? w - child.getLeft() : child.getRight());
            }
            int gw = HomeGlass.idleGlassWidth(w, contentEnd,
                    dp(HomeGlass.BUBBLE_TIME_START_DP), idle);
            glassLeft = rtl ? w - gw : 0;
            glassRight = glassLeft + gw;
            float alpha = contentEnd > 0 ? 1f : 1f - idle;
            for (View g : glass) {
                g.layout(glassLeft, 0, glassRight, h);
                g.setAlpha(alpha);
            }
            invalidateOutline();
        }
    }

    /** Glass capsule sized to wrap the toolbar button cluster, with room on
     *  its left for the time in {@link #CLOCK_STATUS} mode. Not focusable;
     *  the buttons above it keep their own focus handling. */
    private StatusBubble buildStatusCapsule() {
        // H1B: tvOS's 178 x 60 bubble holding the time and the one gear
        // button (the gear itself is a separate focusable view on top).
        int height = dp(HomeGlass.BUBBLE_HEIGHT_DP);
        statusClusterW = dp(HomeGlass.GEAR_DP + HomeGlass.GEAR_INSET_DP);
        // Read the network now, so the badge does not flash before the
        // first network callback arrives.
        netState = computeNetState();

        StatusBubble capsule = new StatusBubble(this, height / 2f);
        if (idleHideActive) capsule.setIdle(1f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(WRAP, height);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.topMargin = dp(HomeGlass.BUBBLE_TOP_DP);
        lp.setMarginEnd(dp(HomeGlass.BUBBLE_END_DP));
        capsule.setLayoutParams(lp);
        capsule.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final float radius = height / 2f;

        if (!systemWallpaper) {
            WallpaperBlurView blur = new WallpaperBlurView(this, 0f, 0f, true, radius,
                    TvGlass.LIVE_BLUR_RADIUS_PX[TvGlass.SOURCE_CAPSULE]);
            blur.setSurface(TvGlass.CAPSULE);
            capsule.addView(blur, new FrameLayout.LayoutParams(MATCH, MATCH));
            capsule.glass.add(blur);
            statusCapsuleBlur = blur;
        }
        View glass = new View(this);
        glass.setBackground(new TvGlassRim(TvGlass.RIM_CAPSULE, -1f));
        capsule.addView(glass, new FrameLayout.LayoutParams(MATCH, MATCH));
        capsule.glass.add(glass);
        // Holds the bubble open around the gear even without the time
        // (big clock on: a 60 x 60 bubble with only the gear).
        FrameLayout.LayoutParams spacerLp = new FrameLayout.LayoutParams(
                statusClusterW + dp(HomeGlass.GEAR_INSET_DP), MATCH);
        spacerLp.gravity = Gravity.END;
        View spacer = new View(this);
        capsule.addView(spacer, spacerLp);
        capsule.gearSpacer = spacer;
        // Network-lost badge: an amber glyph that grows the bubble to the
        // left of the time. GONE while a network is up.
        ImageView badge = new ImageView(this);
        badge.setImageDrawable(loadPillIcon(R.drawable.ic_net_ethernet));
        badge.setColorFilter(HomeGlass.BADGE_COLOR, android.graphics.PorterDuff.Mode.SRC_IN);
        badge.setScaleType(ImageView.ScaleType.FIT_CENTER);
        badge.setContentDescription(getString(R.string.cd_network_lost));
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                dp(HomeGlass.BADGE_DP), dp(HomeGlass.BADGE_DP));
        badgeLp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        badgeLp.setMarginStart(dp(HomeGlass.BUBBLE_TIME_START_DP));
        badgeLp.setMarginEnd(dp(HomeGlass.BUBBLE_TIME_GAP_DP) + statusClusterW);
        badge.setVisibility(View.GONE);
        capsule.addView(badge, badgeLp);
        statusBadge = badge;
        return capsule;
    }

    /** Show the network-lost badge and size the bubble for the clock mode:
     *  min 178 px with the time, just the gear otherwise. */
    private void updateStatusBubble() {
        FrameLayout capsule = statusCapsule;
        ImageView badge = statusBadge;
        if (capsule == null || badge == null) return;
        boolean lost = netState == NET_NONE || HomeDebug.forceNetworkLost();
        badge.setVisibility(lost ? View.VISIBLE : View.GONE);
        boolean withTime = clockMode == CLOCK_STATUS;
        capsule.setMinimumWidth(withTime && !lost ? dp(HomeGlass.BUBBLE_MIN_WIDTH_DP) : 0);
        TextView cv = clockView;
        if (withTime && cv != null && cv.getParent() == capsule) {
            ViewGroup.MarginLayoutParams clp = (ViewGroup.MarginLayoutParams) cv.getLayoutParams();
            clp.setMarginStart(dp(HomeGlass.BUBBLE_TIME_START_DP)
                    + (lost ? dp(HomeGlass.BADGE_STEP_DP) : 0));
            cv.setLayoutParams(clp);
        }
        capsule.requestLayout();
    }

    private void setStatusCapsuleDimmed(boolean dimmed) {
        View capsule = statusCapsule;
        if (capsule == null) return;
        capsule.animate().cancel();
        capsule.animate().alpha(dimmed ? 0f : 1f)
                .setDuration(DRAWER_ANIM_MS).setInterpolator(SCROLL_EASE).start();
    }

    /** Put the clock where {@link #clockMode} wants it: inside the status
     *  capsule as a small time, or large in the top-left corner. Reparents
     *  the one {@link #clockView}, so every tick and visibility path keeps
     *  working unchanged. */
    private void applyClockPlacement() {
        TextView cv = clockView;
        FrameLayout capsule = statusCapsule;
        FrameLayout host = root;
        if (cv == null || capsule == null || host == null) return;
        boolean inCapsule = clockMode == CLOCK_STATUS;
        ViewGroup want = inCapsule ? capsule : host;
        if (cv.getParent() != want) {
            if (cv.getParent() instanceof ViewGroup) ((ViewGroup) cv.getParent()).removeView(cv);
            if (inCapsule) capsule.addView(cv);
            else host.addView(cv, Math.max(0, host.indexOfChild(capsule)));
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(WRAP, WRAP);
        if (inCapsule) {
            // H1B: "4:20" in Medium 38 px, no AM/PM, as tvOS shows it.
            lp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
            lp.setMarginStart(dp(HomeGlass.BUBBLE_TIME_START_DP));
            lp.setMarginEnd(statusClusterW + dp(HomeGlass.BUBBLE_TIME_GAP_DP));
            cv.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
            cv.setPadding(0, 0, 0, 0);
            cv.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            cv.setLineSpacing(0f, 1.0f);
            cv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, HomeGlass.BUBBLE_TIME_SP);
            cv.setTypeface(InterFonts.medium());
            cv.setLetterSpacing(0f);
        } else {
            // The big corner clock, as before the status capsule existed.
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.setMarginStart(dp(16));
            lp.topMargin = dp(14);
            cv.setShadowLayer(dp(6), 0, dp(2), 0xB3000000);
            cv.setPadding(dp(2), 0, dp(2), 0);
            // H1B: the date line is left-aligned with the time.
            cv.setGravity(Gravity.START);
            cv.setLineSpacing(dp(2), 1.0f);
            cv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 44);
            cv.setTypeface(InterFonts.light());
            cv.setLetterSpacing(0.01f);
        }
        cv.setLayoutParams(lp);
        // The big clock is text straight on the wallpaper: a soft scrim
        // darkens the picture behind it only where it is too bright.
        if (inCapsule) {
            cv.setBackground(null);
        } else {
            if (clockScrim == null) clockScrim = new TextScrim(false, 1f);
            cv.setBackground(clockScrim);
        }
        // H1B: the bubble stays in every clock mode; with the big clock (or
        // no clock) it holds only the gear.
        capsule.setVisibility(homeChromeShown ? View.VISIBLE : View.INVISIBLE);
        // H1B: no AM/PM in the bubble or on the big clock, as tvOS shows it.
        clockFmt.setShowAmPm(false);
        updateStatusBubble();
        clockFmt.reset();
        tickClock(System.currentTimeMillis());
    }

    /** Favorites plate corner, concentric with the cards inside it: the
     *  card corner plus the gap between the card and the plate edge. */
    private int favoritesPlateRadius() {
        // tvOS dock: r 61 px at 6 per row, tighter than concentric (CORRECTIONS 13).
        return rowLayout.homeRadius;
    }

    /** Per-row indicator view for the Remote buttons page. Renders one
     *  of three glyphs ({@link #GLYPH_DOT} colour disc, {@link
     *  #GLYPH_HAMBURGER} 3-line menu glyph, {@link #GLYPH_CC} closed-
     *  captions badge) at a tiny dp(11) container size, centred via
     *  cached {@link Rect} bounds for the text variant. Selection (set by
     *  the settings sheet through {@link #setSelected}) flips the
     *  hamburger / CC colour from warm white to near-black so the glyphs
     *  stay visible against the bright frosted-white selection pill.
     *  Colour discs (the four colour-key rows) keep their saturated
     *  colour in both states because red / green / yellow / blue are
     *  visible on white anyway. */
    private final class ShortcutTagView extends View {
        final int kind;
        final int color;
        private boolean selectedState = false;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect ccBounds = new Rect();

        ShortcutTagView(int kind, int color) {
            super(LauncherActivity.this);
            this.kind = kind;
            this.color = color;
        }

        /** Update the selection state and request a redraw if it
         *  actually changed. Cheap no-op when the row's selection state
         *  hasn't moved. */
        void setSelectedState(boolean s) {
            if (s != selectedState) {
                selectedState = s;
                invalidate();
            }
        }

        @Override public void setSelected(boolean selected) {
            super.setSelected(selected);
            setSelectedState(selected);
        }

        @Override protected void onDraw(Canvas c) {
            drawShortcutGlyph(c, getWidth(), getHeight(), kind, color,
                    selectedState, paint, ccBounds);
        }
    }

    /** Draw a single keymap-card row indicator. Three rendering modes
     *  packed behind a {@code kind} switch so all six rows share one
     *  allocation-free {@link Paint} owned by the calling
     *  {@link ShortcutTagView}.
     *
     *  <ul>
     *    <li>{@link #GLYPH_DOT}: solid colour disc (~64 % of the
     *        container's half-width). Stays its saturated colour in
     *        both idle and selected states — visible on either backdrop.</li>
     *    <li>{@link #GLYPH_HAMBURGER}: three short horizontal lines,
     *        symmetric within ~64 % of the container so the visual
     *        footprint matches the colour disc. Idle warm white,
     *        selected near-black.</li>
     *    <li>{@link #GLYPH_CC}: bold "CC" text, centred via cached
     *        {@link Rect} text bounds for accurate visual alignment.
     *        Same idle / selected colour rules as the hamburger.</li>
     *  </ul>
     *
     *  The {@link Rect} parameter is owned by the calling View
     *  (per-instance) and reused for {@code Paint.getTextBounds} on
     *  the CC variant — getTextBounds allocates internally if no Rect
     *  is supplied, so passing a cached one keeps the draw call
     *  zero-alloc per frame. */
    // Resolved once per process instead of inside drawShortcutGlyph's
    // GLYPH_CC branch — Typeface.create(String, int) is not guaranteed
    // to be a cache hit on every Android version, so re-resolving it on
    // every redraw of the CC row (every UP/DOWN that crosses it while
    // the Button shortcuts page is open) was a small avoidable allocation on
    // an otherwise zero-alloc draw path.
    private static final Typeface CC_GLYPH_TYPEFACE =
            Typeface.create("sans-serif-condensed", Typeface.BOLD);

    private static void drawShortcutGlyph(Canvas c, int w, int h,
                                          int kind, int color, boolean selected,
                                          Paint p, Rect ccBounds) {
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f, cy = h / 2f;
        // Glyph colour for the monochrome variants: idle warm white
        // (matches row label idle colour), selected near-black (matches
        // row label selected colour). Colour discs keep their full
        // colour regardless — saturated brand colours read on either
        // backdrop, and inverting them would be a different visual
        // language (the dots would lose their identity).
        final int glyphColor = selected ? 0xFF111114 : 0xCCFFFFFF;

        if (kind == GLYPH_DOT) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            // 0.64 fraction of the half-width keeps the visible disc
            // at ~dp(7) inside the dp(11) container, matching the
            // pre-v1.3.2 dot diameter.
            c.drawCircle(cx, cy, Math.min(cx, cy) * 0.64f, p);
        } else if (kind == GLYPH_HAMBURGER) {
            p.setStyle(Paint.Style.STROKE);
            p.setColor(glyphColor);
            // Stroke + line geometry tuned so the hamburger occupies
            // ~64 % of the container (matching the dot's visual
            // footprint per the user's "small as symmetric to other
            // colour icon" feedback).
            p.setStrokeWidth(Math.max(1f, w * 0.13f));
            p.setStrokeCap(Paint.Cap.ROUND);
            float inset   = w * 0.18f;            // 64 % horizontal span
            float spacing = h * 0.22f;            // ~44 % vertical span
            c.drawLine(inset, cy - spacing, w - inset, cy - spacing, p);
            c.drawLine(inset, cy           , w - inset, cy           , p);
            c.drawLine(inset, cy + spacing, w - inset, cy + spacing, p);
        } else { // GLYPH_CC
            p.setStyle(Paint.Style.FILL);
            p.setColor(glyphColor);
            p.setTypeface(CC_GLYPH_TYPEFACE);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(h * 0.62f);
            // Vertically centre via the actual rendered glyph bounds
            // (Paint.FontMetrics centres on the typographic median,
            // which sits below the visual median of "CC" — the user
            // reported "not aligned in centre" against this rendering).
            // getTextBounds writes into the caller-owned Rect, so this
            // is allocation-free per draw.
            p.getTextBounds("CC", 0, 2, ccBounds);
            float baseline = cy + ccBounds.height() / 2f - ccBounds.bottom;
            c.drawText("CC", cx, baseline, p);
        }
    }

    /** H4B: a short message at top right, 16 px under the clock bubble, on
     *  the TvGlass TOAST glass. Drawn as a view in the launcher's own window,
     *  because Android ignores a toast's position since API 30. Never
     *  focusable, so it never takes the selection. A first line break
     *  splits it into a white title and a gray detail line. When the
     *  launcher is not in front (paused, or no window yet) it falls back to
     *  a system toast, which Android draws at its own spot, bottom center. */
    /** A normal message: the green dot. */
    private void showToast(String msg) {
        showMessage(msg, false);
    }

    /** A message that says something failed or couldn't be done: the red
     *  dot (Gabriel, 2026-11-23). */
    private void showError(String msg) {
        showMessage(msg, true);
    }

    private void showMessage(String msg, boolean error) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            uiHandler.post(() -> showMessage(msg, error));
            return;
        }
        FrameLayout host = root;
        if (uiPaused || destroyed || host == null || !host.isAttachedToWindow()) {
            hideGlassToast(false);
            if (currentToast != null) currentToast.cancel();
            currentToast = Toast.makeText(this, msg, Toast.LENGTH_SHORT);
            currentToast.show();
            return;
        }
        if (currentToast != null) { currentToast.cancel(); currentToast = null; }
        FrameLayout box = glassToast;
        if (box == null || box.getParent() != host) {
            box = buildGlassToast();
            glassToast = box;
            host.addView(box);
        }
        String[] parts = HomeGlass.splitMessage(msg);
        glassToastTitle.setText(parts[0]);
        glassToastDetail.setText(parts[1] != null ? parts[1] : "");
        glassToastDetail.setVisibility(parts[1] != null ? View.VISIBLE : View.GONE);
        if (glassToastDot != null) glassToastDot.setColor(HomeGlass.toastDotColor(error));
        box.bringToFront();
        uiHandler.removeCallbacks(glassToastHide);
        box.animate().cancel();
        if (box.getVisibility() != View.VISIBLE) {
            box.setAlpha(0f);
            box.setTranslationX(dp(24));
            box.setVisibility(View.VISIBLE);
        }
        box.animate().alpha(1f).translationX(0f).setDuration(HomeGlass.TOAST_ANIM_MS)
                .setInterpolator(SCROLL_EASE).start();
        uiHandler.postDelayed(glassToastHide, HomeGlass.TOAST_SHOW_MS);
    }

    private FrameLayout glassToast;
    private TextView glassToastTitle, glassToastDetail;
    private android.graphics.drawable.GradientDrawable glassToastDot;
    private final Runnable glassToastHide = () -> hideGlassToast(true);

    private void hideGlassToast(boolean animate) {
        uiHandler.removeCallbacks(glassToastHide);
        FrameLayout box = glassToast;
        if (box == null || box.getVisibility() != View.VISIBLE) return;
        box.animate().cancel();
        if (!animate) { box.setVisibility(View.GONE); return; }
        box.animate().alpha(0f).translationX(dp(24)).setDuration(HomeGlass.TOAST_ANIM_MS)
                .setInterpolator(SCROLL_EASE)
                .withEndAction(() -> box.setVisibility(View.GONE)).start();
    }

    /** 560 x 104 full capsule: glass, rim, a 40 px accent dot, then the
     *  title (Medium 31 px white) over the detail (Medium 25 px gray). */
    private FrameLayout buildGlassToast() {
        int w = dp(HomeGlass.TOAST_WIDTH_DP), h = dp(HomeGlass.TOAST_HEIGHT_DP);
        final float radius = h / 2f;
        final LinearLayout text = new LinearLayout(this);
        final int minH = h;
        // 104 px tall for one or two short lines; grows for text that wraps.
        // The height comes from the text alone (the blur and rim views
        // would otherwise take all the height a WRAP parent offers).
        FrameLayout box = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                FrameLayout.LayoutParams tl = (FrameLayout.LayoutParams) text.getLayoutParams();
                int tw = MeasureSpec.getSize(widthSpec) - tl.getMarginStart() - tl.getMarginEnd();
                text.measure(MeasureSpec.makeMeasureSpec(Math.max(0, tw), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                int height = Math.max(minH, text.getMeasuredHeight());
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }
        };
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, WRAP);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.topMargin = dp(HomeGlass.toastTopDp());
        lp.setMarginEnd(dp(HomeGlass.BUBBLE_END_DP));
        box.setLayoutParams(lp);
        box.setFocusable(false);
        box.setClickable(false);
        box.setId(R.id.glass_message);
        box.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        box.setClipToOutline(true);
        if (!systemWallpaper) {
            WallpaperBlurView blur = new WallpaperBlurView(this, 0f, 0f, true, radius,
                    TvGlass.LIVE_BLUR_RADIUS_PX[TvGlass.SOURCE_CARD]);
            blur.setSurface(TvGlass.TOAST);
            box.addView(blur, new FrameLayout.LayoutParams(MATCH, MATCH));
        } else {
            box.setBackgroundColor(0xE6202024);   // no wallpaper to blur
        }
        View rim = new View(this);
        // The corner radius stays the one-line capsule's (52 px), so a grown
        // box is a rounded rectangle with the same ends.
        rim.setBackground(new TvGlassRim(TvGlass.RIM_CAPSULE, radius));
        box.addView(rim, new FrameLayout.LayoutParams(MATCH, MATCH));

        View dot = new View(this);
        android.graphics.drawable.GradientDrawable disc =
                new android.graphics.drawable.GradientDrawable();
        disc.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        disc.setColor(HomeGlass.toastDotColor(false));
        glassToastDot = disc;
        dot.setBackground(disc);
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(
                dp(HomeGlass.TOAST_DOT_DP), dp(HomeGlass.TOAST_DOT_DP));
        dotLp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        dotLp.setMarginStart(dp(HomeGlass.TOAST_DOT_START_DP));
        box.addView(dot, dotLp);

        text.setOrientation(LinearLayout.VERTICAL);
        text.setGravity(Gravity.CENTER_VERTICAL);
        int padV = dp(HomeGlass.TOAST_PAD_V_DP);
        text.setPadding(0, padV, 0, padV);
        FrameLayout.LayoutParams textLp = new FrameLayout.LayoutParams(MATCH, WRAP);
        textLp.gravity = Gravity.CENTER_VERTICAL;
        textLp.setMarginStart(dp(HomeGlass.TOAST_TEXT_START_DP));
        textLp.setMarginEnd(dp(HomeGlass.TOAST_TEXT_END_DP));
        box.addView(text, textLp);
        // S3: TalkBack reads each message, as it read the system toast.
        text.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        glassToastTitle = toastLine(HomeGlass.TOAST_TITLE_SP, Color.WHITE);
        glassToastDetail = toastLine(HomeGlass.TOAST_DETAIL_SP, HomeGlass.TOAST_DETAIL_TEXT);
        text.addView(glassToastTitle);
        text.addView(glassToastDetail);
        box.setVisibility(View.GONE);
        return box;
    }

    private TextView toastLine(float sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(InterFonts.medium());
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setMaxLines(HomeGlass.TOAST_MAX_LINES);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
}
