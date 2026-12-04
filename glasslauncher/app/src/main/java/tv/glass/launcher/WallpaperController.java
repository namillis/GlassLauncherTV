package tv.glass.launcher;

import android.app.Activity;
import android.app.WallpaperManager;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.view.animation.Interpolator;
import android.view.View;
import android.widget.ImageView;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.CRC32;
import java.util.zip.CheckedOutputStream;

/**
 * Encapsulates everything wallpaper-related: bitmap loading, sub-sampling,
 * cross-fade animation, recycle-on-destroy, and SharedPreferences round-trip
 * for the user-picked URI.
 *
 * <h3>Why two stacked ImageViews?</h3>
 * The wallpaper sits in two stacked {@link ImageView}s permanently at the
 * bottom of the activity's root z-order. {@code wallpaperFront} is on top
 * (always), {@code wallpaperBack} sits below. To show a new bitmap we put
 * it on BACK then fade FRONT out — the user sees the new image revealed
 * from beneath. Once the fade ends the new bitmap is copied up to FRONT,
 * FRONT alpha returns to 1, and BACK is cleared.
 *
 * <p>Roles never swap. An earlier implementation called
 * {@code bringToFront()} on the freshly-loaded view and accidentally lifted
 * a wallpaper view ABOVE the shelf / clock / buttons, hiding the entire
 * home screen. The "front is always front" invariant prevents that
 * regression by construction.
 *
 * <h3>Cold-start snapshot cache (v1.4.0)</h3>
 * A WEBP-compressed copy of the last successfully-loaded user wallpaper
 * is kept in {@code filesDir/wallpaper.snap}. The activity calls
 * {@link #loadSnapshotSync()} synchronously from {@code buildLayout},
 * before the first frame paints — the bitmap appears in the very first
 * vsync without waiting for the multi-hundred-ms ContentResolver +
 * BitmapFactory pipeline. {@link #loadStored()} is then a no-op when
 * the snapshot pre-painted (the snapshot already represents the
 * user-picked wallpaper; re-decoding the same image and cross-fading
 * over it would read as visible flicker on every cold start).
 *
 * <p>The finished glass atlas built from the same bitmap is saved next to
 * the snapshot ({@code filesDir/wallpaper.atlas}, keyed to the snapshot's
 * CRC-32 by {@link GlassAtlasFile}), so a cold start reads it instead of
 * blurring on the UI thread. On any mismatch the atlas is built from the
 * snapshot as before and saved in the background for the next start.
 *
 * <p>Snapshots are written ONLY on a successful {@link #applyFromUri},
 * not on {@link #loadSystem}. The system path is fast on its own
 * (WallpaperManager keeps the drawable in {@code system_server} memory,
 * the call is a binder + drawable raster, ~10-30 ms) and snapshotting
 * it would introduce a "user changed system wallpaper externally"
 * staleness window we'd then have to detect and refresh. URI snapshots
 * are bulletproof because {@link #applyFromUri} is the only writer of
 * the persisted URI: a snapshot file always corresponds to that URI.
 *
 * <h3>HARDWARE bitmap config</h3>
 * Wallpaper bitmaps are decoded as {@link Bitmap.Config#HARDWARE} so the
 * pixel data lives in graphics memory (uploaded once, drawn forever) and
 * NOT on the Java heap. A 1080p wallpaper saves ~8 MB heap; a 4K
 * wallpaper saves ~32 MB. Available since API 26 (our minSdk floor
 * exactly). The conversion runs after the snapshot is written because
 * {@code Bitmap.compress} returns false on HARDWARE bitmaps — we keep
 * the ARGB intermediate just long enough to write the snapshot, then
 * promote to HARDWARE and recycle the ARGB.
 *
 * <p>Fallback: any failure of the HARDWARE conversion (rare GPU driver
 * bug, exhausted graphic-buffer pool) returns the ARGB bitmap unchanged
 * via {@link #toHardwareOrSelf} — same observable behaviour as the
 * pre-v1.4.0 code, no regression.
 *
 * <h3>Memory hygiene</h3>
 * Wallpaper bitmaps are screen-sized. This class:
 * <ul>
 *   <li>Caps decoded size at one screen of pixels (see {@link #wpDrawable}
 *       and {@link #computeSampleSize}). The pre-1.1.4 2× cap could
 *       allocate ~127 MB on a 4K panel — guaranteed OOM.</li>
 *   <li>Recycles the previous FRONT bitmap synchronously after every
 *       crossfade ends. No reliance on GC.</li>
 *   <li>Recycles both ImageViews' bitmaps explicitly on destroy.</li>
 * </ul>
 *
 * <h3>Threading</h3>
 * One single-thread {@link ThreadPoolExecutor} (with
 * {@code allowCoreThreadTimeOut(true)}) runs all decode work, gated by
 * {@link AtomicBoolean} loading flags so a rapid sequence of "system" /
 * "user" loads cannot stack up two decodes for the same target. v1.4.0
 * switched from {@link java.util.concurrent.Executors#newSingleThreadExecutor()}
 * (which kept its worker thread alive for the activity's lifetime —
 * millions of idle cycles for a thread used only during occasional
 * wallpaper changes) to a pool that lets the worker exit after the 30 s
 * keepAlive elapses; the platform recreates it on the next submit. Same
 * discipline as {@code iconExecutor} / {@code appExecutor} in the
 * activity. Cross-fade and bitmap promotion run on the UI thread.
 *
 * <p>Pulled out of {@link LauncherActivity} so the activity stops carrying
 * the wallpaper state machine. Public surface is small and lifecycle-bound:
 * {@link #loadSnapshotSync()}, {@link #loadStored()}, {@link #applyFromUri(Uri)},
 * {@link #onConfigurationChanged(int, int)}, {@link #onDestroy()}.
 */
final class WallpaperController {

    // ── Inputs from the host ──────────────────────────────────────────────
    private final Activity                host;
    private final SharedPreferences       prefs;
    private final String                  prefKeyUri;
    private final ImageView               front;
    private final ImageView               back;
    private final Interpolator            fadeEase;
    private final ToastFn                 toastFn;

    // ── Internal state ────────────────────────────────────────────────────
    private final ThreadPoolExecutor      executor;
    private final AtomicBoolean           systemLoading  = new AtomicBoolean(false);
    private final AtomicBoolean           userLoading    = new AtomicBoolean(false);
    /** Separate from {@link #userLoading} so a slideshow rotation tick and
     *  a manual wallpaper pick landing in the same few hundred ms don't
     *  silently drop one another via a shared guard. Both still funnel
     *  through the single-thread {@link #executor}, so they queue and run
     *  sequentially rather than racing. */
    private final AtomicBoolean           slideshowLoading = new AtomicBoolean(false);

    /** Volatile because the executor thread reads them inside
     *  {@link #wpDrawable} / {@link #decodeUpright}. Without volatile,
     *  weak-memory-model CPUs could observe stale zeros and produce a
     *  1 px-tall wallpaper bitmap. */
    private volatile int     screenW;
    private volatile int     screenH;
    private volatile boolean destroyed;
    /** Invalidates the plate-sized frosted copy when wallpaper pixels change. */
    private Runnable frameInvalidator;
    /** Tiny CPU-readable, already-blurred wallpaper used only on API 26–30.
     *  Replaced on the UI thread whenever wallpaper pixels change. */
    private Bitmap frostedPreview;

    /** Set true by {@link #loadSnapshotSync()} when the on-disk snapshot
     *  was successfully rendered into FRONT. {@link #loadStored()} reads
     *  this and short-circuits — re-decoding the URI when the snapshot
     *  already represents it would just re-render the same content and
     *  the resulting cross-fade reads as a flicker on every cold start. */
    private boolean snapshotPrePainted = false;

    /** Executor thread only. The bitmap {@link #writeSnapshotBestEffort} just
     *  saved, and the snapshot file's CRC-32, so {@link #createFrostedPreview}
     *  can save the atlas it builds from that bitmap under the same key. */
    private Bitmap atlasPendingSource;
    private long atlasPendingCrc;

    /** True while Android draws the system wallpaper behind the launcher.
     *  Decodes that land in this state are dropped. UI thread only. */
    private boolean suspended = false;

    // ── Frosted preview constants ────────────────────────────────────────

    /** About 240×135 at 1080p (127 KiB of Java heap). Clear tvOS-style glass
     *  needs a lighter blur than the old 160×90 frost: radius 2 at 1/8 scale
     *  is about half the old blur width on screen, so shapes behind the
     *  glass stay recognizable. */
    private static final int FROSTED_PREVIEW_DIVISOR = 8;
    private static final int FROSTED_PREVIEW_MIN_W = 120;
    private static final int FROSTED_PREVIEW_MIN_H = 68;
    // Blur radii and passes per atlas region: TvGlass.SOURCE_BOX_RADIUS / SOURCE_PASSES.

    // ── Snapshot constants ────────────────────────────────────────────────

    /** Snapshot file basename. Lives in {@link Activity#getFilesDir()},
     *  NOT {@code cacheDir}. Android's storage-low cleanup is allowed
     *  to wipe {@code cacheDir} at any time, which would defeat the
     *  whole point of a cold-start cache. {@code filesDir} is private
     *  app storage that survives across reboots. */
    private static final String SNAPSHOT_FILE = "wallpaper.snap";

    /** Temp file used during atomic snapshot writes. We write here, then
     *  rename to {@link #SNAPSHOT_FILE} so a process kill mid-write
     *  cannot leave a corrupt snapshot in place. */
    private static final String SNAPSHOT_TMP  = "wallpaper.snap.tmp";

    /** The finished glass atlas for the snapshot, keyed to it by the
     *  snapshot's CRC-32 ({@link GlassAtlasFile}), and its temp file. */
    private static final String ATLAS_FILE = "wallpaper.atlas";
    private static final String ATLAS_TMP  = "wallpaper.atlas.tmp";

    /** WEBP compression quality. 99 — deliberately NOT 100.
     *
     *  <p>The legacy {@link Bitmap.CompressFormat#WEBP} enum has a cliff:
     *  per Android's own javadoc, a quality of exactly 100 routes to
     *  the LOSSLESS encoder from API 29 (Q) onward; any value below 100
     *  stays in the lossy encoder on every API level. Lossless WebP
     *  encoding is roughly 5-10× slower than lossy on photographic
     *  content (the common case for a TV wallpaper) and needs more
     *  transient encoder workspace — directly bad news for
     *  {@link #writeSnapshotBestEffort}, which already documents OOMs
     *  on low-RAM TV boxes (1 GB Fire TV sticks, older Mi Box variants)
     *  at the OLD quality-95 lossy setting. Crossing into lossless would
     *  make both the encode-time stall (this call sits on the executor
     *  thread directly before the crossfade fires, so a slow encode
     *  delays when the user sees their new wallpaper) and the OOM risk
     *  measurably worse, on exactly the devices that can least afford
     *  it — for a quality delta nobody will see at TV viewing distance.
     *
     *  <p>99 stays safely in the lossy bucket on every API level while
     *  still resolving the actual bug report: quality-95 lossy WebP
     *  showed visible ringing / gradient banding on solid-colour
     *  wallpapers, because lossy WebP's block quantization doesn't
     *  auto-detect "this region is already flat" the way the lossless
     *  path does. Going from 95 → 99 raises the quantizer fidelity
     *  enough to eliminate that banding without crossing the lossless
     *  cliff — same code path, same try/catch, same fallback, just a
     *  different constant. */
    private static final int    SNAPSHOT_QUALITY = 99;

    /**
     * Tiny callback the host implements to surface a transient error toast
     * ("Could not load wallpaper" etc.). Kept as a single-method interface
     * so the controller doesn't depend on the activity's full surface.
     */
    interface ToastFn { void show(String msg); }

    /**
     * @param host       activity, used for {@link Activity#runOnUiThread}
     *                   and content resolver access. Snapshot of the
     *                   activity at creation time — destroy via
     *                   {@link #onDestroy()} before the activity finishes.
     * @param prefs      preferences instance to round-trip the picked URI.
     * @param prefKeyUri the SharedPreferences key under which the URI is
     *                   stored.
     * @param front      ImageView always on top of the stack (drawn last).
     * @param back       ImageView immediately below {@code front}.
     * @param screenW    initial screen width in pixels.
     * @param screenH    initial screen height in pixels.
     * @param fadeEase   interpolator for the cross-fade; the activity uses
     *                   the same easing curve as for focus animations to
     *                   keep visual vocabulary consistent.
     * @param toastFn    error-toast callback.
     */
    WallpaperController(Activity host, SharedPreferences prefs, String prefKeyUri,
                        ImageView front, ImageView back,
                        int screenW, int screenH,
                        Interpolator fadeEase, ToastFn toastFn) {
        this.host       = host;
        this.prefs      = prefs;
        this.prefKeyUri = prefKeyUri;
        this.front      = front;
        this.back       = back;
        this.screenW    = screenW;
        this.screenH    = screenH;
        this.fadeEase   = fadeEase;
        this.toastFn    = toastFn;

        // Single-thread pool with a 30 s keepAlive + core-thread timeout.
        // The previous Executors.newSingleThreadExecutor() kept its worker
        // alive for the activity's lifetime, holding ~512 KB of stack
        // through millions of idle cycles for a thread used only when
        // the user picks a wallpaper or the launcher cold-starts. The
        // pooled variant lets the worker exit after the keepAlive
        // elapses; the platform recreates it on the next submit at a
        // ~µs cost. Same discipline as iconExecutor / appExecutor in
        // the activity. ArrayBlockingQueue(4) caps the backlog (rapid
        // wallpaper-pick storms collapse via DiscardOldestPolicy — only
        // the most recent decode survives, which is what the user wants
        // anyway).
        this.executor = new ThreadPoolExecutor(
                1, 1, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(4),
                new ThreadPoolExecutor.DiscardOldestPolicy());
        this.executor.allowCoreThreadTimeOut(true);
    }

    /** Keep a local wallpaper-effect view synchronized without coupling this
     *  controller to the launcher's view hierarchy. */
    void setFrameInvalidator(Runnable invalidator) {
        frameInvalidator = invalidator;
        invalidateFrostedFrame();
    }

    /** UI-thread view of the tiny legacy glass source. Callers must not mutate it. */
    Bitmap frostedPreview() {
        return frostedPreview;
    }

    static int[] frostedPreviewSize(int screenWidth, int screenHeight) {
        return new int[] {
                Math.max(FROSTED_PREVIEW_MIN_W,
                        Math.max(1, screenWidth) / FROSTED_PREVIEW_DIVISOR),
                Math.max(FROSTED_PREVIEW_MIN_H,
                        Math.max(1, screenHeight) / FROSTED_PREVIEW_DIVISOR)
        };
    }

    /** The legacy glass source is an atlas of three pre-blurred copies, one
     *  per blur strength ({@link TvGlass#SOURCE_COARSE} etc.): about
     *  480x679 ARGB at 1080p (1.3 MB). */
    static int[] frostedAtlasSize(int screenWidth, int screenHeight) {
        int[] a = TvGlass.atlasLayout(screenWidth, screenHeight);
        return new int[] {a[0], a[1]};
    }

    private void invalidateFrostedFrame() {
        Runnable invalidator = frameInvalidator;
        if (invalidator != null) invalidator.run();
    }

    /** Refresh cached display metrics after a configuration change (HDMI
     *  swap, font scale, multi-window). Cheap; just stores the values. */
    void onConfigurationChanged(int newScreenW, int newScreenH) {
        this.screenW = newScreenW;
        this.screenH = newScreenH;
        Bitmap current = frostedPreview;
        if (current == null || current.isRecycled()) return;
        int[] size = frostedAtlasSize(newScreenW, newScreenH);
        if (current.getWidth() == size[0] && current.getHeight() == size[1]) return;
        try {
            Bitmap resized = Bitmap.createScaledBitmap(current, size[0], size[1], true);
            if (resized != current) replaceFrostedPreview(resized);
        } catch (OutOfMemoryError | RuntimeException ignored) {
            // Keep the previous tiny preview; stretching it is still a valid fallback.
        }
    }

    // ── Cold-start snapshot ──────────────────────────────────────────────

    /**
     * Synchronous attempt to render the on-disk snapshot directly into
     * FRONT. The activity calls this from {@code buildLayout} immediately
     * after the controller is constructed and the ImageViews are
     * attached, BEFORE the first vsync paints — the wallpaper appears
     * in the very first frame without waiting for the multi-hundred-ms
     * ContentResolver + BitmapFactory pipeline that
     * {@link #applyFromUri} kicks off in background.
     *
     * <p>Synchronous on the UI thread because:
     * <ol>
     *   <li>It runs during {@code onCreate} before the first vsync, so
     *       a ~30-50 ms blocking decode is invisible to the user.</li>
     *   <li>An async decode would create a window where the first frame
     *       paints with NO wallpaper, then a hundred ms later the
     *       bitmap "pops in" — which is exactly the regression the
     *       cache exists to fix.</li>
     * </ol>
     *
     * <p>The glass atlas comes from the saved atlas file when it matches
     * this snapshot; otherwise it is built here from one ARGB decode.
     *
     * <p>Sets the {@link #snapshotPrePainted} flag on success so
     * {@link #loadStored()} short-circuits its URI re-decode.
     *
     * @return {@code true} if the snapshot was rendered, {@code false}
     *         if there was no snapshot file or it failed to decode.
     */
    boolean loadSnapshotSync() {
        if (front == null || destroyed || suspended) return false;
        File f = snapshotFile();
        if (!f.exists() || f.length() == 0) return false;
        Bitmap bmp = null;
        Bitmap preview = null;
        try {
            // Read once: the bytes are both decoded and hashed (the hash keys
            // the saved glass atlas to this snapshot).
            byte[] data = Files.readAllBytes(f.toPath());
            long crc = GlassAtlasFile.crc32(data, data.length);
            boolean needAtlas = !GlassPath.liveBlur();
            if (needAtlas) preview = readAtlas(crc);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            if (needAtlas && preview == null) {
                // No usable saved atlas: decode one CPU-readable copy, build
                // the atlas from it, then promote it to HARDWARE for display.
                // The atlas is saved in the background for the next start.
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap argb = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
                preview = buildAtlas(argb);
                if (preview != null) writeAtlasInBackground(preview, crc);
                bmp = toHardwareOrSelf(argb);
            } else {
                // HARDWARE bitmap: pixel data lives in graphics memory, NOT
                // on the Java heap. ~8 MB at 1080p, ~32 MB at 4K. Available
                // since API 26 (our minSdk floor). On the rare ROM where
                // HARDWARE decode fails (returns null), we return false and
                // the caller proceeds with the URI/system path that has its
                // own ARGB_8888 fallback.
                opts.inPreferredConfig = Bitmap.Config.HARDWARE;
                bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
            }
        } catch (IOException | OutOfMemoryError ignored) {
            // Snapshot is unreadable (corrupt mid-write, FS error, etc.).
            // Delete it so the next run regenerates from URI/system path
            // instead of repeatedly hitting the same bad bytes.
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            //noinspection ResultOfMethodCallIgnored
            atlasFile().delete();
        }
        if (bmp == null) {
            if (preview != null && !preview.isRecycled()) preview.recycle();
            return false;
        }
        front.setImageBitmap(bmp);
        front.setAlpha(1f);
        if (preview != null) replaceFrostedPreview(preview);
        else invalidateFrostedFrame();
        snapshotPrePainted = true;
        return true;
    }

    /** Apply the user-picked URI if one is stored, otherwise fall back to
     *  the system wallpaper. Single entry point used at activity create.
     *
     *  <p>Short-circuits when the snapshot was already pre-painted by
     *  {@link #loadSnapshotSync()} — the snapshot represents the
     *  user-picked wallpaper and re-decoding the same URI here would
     *  just kick off a 200-500 ms decode + cross-fade visible as a
     *  flicker on every cold start. */
    void loadStored() {
        if (snapshotPrePainted) return;
        String uri = prefs.getString(prefKeyUri, null);
        if (uri != null) applyFromUri(Uri.parse(uri));
        else             loadSystem();
    }

    /** Load the device's current system wallpaper into FRONT. No-op if a
     *  system load is already in flight. System wallpaper is NOT
     *  snapshotted (see class javadoc — it's already fast and snapshotting
     *  introduces a staleness window we'd have to detect). */
    void loadSystem() {
        if (!systemLoading.compareAndSet(false, true)) return;
        executor.execute(() -> {
            Bitmap bmp = null;
            try {
                Drawable d = WallpaperManager.getInstance(host).getDrawable();
                if (d != null) bmp = wpDrawable(d);
            } catch (Exception | OutOfMemoryError ignored) {
                // WallpaperManager throws SecurityException on Android TV
                // ROMs that strip the active-home implicit grant. Fall
                // through with bmp == null — the cross-fade just no-ops.
                //
                // OutOfMemoryError catch added in v1.4.4: wpDrawable
                // allocates a screen-sized ARGB_8888 bitmap which can
                // OOM on memory-constrained TV boxes (1 GB-RAM Fire TV
                // sticks, older Mi Box variants). Without this catch
                // the OOM propagates out of the executor task, kills
                // the wallpaper worker thread, and the wallpaper never
                // appears for the rest of the session.
            }
            final Bitmap preview = createFrostedPreview(bmp);
            // Promote the ARGB to HARDWARE for display. The ARGB is
            // recycled inside the helper on success.
            final Bitmap fb = toHardwareOrSelf(bmp);
            systemLoading.set(false);
            if (!destroyed) {
                host.runOnUiThread(() -> {
                    if (preview != null) replaceFrostedPreview(preview);
                    if (fb != null) crossfade(fb);
                });
            } else if (preview != null && !preview.isRecycled()) {
                preview.recycle();
            }
        });
    }

    /**
     * Decode a content URI on the background executor, sub-sample as
     * needed to stay within one screen of pixels, and cross-fade onto
     * FRONT. On success the URI is persisted so the activity's next
     * cold-start applies it, AND the decoded bitmap is written to the
     * snapshot file so the next cold start can render it instantly.
     * On decode failure, falls back to the system wallpaper and
     * surfaces a toast.
     */
    void applyFromUri(Uri uri) {
        decodeAndCrossfade(uri, true);
    }

    /**
     * Decode and cross-fade exactly like {@link #applyFromUri}, but
     * skip the snapshot write and the prefs update. Used by the
     * slideshow rotation: writing a screen-sized WebP on every tick
     * wastes I/O and encoder memory (the snapshot's only purpose is
     * instant cold-start paint, and the last manually-picked wallpaper
     * is already persisted). The user-pick path still calls
     * {@link #applyFromUri} so the snapshot stays current.
     */
    void crossfadeUri(Uri uri) {
        decodeAndCrossfade(uri, false);
    }

    /** Shared implementation for {@link #applyFromUri} and
     *  {@link #crossfadeUri}. {@code persist} controls whether the URI
     *  is saved to prefs and the snapshot file is written. */
    private void decodeAndCrossfade(Uri uri, boolean persist) {
        final AtomicBoolean guard = persist ? userLoading : slideshowLoading;
        if (!guard.compareAndSet(false, true)) return;
        executor.execute(() -> {
            Bitmap argb = null;
            try {
                argb = decodeUpright(uri);
                if (argb == null) {
                    // Not an image we can read (or HEIC below API 28): skip it
                    // quietly. Must reset the SAME guard decodeAndCrossfade
                    // acquired above, not unconditionally userLoading, or a
                    // slideshow tick on a bad file would leave
                    // slideshowLoading stuck and stop the rotation.
                    guard.set(false);
                    return;
                }
            } catch (Exception | OutOfMemoryError ignored) {
                argb = null;
            }
            // High-quality downscale + center-crop to the exact panel size.
            if (argb != null) argb = scaleToScreenCrop(argb);
            // Snapshot write only on user-picks, not slideshow rotation.
            // Slideshow rotation would write a screen-sized WebP on every
            // tick — wasted I/O and encoder heap. The snapshot's only job
            // is instant cold-start paint of the last user-chosen image.
            if (persist && argb != null && !destroyed) writeSnapshotBestEffort(argb);
            final Bitmap preview = createFrostedPreview(argb);
            // Promote to HARDWARE for display.
            final Bitmap fb = toHardwareOrSelf(argb);
            guard.set(false);
            if (!destroyed) {
                host.runOnUiThread(() -> {
                    if (preview != null) replaceFrostedPreview(preview);
                    if (fb != null) {
                        crossfade(fb);
                        if (persist) prefs.edit().putString(prefKeyUri, uri.toString()).apply();
                    } else if (persist) {
                        // Only a user-initiated pick falls back to the system
                        // wallpaper / surfaces a toast on decode failure. A
                        // slideshow-rotation failure (one bad, deleted, or
                        // permission-revoked photo) must not evict the user's
                        // chosen folder wallpaper or pop a toast during an
                        // unattended rotation — just skip this tick; the next
                        // interval tries the next image.
                        if (toastFn != null) {
                            toastFn.show(host.getString(R.string.toast_wallpaper_load_failed));
                        }
                        loadSystem();
                    }
                });
            } else if (preview != null && !preview.isRecycled()) {
                preview.recycle();
            }
        });
    }

    /** Reset the user-loading guard. Used by the activity when the system
     *  wallpaper picker returned a result and we need to allow a fresh
     *  load even if a previous one was still flagged in-flight. */
    void resetUserLoadingGuard() { userLoading.set(false); }

    /**
     * Tear down: shut the executor, recycle held bitmaps, drop view refs.
     * Idempotent — safe to call from {@code onDestroy} after the activity
     * has already cleaned up its own view tree.
     *
     * <p>Equivalent to calling {@link #beginShutdown()} immediately
     * followed by {@link #awaitShutdown(long)} with a 300 ms budget,
     * then {@link #releaseBitmaps()}. Prefer the multi-phase API in
     * callers that need to overlap shutdowns of several executors so
     * the wall-clock cap is shared.
     */
    void onDestroy() {
        beginShutdown();
        awaitShutdown(300);
        releaseBitmaps();
    }

    /**
     * Phase 1 of a parallel shutdown: flip the destroyed flag and call
     * {@code shutdown()} on the wallpaper executor. Returns immediately.
     * Pair with {@link #awaitShutdown(long)} to bound the wait, and with
     * {@link #releaseBitmaps()} to free the held bitmaps and drawable
     * references on the ImageViews.
     *
     * <p>Idempotent — safe to call multiple times.
     */
    void beginShutdown() {
        destroyed = true;
        try { executor.shutdown(); }
        catch (Throwable ignored) { /* best-effort */ }
    }

    /**
     * Phase 2 of a parallel shutdown: wait up to {@code timeoutMs} for
     * the wallpaper decode (if any) to complete, then force-stop with
     * {@code shutdownNow}. Pair with {@link #beginShutdown()} so the
     * wall-clock cap is shared across multiple executors.
     */
    void awaitShutdown(long timeoutMs) {
        try {
            if (timeoutMs > 0) executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            try { executor.shutdownNow(); }
            catch (Throwable ignored) { /* best-effort */ }
        }
    }

    /**
     * Phase 3 of a parallel shutdown: recycle the bitmaps held by the
     * two ImageViews and clear their drawable references. Safe to call
     * after {@link #awaitShutdown(long)} so any pending UI runnable from
     * an in-flight cross-fade has had a chance to land first (those
     * runnables short-circuit on {@code destroyed} so order is not
     * strictly required, but the released-then-set sequence avoids any
     * window where a recycled bitmap is still referenced by an
     * ImageView's drawable).
     */
    void releaseBitmaps() {
        recycleImageViewBitmap(front);
        recycleImageViewBitmap(back);
        if (front != null) front.setImageDrawable(null);
        if (back  != null) back .setImageDrawable(null);
        Bitmap preview = frostedPreview;
        frostedPreview = null;
        invalidateFrostedFrame();
        if (preview != null && !preview.isRecycled()) preview.recycle();
        frameInvalidator = null;
    }

    /** Drop the shown wallpaper and glass preview and ignore further decodes
     *  until {@link #resume()}. Used while Android draws the system
     *  wallpaper. Bitmaps are recycled a frame later, after the views have
     *  let go of them. */
    void suspend() {
        suspended = true;
        snapshotPrePainted = false;
        if (front == null || back == null) return;
        front.animate().cancel();
        back.animate().cancel();
        front.animate().setUpdateListener(null);
        final Bitmap frontBmp = bitmapOf(front);
        final Bitmap backBmp = bitmapOf(back);
        front.setImageDrawable(null);
        back.setImageDrawable(null);
        front.setAlpha(1f);
        final Bitmap preview = frostedPreview;
        frostedPreview = null;
        invalidateFrostedFrame();
        front.postOnAnimation(() -> {
            if (frontBmp != null && !frontBmp.isRecycled()) frontBmp.recycle();
            if (backBmp != null && backBmp != frontBmp && !backBmp.isRecycled()) backBmp.recycle();
            if (preview != null && !preview.isRecycled()) preview.recycle();
        });
    }

    /** Accept decodes again after {@link #suspend()}. The caller decides what
     *  to show next ({@link #loadStored()} or a slideshow image). */
    void resume() {
        suspended = false;
    }

    private static Bitmap bitmapOf(ImageView iv) {
        Drawable d = iv.getDrawable();
        return d instanceof BitmapDrawable ? ((BitmapDrawable) d).getBitmap() : null;
    }

    // ── Internals ─────────────────────────────────────────────────────────

    /** Build the tiny blurred glass source while a CPU-readable wallpaper
     *  bitmap already exists. Never call this with a HARDWARE bitmap. */
    private Bitmap createFrostedPreview(Bitmap source) {
        // Executor thread. A snapshot just written from this very bitmap
        // (writeSnapshotBestEffort) gets its atlas saved next to it.
        boolean saveForSnapshot = source != null && source == atlasPendingSource;
        atlasPendingSource = null;
        Bitmap atlas = buildAtlas(source);
        if (saveForSnapshot && atlas != null && !destroyed) writeAtlas(atlas, atlasPendingCrc);
        return atlas;
    }

    private Bitmap buildAtlas(Bitmap source) {
        if (GlassPath.liveBlur()
                || source == null || source.isRecycled()
                || source.getConfig() == Bitmap.Config.HARDWARE) return null;
        try {
            return rasterAndBlurPreview(source, screenW, screenH);
        } catch (OutOfMemoryError | RuntimeException ignored) {
            return null;
        }
    }

    /** One atlas holding the wallpaper at 1/8 and twice at 1/4 of the screen,
     *  each box-blurred to its surface's sigma (see {@link TvGlass}). The
     *  1/4 copies are drawn from the source first; the 1/8 copy is drawn from
     *  the sharp 1/4 copy, so no step shrinks by more than 2x per axis
     *  beyond the decoder's own power-of-two sampling. */
    private static Bitmap rasterAndBlurPreview(Bitmap source, int screenWidth, int screenHeight) {
        int[] atlas = TvGlass.atlasLayout(screenWidth, screenHeight);
        Bitmap out = Bitmap.createBitmap(atlas[0], atlas[1], Bitmap.Config.ARGB_8888);
        Canvas outCanvas = new Canvas(out);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        int[] fine = TvGlass.region(TvGlass.SOURCE_CARD, screenWidth, screenHeight);
        Bitmap sharp = scaledCopy(source, fine[2] - fine[0], fine[3] - fine[1], paint);
        try {
            for (int s = TvGlass.SOURCE_COARSE; s <= TvGlass.SOURCE_CARD; s++) {
                int[] r = TvGlass.region(s, screenWidth, screenHeight);
                Bitmap part = scaledCopy(sharp, r[2] - r[0], r[3] - r[1], paint);
                LegacyGridBlur.apply(part, TvGlass.SOURCE_BOX_RADIUS[s], TvGlass.SOURCE_PASSES[s]);
                outCanvas.drawBitmap(part, r[0], r[1], null);
                // Repeat the region's edge rows into the gap below it, so
                // filtering at its bottom edge never reads transparent pixels.
                for (int g = 1; g <= TvGlass.ATLAS_GAP && r[3] + g <= atlas[1]; g++) {
                    outCanvas.drawBitmap(part, new Rect(0, part.getHeight() - 1,
                            part.getWidth(), part.getHeight()),
                            new Rect(r[0], r[3] - 1 + g, r[2], r[3] + g), null);
                }
                if (part != sharp) part.recycle();
            }
        } finally {
            sharp.recycle();
        }
        return out;
    }

    /** Bilinear scale, halving first while the source is more than 2x the
     *  target, so a 4x or 8x shrink averages every pixel instead of
     *  sampling one in four (aliasing). */
    private static Bitmap scaledCopy(Bitmap source, int width, int height, Paint paint) {
        if (source.getWidth() > width * 2 && source.getHeight() > height * 2) {
            Bitmap half = scaledCopy(source, source.getWidth() / 2, source.getHeight() / 2, paint);
            try {
                return scaledCopy(half, width, height, paint);
            } finally {
                half.recycle();
            }
        }
        Bitmap copy = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Matrix matrix = new Matrix();
        matrix.setScale((float) width / source.getWidth(),
                (float) height / source.getHeight());
        new Canvas(copy).drawBitmap(source, matrix, paint);
        return copy;
    }

    // ── Saved glass atlas ────────────────────────────────────────────────

    /** The atlas saved for the snapshot whose bytes hash to {@code snapshotCrc},
     *  or null when there is none for it at the current screen size. */
    private Bitmap readAtlas(long snapshotCrc) {
        int[] size = frostedAtlasSize(screenW, screenH);
        byte[] pixels = GlassAtlasFile.read(atlasFile(), snapshotCrc, size[0], size[1]);
        if (pixels == null) return null;
        try {
            Bitmap atlas = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
            atlas.copyPixelsFromBuffer(ByteBuffer.wrap(pixels));
            return atlas;
        } catch (OutOfMemoryError | RuntimeException e) {
            return null;
        }
    }

    /** Raw pixel bytes of an ARGB_8888 atlas, or null for any other layout. */
    private static byte[] atlasPixels(Bitmap atlas) {
        if (atlas == null || atlas.isRecycled()
                || atlas.getConfig() != Bitmap.Config.ARGB_8888
                || atlas.getByteCount() != atlas.getWidth() * atlas.getHeight() * 4) return null;
        try {
            byte[] pixels = new byte[atlas.getByteCount()];
            atlas.copyPixelsToBuffer(ByteBuffer.wrap(pixels));
            return pixels;
        } catch (OutOfMemoryError | RuntimeException e) {
            return null;
        }
    }

    /** Save an atlas for the snapshot hashed to {@code snapshotCrc}. Call on
     *  the executor thread. */
    private void writeAtlas(Bitmap atlas, long snapshotCrc) {
        byte[] pixels = atlasPixels(atlas);
        if (pixels != null) writeAtlas(pixels, atlas.getWidth(), atlas.getHeight(), snapshotCrc);
    }

    private void writeAtlas(byte[] pixels, int width, int height, long snapshotCrc) {
        if (host.getFilesDir() == null) return;
        GlassAtlasFile.write(atlasFile(), atlasTmpFile(), snapshotCrc, width, height, pixels);
    }

    /** Cold-start fallback: the atlas was just built on the UI thread, so
     *  copy its pixels here and save them on the executor for next time. */
    private void writeAtlasInBackground(Bitmap atlas, long snapshotCrc) {
        final byte[] pixels = atlasPixels(atlas);
        if (pixels == null) return;
        final int width = atlas.getWidth(), height = atlas.getHeight();
        try {
            executor.execute(() -> {
                if (!destroyed) writeAtlas(pixels, width, height, snapshotCrc);
            });
        } catch (RuntimeException ignored) {
            // Executor already shut down; the next cold start rebuilds it.
        }
    }

    /** Swap the preview on the UI thread and defer recycling until the next
     *  frame so no display list can still reference the previous pixels. */
    private void replaceFrostedPreview(Bitmap next) {
        if (next == null) return;
        if (destroyed || suspended) {
            if (!next.isRecycled()) next.recycle();
            return;
        }
        Bitmap old = frostedPreview;
        frostedPreview = next;
        invalidateFrostedFrame();
        if (old == null || old == next || old.isRecycled()) return;
        Runnable recycle = () -> {
            if (!old.isRecycled()) old.recycle();
        };
        if (front != null && front.isAttachedToWindow()) front.postOnAnimation(recycle);
        else recycle.run();
    }

    /** Cross-fade implementation. See class-level javadoc for the role
     *  invariant ("front is always front"). */
    private void crossfade(Bitmap fb) {
        // Defensive top-of-method destroyed check. The
        // {@link #applyFromUri} / {@link #loadSystem} executor bodies
        // wrap their {@code runOnUiThread} post in {@code if (!destroyed)},
        // but the destroy can race AFTER the post is scheduled and BEFORE
        // its runnable runs. Without this guard we'd kick off an animation
        // on a destroyed controller — harmless today (the {@code withEndAction}
        // re-checks {@code destroyed}), but a future refactor could
        // introduce per-frame work that wasn't expecting a dead view. The
        // belt-and-braces guard here keeps the contract "no animation
        // starts after destroy" explicit.
        if (destroyed) return;
        if (front == null || back == null || fb == null) return;
        if (suspended) {
            if (!fb.isRecycled()) fb.recycle();
            return;
        }
        boolean coldStart = front.getDrawable() == null;
        if (coldStart) {
            front.setImageBitmap(fb);
            front.setAlpha(1f);
            invalidateFrostedFrame();
            return;
        }
        // Cancel any in-flight fade so rapid wallpaper changes don't leave
        // a half-faded view on screen.
        front.animate().cancel();
        back.animate().cancel();

        // Capture the bitmap currently on FRONT so we can recycle it after
        // promotion. Skip recycle if it happens to be the same instance as
        // the new bitmap (wallpaper observer resending the same drawable).
        final Bitmap oldBmp;
        Drawable oldDrawable = front.getDrawable();
        if (oldDrawable instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) oldDrawable).getBitmap();
            oldBmp = (b != null && !b.isRecycled() && b != fb) ? b : null;
        } else {
            oldBmp = null;
        }
        // Recycle the bitmap that was on BACK before the previous swap (if
        // any). After a previous cross-fade we cleared BACK's drawable to
        // null but didn't recycle its bitmap; do it now before reusing the
        // slot. In steady state this is a no-op.
        //
        // Recycle DEFERRED via {@link View#postOnAnimation} so it runs on
        // the next animation frame, AFTER the {@code back.setImageBitmap}
        // below has been applied to BACK's display list. Recycling
        // synchronously here would invalidate a bitmap whose pixels are
        // still queued for the current frame's draw — on SkiaGL TV ROMs
        // this surfaces as {@code RuntimeException: Canvas: trying to use
        // a recycled bitmap}, killing the launcher mid-cross-fade.
        Drawable oldBackDrawable = back.getDrawable();
        if (oldBackDrawable instanceof BitmapDrawable) {
            final Bitmap bRef = ((BitmapDrawable) oldBackDrawable).getBitmap();
            if (bRef != null && !bRef.isRecycled() && bRef != fb && bRef != oldBmp) {
                back.postOnAnimation(() -> {
                    if (!bRef.isRecycled()) bRef.recycle();
                });
            }
        }
        back.setImageBitmap(fb);
        back.setAlpha(1f);
        invalidateFrostedFrame();
        front.animate()
                .alpha(0f)
                .setDuration(200)
                .setInterpolator(fadeEase)
                .setUpdateListener(animation -> invalidateFrostedFrame())
                .withEndAction(() -> {
                    if (destroyed) return;
                    // Promote the new bitmap up to FRONT. Role/z-order
                    // unchanged: front is still on top, back is still below.
                    front.setImageBitmap(fb);
                    front.setAlpha(1f);
                    back.setImageDrawable(null);
                    back.setAlpha(1f);
                    front.animate().setUpdateListener(null);
                    invalidateFrostedFrame();
                    // Defer the recycle to the next animation frame so
                    // FRONT's display list has already been rebuilt with
                    // {@code fb} before the previous bitmap's pixels are
                    // freed. {@code setImageBitmap} only flags the view
                    // as dirty (calls invalidate); the actual display-list
                    // refresh happens at the next vsync. Recycling here
                    // synchronously could free pixels that are still being
                    // sampled by the in-flight frame on hardware-accelerated
                    // pipelines — same shape of crash as the BACK recycle
                    // above, just on the FRONT side.
                    if (oldBmp != null && !oldBmp.isRecycled()) {
                        front.postOnAnimation(() -> {
                            if (!oldBmp.isRecycled()) oldBmp.recycle();
                        });
                    }
                })
                .start();
    }

    /** Rasterise a wallpaper drawable, capped at one screen's worth of
     *  pixels. The {@link ImageView} is sized to the screen and uses
     *  {@code CENTER_CROP}, so anything larger gives no visible benefit
     *  and just risks OOM on 4K TVs. Returned bitmap is ARGB_8888 —
     *  callers that want HARDWARE config promote via
     *  {@link #toHardwareOrSelf}. */
    private Bitmap wpDrawable(Drawable d) {
        int sw = screenW, sh = screenH;
        int w = d.getIntrinsicWidth()  > 0 ? Math.min(d.getIntrinsicWidth(),  sw) : sw;
        int h = d.getIntrinsicHeight() > 0 ? Math.min(d.getIntrinsicHeight(), sh) : sh;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, w, h);
        d.draw(new Canvas(bmp));
        return bmp;
    }

    /**
     * Decode {@code uri} upright, at about the smallest size that still
     * covers the screen, as a software ARGB bitmap (the snapshot needs
     * {@code compress}, which HARDWARE refuses; {@link #toHardwareOrSelf}
     * promotes it for display later). {@link #scaleToScreenCrop} then
     * crops it to the panel, so a normal landscape photo looks as before
     * (audit F9, perf F3).
     *
     * <p>API 28+: {@code ImageDecoder}, which applies the EXIF rotation,
     * reads HEIC, and decodes straight to the target size. Below 28:
     * {@code BitmapFactory} with a power-of-two sample plus density scaling
     * to the same target, then the EXIF rotation by hand. A 3000x2000 photo
     * on a 1080p panel decodes at about 1920x1280 instead of full size.
     *
     * @return {@code null} when the file has no readable image (not an
     *         image, or HEIC below API 28, which BitmapFactory can't read)
     * @throws IOException or OutOfMemoryError when the decode itself fails
     */
    // Platform ExifInterface is fine at minSdk 26; there is no androidx dependency.
    @android.annotation.SuppressLint("ExifInterface")
    private Bitmap decodeUpright(Uri uri) throws IOException {
        final int sw = screenW, sh = screenH;
        android.content.ContentResolver cr = host.getContentResolver();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return android.graphics.ImageDecoder.decodeBitmap(
                        android.graphics.ImageDecoder.createSource(cr, uri),
                        (decoder, info, source) -> {
                            decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                            // The reported size is already upright.
                            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                            int[] t = coverSize(w, h, sw, sh);
                            if (t[0] != w || t[1] != h) decoder.setTargetSize(t[0], t[1]);
                        });
            } catch (android.graphics.ImageDecoder.DecodeException e) {
                return null;   // not an image it can read
            }
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        try (InputStream is = cr.openInputStream(uri)) {
            BitmapFactory.decodeStream(is, null, opts);
        }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;
        int orientation = android.media.ExifInterface.ORIENTATION_NORMAL;
        try (InputStream is = cr.openInputStream(uri)) {
            if (is != null) {
                orientation = new android.media.ExifInterface(is).getAttributeInt(
                        android.media.ExifInterface.TAG_ORIENTATION,
                        android.media.ExifInterface.ORIENTATION_NORMAL);
            }
        } catch (IOException | RuntimeException ignored) { /* no EXIF: keep as is */ }
        // Work in the file's own axes: the screen as the photo sees it.
        boolean swap = exifSwapsAxes(orientation);
        int tw = swap ? sh : sw, th = swap ? sw : sh;
        int ss = computeSampleSizeAtLeast(opts.outWidth, opts.outHeight, tw, th);
        int[] t = coverSize(opts.outWidth / ss, opts.outHeight / ss, tw, th);
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = ss;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        if (t[0] < opts.outWidth / ss) {
            // BitmapFactory scales by inTargetDensity / inDensity.
            opts.inScaled = true;
            opts.inDensity = opts.outWidth / ss;
            opts.inTargetDensity = t[0];
        }
        Bitmap argb;
        try (InputStream is = cr.openInputStream(uri)) {
            argb = is != null ? BitmapFactory.decodeStream(is, null, opts) : null;
        }
        if (argb == null) throw new IOException("decode failed");
        // The density trick tags the bitmap with inTargetDensity; drop it so
        // nothing downstream rescales it as if it were a resource.
        argb.setDensity(Bitmap.DENSITY_NONE);
        Matrix m = exifMatrix(orientation);
        if (m == null) return argb;
        Bitmap upright = Bitmap.createBitmap(argb, 0, 0, argb.getWidth(), argb.getHeight(), m, true);
        if (upright != argb) argb.recycle();
        return upright;
    }

    /**
     * The size that keeps {@code srcW x srcH}'s aspect and covers
     * {@code screenW x screenH} on both axes with the least pixels, never
     * larger than the source. Pure, for tests.
     */
    static int[] coverSize(int srcW, int srcH, int screenW, int screenH) {
        if (srcW <= 0 || srcH <= 0 || screenW <= 0 || screenH <= 0) return new int[]{srcW, srcH};
        double scale = Math.max((double) screenW / srcW, (double) screenH / srcH);
        if (scale >= 1.0) return new int[]{srcW, srcH};
        int w = Math.max(screenW, (int) Math.ceil(srcW * scale));
        int h = Math.max(screenH, (int) Math.ceil(srcH * scale));
        return new int[]{Math.min(w, srcW), Math.min(h, srcH)};
    }

    /** Whether an EXIF orientation turns the photo a quarter turn, so its
     *  width and height trade places. Pure, for tests. */
    @android.annotation.SuppressLint("ExifInterface")
    static boolean exifSwapsAxes(int orientation) {
        switch (orientation) {
            case android.media.ExifInterface.ORIENTATION_TRANSPOSE:
            case android.media.ExifInterface.ORIENTATION_ROTATE_90:
            case android.media.ExifInterface.ORIENTATION_TRANSVERSE:
            case android.media.ExifInterface.ORIENTATION_ROTATE_270:
                return true;
            default:
                return false;
        }
    }

    /** The transform that shows a photo with this EXIF orientation upright,
     *  or {@code null} when it already is. */
    @android.annotation.SuppressLint("ExifInterface")
    private static Matrix exifMatrix(int orientation) {
        Matrix m = new Matrix();
        switch (orientation) {
            case android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.setScale(-1, 1); break;
            case android.media.ExifInterface.ORIENTATION_ROTATE_180:      m.setRotate(180); break;
            case android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL:   m.setScale(1, -1); break;
            case android.media.ExifInterface.ORIENTATION_TRANSPOSE:
                m.setRotate(90); m.postScale(-1, 1); break;
            case android.media.ExifInterface.ORIENTATION_ROTATE_90:       m.setRotate(90); break;
            case android.media.ExifInterface.ORIENTATION_TRANSVERSE:
                m.setRotate(-90); m.postScale(-1, 1); break;
            case android.media.ExifInterface.ORIENTATION_ROTATE_270:      m.setRotate(-90); break;
            default: return null;
        }
        return m;
    }

    /**
     * Largest power-of-two sub-sample that keeps the decoded bitmap at or
     * ABOVE the screen on BOTH axes, so the follow-up {@link #scaleToScreenCrop}
     * downscales it (high-quality, bilinear-filtered) instead of the bitmap
     * being UPSCALED by the {@code CENTER_CROP} ImageView.
     *
     * <p>This fixes the "wallpaper looks blurry when set, and a 4K source
     * looks WORSE than a native-1080p one" report. The previous
     * {@link #computeSampleSize} stopped halving the moment the bitmap fit
     * UNDER the screen — so any source between 1x and 2x the screen (a
     * 2560x1440 image on a 1080p panel, or any 4K-ish source whose pixels
     * aren't an exact 2x multiple of the panel) decoded to a SUB-screen
     * bitmap that the ImageView then stretched back up, visibly soft. By
     * decoding at the smallest power-of-two that is still >= the screen we
     * guarantee the source is never upscaled; {@link #scaleToScreenCrop}
     * then bakes a pixel-exact, screen-sized result.
     *
     * <p>Package-private + static so it is exercised by JVM unit tests.
     */
    static int computeSampleSizeAtLeast(int srcW, int srcH, int screenW, int screenH) {
        if (screenW <= 0 || screenH <= 0 || srcW <= 0 || srcH <= 0) return 1;
        int ss = 1;
        // Double only while the NEXT step would still leave BOTH axes >= the
        // screen. The 0x8000 guard mirrors computeSampleSize's safety cap.
        while (srcW / (ss * 2) >= screenW && srcH / (ss * 2) >= screenH && ss < 0x8000) ss *= 2;
        return ss;
    }

    /**
     * Scale + center-crop an ARGB bitmap to exactly {@code screenW x screenH}
     * with bilinear filtering — the same geometry the {@code CENTER_CROP}
     * ImageView would apply, but BAKED so the displayed bitmap is pixel-exact
     * to the panel (no GPU upscale, hence no blur) and screen-sized (the
     * smallest possible graphics-memory footprint, and the smallest snapshot
     * on disk). The input is recycled on success.
     *
     * <p>Returns the input unchanged when it is already exactly screen-sized
     * (no needless copy) or if the allocation fails — in the fallback the
     * ImageView's own CENTER_CROP still displays it correctly, matching the
     * pre-fix behaviour.
     */
    private Bitmap scaleToScreenCrop(Bitmap src) {
        if (src == null) return null;
        int sw = screenW, sh = screenH;
        if (sw <= 0 || sh <= 0) return src;
        int bw = src.getWidth(), bh = src.getHeight();
        if (bw <= 0 || bh <= 0) return src;
        if (bw == sw && bh == sh) return src;   // already exact — skip the copy
        try {
            Bitmap out = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            float scale = Math.max((float) sw / bw, (float) sh / bh);
            float dx = (sw - bw * scale) * 0.5f;
            float dy = (sh - bh * scale) * 0.5f;
            Matrix m = new Matrix();
            m.setScale(scale, scale);
            m.postTranslate(dx, dy);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
            c.drawBitmap(src, m, p);
            if (!src.isRecycled()) src.recycle();
            return out;
        } catch (OutOfMemoryError | RuntimeException e) {
            return src;   // fall back to the un-cropped bitmap (ImageView CENTER_CROP)
        }
    }

    /**
     * Pure function — sub-sampling factor (1, 2, 4, 8, …) for an image of
     * {@code srcW × srcH} pixels rendered into an {@code screenW × screenH}
     * viewport with {@code CENTER_CROP}. Loop halves while EITHER axis
     * still exceeds the screen, with a {@code 0x8000} safety cap so a
     * pathological input (zero or near-zero screen dim) cannot infinite-
     * loop. Package-private and static so it can be exercised by JVM
     * unit tests — see {@code WallpaperControllerSampleSizeTest}, which
     * pins the 1.1.4 panorama-OOM regression.
     */
    static int computeSampleSize(int srcW, int srcH, int screenW, int screenH) {
        int ss = 1;
        while ((srcH / ss > screenH || srcW / ss > screenW) && ss < 0x8000) ss *= 2;
        return ss;
    }

    /** Recycle the bitmap currently held by an ImageView, if any. Used on
     *  destroy to free wallpaper memory immediately rather than waiting
     *  for GC. The caller must clear the ImageView's drawable reference
     *  right after, so no consumer holds a live reference to the bitmap
     *  when this returns. */
    private static void recycleImageViewBitmap(View iv) {
        if (!(iv instanceof ImageView)) return;
        Drawable d = ((ImageView) iv).getDrawable();
        if (d instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) d).getBitmap();
            if (b != null && !b.isRecycled()) b.recycle();
        }
    }

    /** Promote an ARGB bitmap to {@link Bitmap.Config#HARDWARE} for
     *  display, recycling the original on success. Returns the input
     *  unchanged if the platform fails the conversion (rare GPU driver
     *  bug) so the caller's contract — "this method returns a bitmap
     *  ready to setImageBitmap" — is preserved. The fallback path
     *  matches the pre-v1.4.0 behaviour exactly: ARGB bitmap on
     *  ImageView, no regression. */
    private static Bitmap toHardwareOrSelf(Bitmap argb) {
        if (argb == null) return null;
        if (argb.getConfig() == Bitmap.Config.HARDWARE) return argb;
        try {
            Bitmap hw = argb.copy(Bitmap.Config.HARDWARE, false);
            if (hw != null) {
                argb.recycle();
                return hw;
            }
        } catch (Throwable ignored) {
            // GPU-side failure — fall through and return the ARGB as-is.
            // ImageView accepts both configs; user sees no difference
            // beyond the ~8-32 MB of Java heap we didn't save.
        }
        return argb;
    }

    /** Path to the snapshot file on internal storage. Cheap: filesDir is
     *  cached by the platform's Context. */
    private File snapshotFile() {
        return new File(host.getFilesDir(), SNAPSHOT_FILE);
    }

    /** Path to the snapshot temp file for atomic write. */
    private File snapshotTmpFile() {
        return new File(host.getFilesDir(), SNAPSHOT_TMP);
    }

    /**
     * Atomically write an ARGB bitmap to the snapshot file. Best-effort:
     * any failure leaves the existing snapshot (if any) untouched and
     * silently returns. Snapshots are pure optimisation; their absence
     * just means the next cold start does a full URI decode.
     *
     * <p>Atomicity: write to {@code wallpaper.snap.tmp}, then rename to
     * {@code wallpaper.snap}. A process kill mid-compress leaves only
     * the tmp file behind (which {@link #loadSnapshotSync} ignores by
     * looking only at the canonical name). A failed rename leaves the
     * tmp file leaked — best-effort delete on the failure path so it
     * doesn't accumulate across crashes.
     *
     * <p>Caller MUST pass an ARGB-style config (not HARDWARE) — the
     * legacy {@link Bitmap#compress} returns false on HARDWARE bitmaps
     * because their pixels are in graphics memory and not addressable
     * from the encoder.
     */
    private void writeSnapshotBestEffort(Bitmap argb) {
        if (argb == null || argb.isRecycled()) return;
        if (argb.getConfig() == Bitmap.Config.HARDWARE) return;
        File dir = host.getFilesDir();
        if (dir == null) return;
        // The wallpaper is changing: the saved atlas belongs to the old one.
        //noinspection ResultOfMethodCallIgnored
        atlasFile().delete();
        File tmp  = snapshotTmpFile();
        File dest = snapshotFile();
        boolean wrote = false;
        CRC32 crc = new CRC32();
        try (BufferedOutputStream out = new BufferedOutputStream(
                new CheckedOutputStream(new FileOutputStream(tmp), crc))) {
            //noinspection deprecation -- WEBP enum is the only choice on minSdk 26;
            // WEBP_LOSSY/LOSSLESS require API 30+.
            wrote = argb.compress(Bitmap.CompressFormat.WEBP, SNAPSHOT_QUALITY, out);
        } catch (IOException | OutOfMemoryError ignored) {
            // Catch OOM: Bitmap.compress on a 1080p ARGB_8888 source
            // can need ~10–20 MB of transient encoder workspace, which
            // OOMs on low-memory TV boxes (1 GB-RAM Fire TV sticks,
            // older Mi Box variants) under post-decode peak heap
            // pressure. Best-effort write failure → no snapshot file
            // → next cold start does a full URI re-decode (the
            // pre-1.4.0 baseline). Same observable behaviour as a
            // disk write failure, just for a different root cause.
            wrote = false;
        }
        if (!wrote) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(dest)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        // createFrostedPreview, next on this thread, saves the atlas it
        // builds from the same bitmap under this snapshot's hash.
        atlasPendingSource = argb;
        atlasPendingCrc = crc.getValue();
    }

    /** The saved glass atlas for the snapshot (see {@link GlassAtlasFile}). */
    private File atlasFile() {
        return new File(host.getFilesDir(), ATLAS_FILE);
    }

    private File atlasTmpFile() {
        return new File(host.getFilesDir(), ATLAS_TMP);
    }
}
