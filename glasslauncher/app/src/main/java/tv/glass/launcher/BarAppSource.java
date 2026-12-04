package tv.glass.launcher;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.LruCache;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The hold-Home bar's apps while Glass's home screen isn't running.
 *
 * <p>The Home button service and the home screen share a process, but only
 * the service comes back on its own: after an update, a crash or Android
 * restarting the process, the service is bound again and the home screen
 * isn't created until Glass is opened. Without this source the bar then
 * showed only its buttons.
 *
 * <p>It reads what the home screen saved, so the bar matches the home row:
 * the app list cache ({@link AppListCache}, in the user's order), hidden
 * apps, custom names, the home-row size and the layout. Card art comes from
 * {@link BannerArt} at the home row's own card size, and a card opens through
 * {@link AppLaunch}. Apps installed since Glass last ran are missing until it
 * runs again, as on the home screen's first frame.
 *
 * <p>The service also opens Button shortcuts' apps from other apps through
 * it ({@link #appFor}), whether or not the home screen is running.
 *
 * <p>Main thread, except reading and drawing, which run on one background
 * thread.
 */
final class BarAppSource implements HoldHomePanel.Source {

    private static final String TAG = "GlassBarSource";

    /** Cards kept drawn between opens; the bar shows at most 7. */
    private static final int ART_CACHE = 8;

    private final Context ctx;
    private final PackageManager pm;
    private final SharedPreferences prefs;
    private final CustomIconStore customIcons;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1,
            30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16));
    private final float density;
    private final int screenW;

    // Main thread only.
    private Saved saved = Saved.EMPTY;
    private final LruCache<String, Bitmap> art = new LruCache<>(ART_CACHE);
    private final Map<String, List<IconTarget>> inflight = new HashMap<>();
    private boolean released;

    /** Drawn tiles that are a bare logo with no plate (see BannerArt). */
    private final Set<Bitmap> bare = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>()));

    /** What the home screen saved, read in the background. */
    private static final class Saved {
        static final Saved EMPTY = new Saved(Collections.<AppInfo>emptyList(),
                Collections.<AppInfo>emptyList(), 0, false, null, false, 0, 0, 0);
        /** Every installed app the home screen listed, hidden ones included. */
        final List<AppInfo> installed;
        final List<AppInfo> visible;
        final int homeCount;
        final boolean hasInputs;
        final Map<String, AppUsage.Stat> usage;
        final boolean plate;
        final int artW, artH, artCorner;

        Saved(List<AppInfo> installed, List<AppInfo> visible, int homeCount, boolean hasInputs,
              Map<String, AppUsage.Stat> usage, boolean plate, int artW, int artH, int artCorner) {
            this.installed = installed;
            this.visible = visible;
            this.homeCount = homeCount;
            this.hasInputs = hasInputs;
            this.usage = usage;
            this.plate = plate;
            this.artW = artW;
            this.artH = artH;
            this.artCorner = artCorner;
        }
    }

    BarAppSource(Context context) {
        ctx = context;
        pm = context.getPackageManager();
        prefs = context.getSharedPreferences(HoldHomePanel.PREFS, Context.MODE_PRIVATE);
        customIcons = new CustomIconStore(context.getApplicationContext());
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        density = dm.density;
        screenW = dm.widthPixels;
        worker.allowCoreThreadTimeOut(true);
        refresh();
    }

    /** Re-read the saved list and the usage in the background. */
    void refresh() {
        if (released) return;
        try {
            worker.execute(() -> {
                Saved s;
                try {
                    s = read();
                } catch (RuntimeException e) {
                    Log.w(TAG, "read", e);
                    return;
                }
                main.post(() -> {
                    if (!released) saved = s;
                });
            });
        } catch (RejectedExecutionException ignored) {
            // A read is already queued behind others; it will be current enough.
        }
    }

    /** The service is going away. */
    void release() {
        released = true;
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        inflight.clear();
        art.evictAll();
    }

    /** Background thread. */
    private Saved read() {
        Set<String> hidden = new HashSet<>();
        KeymapStore.parseHiddenApps(prefs.getString(LauncherActivity.KEY_HIDDEN, null),
                hidden::add);
        Map<String, String> names = CustomNameStore.parse(
                prefs.getString(LauncherActivity.KEY_CUSTOM_NAMES, null));
        List<AppInfo> all = new ArrayList<>();
        AppListCache.readFile(ctx, (pkg, label, cls) -> {
            AppInfo a = AppListCache.toAppInfo(pkg, label, cls);
            if (a == null) return;
            a.setCustomLabel(names.get(pkg));
            all.add(a);
        });
        boolean hasInputs = false;
        for (int i = 0, n = all.size(); i < n; i++) {
            if (all.get(i).tvInputId != null) { hasInputs = true; break; }
        }
        // Drop apps removed since the list was saved; the home screen would
        // have dropped them on its next scan.
        List<AppInfo> installed = new ArrayList<>(all.size());
        for (int i = 0, n = all.size(); i < n; i++) {
            AppInfo a = all.get(i);
            String owner = ownerPackage(a);
            if (owner == null || isInstalled(owner)) installed.add(a);
        }
        List<AppInfo> visible = withoutHidden(installed, hidden, a -> a.packageName);

        int columns = LayoutOptions.sanitizeColumns(
                prefs.getInt(LauncherActivity.KEY_LAYOUT_COLUMNS, LayoutOptions.DEFAULT_COLUMNS));
        boolean singleRow = prefs.getBoolean(LauncherActivity.KEY_SINGLE_ROW,
                LayoutOptions.DEFAULT_SINGLE_ROW);
        int homeCount = HomeDrawerModel.effectiveHomeCount(
                prefs.getInt(LauncherActivity.KEY_HOME_COUNT, -1), columns, singleRow, visible.size());

        Map<String, AppUsage.Stat> usage = AppUsage.barNeedsUsage(barSetting())
                ? UsageAccess.read(ctx, System.currentTimeMillis()) : null;

        int corner = LayoutOptions.sanitizeCornerPercent(
                prefs.getInt(LauncherActivity.KEY_CARD_CORNER_PERCENT, LayoutOptions.DEFAULT_CORNER_PERCENT));
        PerRowLayout layout = PerRowLayout.of(columns, screenW, density, corner);
        boolean plate = prefs.getBoolean(LauncherActivity.KEY_CUSTOM_ICON_BACKGROUND,
                LayoutOptions.DEFAULT_CUSTOM_ICON_BACKGROUND);
        return new Saved(installed, visible, homeCount, hasInputs, usage, plate,
                layout.tileW, layout.tileH, layout.tileCorner);
    }

    /** The package that must still be installed for {@code a} to open: the
     *  app itself, or the app that owns a pinned shortcut (audit F14).
     *  {@code null} for a TV input, which isn't a package. Pure, for tests. */
    static String ownerPackage(AppInfo a) {
        if (a.tvInputId != null) return null;
        return a.shortcutPackage != null ? a.shortcutPackage : a.packageName;
    }

    private boolean isInstalled(String pkg) {
        try {
            return pm.getApplicationInfo(pkg, 0).enabled;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return false;
        }
    }

    /** {@code all} minus the hidden apps, in order. Pure, for tests. */
    static <T> List<T> withoutHidden(List<T> all, Set<String> hidden, AppUsage.Key<T> key) {
        if (hidden.isEmpty()) return all;
        List<T> out = new ArrayList<>(all.size());
        for (int i = 0, n = all.size(); i < n; i++) {
            T item = all.get(i);
            if (!hidden.contains(key.of(item))) out.add(item);
        }
        return out;
    }

    /** The app for a package name (a TV input's or shortcut's synthetic name
     *  too), hidden or not, as the home screen last listed it; null if it
     *  isn't there or isn't installed any more. */
    AppInfo appFor(String pkg) {
        List<AppInfo> all = saved.installed;
        for (int i = 0, n = all.size(); i < n; i++) {
            AppInfo a = all.get(i);
            if (a.packageName.equals(pkg)) return a;
        }
        return null;
    }

    /** Whether the saved app list has been read and lists any app, so a
     *  package missing from {@link #appFor} is really gone. */
    boolean hasApps() {
        return !saved.installed.isEmpty();
    }

    private int barSetting() {
        return AppUsage.sanitizeBar(prefs.getInt(AppUsage.KEY_BAR_APPS, AppUsage.BAR_RECENT));
    }

    // ---------------------------------------------------------------- Source

    @Override public List<AppInfo> panelApps() {
        Saved s = saved;
        return AppUsage.barApps(s.visible, s.homeCount, HoldHomePanelModel.MAX_FAVORITES,
                a -> a.packageName, s.usage, barSetting());
    }

    @Override public void panelPrefetch() {
        refresh();
    }

    @Override public Bitmap panelBanner(AppInfo app, IconTarget target) {
        final String key = app.packageName;
        Bitmap cached = art.get(key);
        if (cached != null && !cached.isRecycled()) return cached;
        List<IconTarget> waiting = inflight.get(key);
        if (waiting != null) {
            waiting.add(target);
            return null;
        }
        final List<IconTarget> targets = new ArrayList<>(2);
        targets.add(target);
        inflight.put(key, targets);
        final Saved s = saved;
        try {
            worker.execute(() -> {
                Bitmap bmp = null;
                try {
                    if (app.ri == null && app.component != null) {
                        // Cached entries carry no ResolveInfo; the home
                        // screen's scan has one, and with it an activity's
                        // own banner. Resolve it so the art matches.
                        app.ri = pm.resolveActivity(new Intent().setComponent(app.component), 0);
                    }
                    bmp = BannerArt.render(ctx, pm, app, customIcons, s.plate,
                            s.artW, s.artH, s.artCorner, density, bare);
                    FocusGlow.prepareColor(bmp);   // the Quick bar's glow color
                } catch (OutOfMemoryError | RuntimeException e) {
                    Log.w(TAG, "banner " + key, e);
                }
                final Bitmap drawn = bmp;
                main.post(() -> {
                    List<IconTarget> pending = inflight.remove(key);
                    if (released || drawn == null || pending == null) return;
                    art.put(key, drawn);
                    for (IconTarget t : pending) {
                        if (t.iconTargetVisible() && key.equals(t.iconTargetPackage())) {
                            t.setIconBitmap(drawn);
                        }
                    }
                });
            });
        } catch (RejectedExecutionException e) {
            inflight.remove(key);   // the card keeps its placeholder this time
        }
        return null;
    }

    @Override public boolean panelArtIsBare(Bitmap bmp) {
        return bmp != null && bare.contains(bmp);
    }

    @Override public boolean panelHasInputs() {
        return saved.hasInputs;
    }

    @Override public boolean panelHasBluetooth() {
        return pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH);
    }

    @Override public boolean panelBluetoothOn() {
        if (!panelHasBluetooth()) return false;
        try {
            BluetoothManager bm = ctx.getSystemService(BluetoothManager.class);
            BluetoothAdapter a = bm != null ? bm.getAdapter() : null;
            return a != null && a.isEnabled();
        } catch (RuntimeException e) {   // SecurityException without the permission
            return false;
        }
    }

    @Override public void panelLaunch(AppInfo app) {
        AppLaunch.Result r = AppLaunch.start(ctx, app, null);
        int message;
        switch (r) {
            case INPUT_UNAVAILABLE: message = R.string.toast_input_unavailable; break;
            case SHORTCUT_UNAVAILABLE: message = 0; break;
            case APP_UNAVAILABLE: message = R.string.toast_app_unavailable; break;
            case OK:
            default: return;
        }
        try {
            String text = message != 0 ? ctx.getString(message)
                    : ctx.getString(R.string.toast_shortcut_unavailable, app.label);
            Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show();
        } catch (RuntimeException e) {
            Log.w(TAG, "launch " + app.packageName + ": " + r, e);
        }
    }
}
