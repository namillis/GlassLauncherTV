package tv.glass.launcher;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;

import java.util.Set;

/**
 * An app's card artwork, shared by the home screen and by the hold-Home bar
 * when the home screen isn't running ({@link BarAppSource}), so both draw
 * the same card. Blocking: call it on a background thread.
 */
final class BannerArt {

    private BannerArt() { /* no instances */ }

    /**
     * Real banner art (cover-fit) when the app provides one, else a generated
     * tile (icon on a tinted rounded rect). A custom icon wins over both; a TV
     * input without one gets its generated glyph and label.
     *
     * @param plate    the "custom icon background" setting
     * @param freeForm receives tiles that are a bare logo with no plate
     * @return a {@code w x h} bitmap, or null
     */
    static Bitmap render(Context ctx, PackageManager pm, AppInfo app, CustomIconStore customStore,
                         boolean plate, int w, int h, int corner, float density,
                         Set<Bitmap> freeForm) {
        if (app == null) return null;
        if (customStore != null) {
            Bitmap custom = customStore.read(app.packageName);
            if (custom != null) {
                try {
                    Bitmap tile = IconRenderer.generateCustomTile(custom, w, h, corner, plate);
                    if (tile != null && !plate && IconRenderer.hasTransparentPixels(custom)) {
                        freeForm.add(tile);
                    }
                    return tile;
                } finally {
                    if (!custom.isRecycled()) custom.recycle();
                }
            }
        }
        // TV-input tile without a user override: generated glyph + label.
        if (app.tvInputId != null) {
            return IconRenderer.generateInputTile(w, h, corner, app.label, density);
        }
        Drawable banner = bannerDrawable(pm, app);
        if (banner != null) {
            Bitmap b = IconRenderer.processBannerArt(banner, w, h, corner);
            if (b != null) return b;
        }
        Drawable icon = iconDrawable(ctx, pm, app, density);
        return IconRenderer.generateBannerTile(icon, w, h, corner);
    }

    /** The app's TV banner ({@code android:banner}) drawable, or {@code null}
     *  if it ships none (the common case for phone-style apps; those fall
     *  back to a generated tile). */
    static Drawable bannerDrawable(PackageManager pm, AppInfo app) {
        if (app == null || app.shortcutId != null) return null;   // shortcuts have only an icon
        try {
            if (app.ri != null && app.ri.activityInfo != null) {
                Drawable b = app.ri.activityInfo.loadBanner(pm);
                if (b != null) return b;
            }
        } catch (RuntimeException ignored) { /* fall through */ }
        try {
            Drawable b = pm.getApplicationBanner(app.packageName);
            if (b != null) return b;
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) { /* none */ }
        return null;
    }

    /**
     * The app's launcher icon.
     *
     * <p>Requests icons at 2x the device's screen density (the usual "give
     * the downscaler headroom" ratio), capped at DENSITY_XXXHIGH (640 dpi).
     * Always asking for XXXHIGH would fix blurry icons on boxes that report a
     * low density (160 dpi, where {@code ri.loadIcon(pm)} fetches the mdpi
     * asset and upscales it) at the cost of a 4x larger decode on every app
     * during the first icon load, when low-RAM devices are already under the
     * most memory pressure. 2x is as sharp as the screen can show.
     */
    static Drawable iconDrawable(Context ctx, PackageManager pm, AppInfo app, float density) {
        if (app == null) return null;
        int deviceDensityDpi = Math.round(density * DisplayMetrics.DENSITY_DEFAULT);
        final int targetDensity = Math.min(deviceDensityDpi * 2, DisplayMetrics.DENSITY_XXXHIGH);
        if (app.shortcutId != null) return PinnedShortcuts.loadIcon(ctx, app, targetDensity);
        if (app.ri != null) {
            // Fast path: ri.activityInfo already carries the icon resource ID
            // in memory. getResourcesForApplication() costs a binder hop the
            // first time for a package; PackageManager caches the Resources,
            // so later loads for the same package are a map lookup.
            ActivityInfo ai = app.ri.activityInfo;
            if (ai != null) {
                int iconRes = ai.getIconResource();
                if (iconRes != 0) {
                    try {
                        Resources res = pm.getResourcesForApplication(ai.packageName);
                        Drawable d = res.getDrawableForDensity(iconRes, targetDensity, null);
                        if (d != null) return d;
                    } catch (Exception ignored) { /* fall through */ }
                }
            }
            try {
                return app.ri.loadIcon(pm);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        if (app.component != null) {
            try {
                return pm.getActivityIcon(app.component);
            } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }
}
