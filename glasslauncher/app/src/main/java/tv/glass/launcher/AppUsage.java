package tv.glass.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Usage-based ordering for the All apps grid, the single home row and the
 * hold-Home bar.
 *
 * <p>Usage comes from Android's Usage access ({@link UsageAccess}). This class
 * only orders lists, so it stays Android-free and unit-tested
 * ({@code AppUsageTest}). It never changes the launcher's saved custom order:
 * every method returns a new list for display and leaves its input alone, so
 * switching back to Custom shows the user's own order again.
 *
 * <p>Apps with no usage (never opened in the window, TV inputs and pinned
 * shortcuts, which Android does not track) follow the used ones in their
 * custom order.
 */
final class AppUsage {

    private AppUsage() { }

    /** All apps order, saved under {@link #KEY_ALL_APPS_SORT}. */
    static final String KEY_ALL_APPS_SORT = "all_apps_sort";
    static final int SORT_CUSTOM = 0;
    static final int SORT_RECENT = 1;
    static final int SORT_MOST_USED = 2;
    private static final int[] SORT_STEPS = { SORT_CUSTOM, SORT_RECENT, SORT_MOST_USED };

    /** Hold-Home bar apps, saved under {@link #KEY_BAR_APPS}. */
    static final String KEY_BAR_APPS = "hold_home_apps";
    static final int BAR_RECENT = 0;
    static final int BAR_FAVORITES = 1;
    static final int BAR_MOST_USED = 2;
    private static final int[] BAR_STEPS = { BAR_RECENT, BAR_FAVORITES, BAR_MOST_USED };

    /** How far back Most used counts foreground time. */
    static final long MOST_USED_WINDOW_MS = 30L * 24 * 60 * 60 * 1000;

    /** One app's usage: when it was last in front, and how long it was in
     *  front over {@link #MOST_USED_WINDOW_MS}. */
    static final class Stat {
        final long lastUsedMs;
        final long foregroundMs;

        Stat(long lastUsedMs, long foregroundMs) {
            this.lastUsedMs = Math.max(0L, lastUsedMs);
            this.foregroundMs = Math.max(0L, foregroundMs);
        }
    }

    /** The key {@code usage} is indexed by (the package name). */
    interface Key<T> {
        String of(T item);
    }

    static int sanitizeSort(int sort) {
        return sort == SORT_RECENT || sort == SORT_MOST_USED ? sort : SORT_CUSTOM;
    }

    static int sanitizeBar(int source) {
        return source == BAR_FAVORITES || source == BAR_MOST_USED ? source : BAR_RECENT;
    }

    static int stepSort(int sort, int direction) {
        return step(SORT_STEPS, sanitizeSort(sort), direction);
    }

    static int stepBar(int source, int direction) {
        return step(BAR_STEPS, sanitizeBar(source), direction);
    }

    private static int step(int[] steps, int current, int direction) {
        int at = 0;
        for (int i = 0; i < steps.length; i++) if (steps[i] == current) at = i;
        return steps[Math.floorMod(at + (direction < 0 ? -1 : 1), steps.length)];
    }

    /** Whether a sort or bar setting needs usage data. */
    static boolean sortNeedsUsage(int sort) {
        return sanitizeSort(sort) != SORT_CUSTOM;
    }

    static boolean barNeedsUsage(int source) {
        return sanitizeBar(source) != BAR_FAVORITES;
    }

    /**
     * {@code items} with the used ones first, best first, then the rest in
     * their given order. Recent ranks by last use; Most used by foreground
     * time, then last use. Ties keep the given order.
     */
    static <T> List<T> rank(List<T> items, Key<T> key, Map<String, Stat> usage,
                            boolean mostUsed) {
        ArrayList<T> used = new ArrayList<>();
        ArrayList<T> rest = new ArrayList<>();
        ArrayList<Stat> usedStats = new ArrayList<>();
        for (T item : items) {
            Stat s = usage != null ? usage.get(key.of(item)) : null;
            long score = s == null ? 0L : mostUsed ? s.foregroundMs : s.lastUsedMs;
            if (score > 0L) {
                used.add(item);
                usedStats.add(s);
            } else {
                rest.add(item);
            }
        }
        Integer[] order = new Integer[used.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        // Arrays.sort on objects is stable, so equal scores keep custom order.
        java.util.Arrays.sort(order, (a, b) -> {
            Stat sa = usedStats.get(a);
            Stat sb = usedStats.get(b);
            if (mostUsed && sa.foregroundMs != sb.foregroundMs) {
                return Long.compare(sb.foregroundMs, sa.foregroundMs);
            }
            return Long.compare(sb.lastUsedMs, sa.lastUsedMs);
        });
        ArrayList<T> out = new ArrayList<>(items.size());
        for (Integer i : order) out.add(used.get(i));
        out.addAll(rest);
        return out;
    }

    /**
     * What the All apps grid shows. Custom, or no usage data, returns
     * {@code visible} itself. Otherwise the first {@code homeCount} apps (the
     * grid's top row, which mirrors the home row) stay where they are and the
     * rest are ranked.
     */
    static <T> List<T> allAppsOrder(List<T> visible, int homeCount, Key<T> key,
                                    Map<String, Stat> usage, int sort) {
        sort = sanitizeSort(sort);
        if (sort == SORT_CUSTOM || usage == null) return visible;
        int hc = Math.max(0, Math.min(homeCount, visible.size()));
        ArrayList<T> out = new ArrayList<>(visible.size());
        out.addAll(visible.subList(0, hc));
        out.addAll(rank(visible.subList(hc, visible.size()), key, usage,
                sort == SORT_MOST_USED));
        return out;
    }

    /**
     * What the single home row shows. It has no separate favorites, so the
     * whole row is ranked. Custom, or no usage data, returns {@code visible}
     * itself.
     */
    static <T> List<T> singleRowOrder(List<T> visible, Key<T> key,
                                      Map<String, Stat> usage, int sort) {
        return allAppsOrder(visible, 0, key, usage, sort);
    }

    /**
     * {@code usage} with {@code key} marked as last used at {@code nowMs}, for
     * an app Glass just opened that Android has not counted yet. Returns a new
     * map and keeps the app's foreground time; {@code usage} is left alone.
     */
    static Map<String, Stat> withUse(Map<String, Stat> usage, String key, long nowMs) {
        HashMap<String, Stat> out = usage == null ? new HashMap<>() : new HashMap<>(usage);
        Stat old = out.get(key);
        out.put(key, old == null ? new Stat(nowMs, 0L)
                : new Stat(Math.max(old.lastUsedMs, nowMs), old.foregroundMs));
        return out;
    }

    /**
     * The hold-Home bar's apps, at most {@code max}. Favorites, or no usage
     * data, gives the first {@code homeCount} apps. Recent and Most used rank
     * every visible app, favorites included, and fill up with the rest in
     * custom order.
     */
    static <T> List<T> barApps(List<T> visible, int homeCount, int max, Key<T> key,
                               Map<String, Stat> usage, int source) {
        source = sanitizeBar(source);
        if (max <= 0 || visible.isEmpty()) return Collections.emptyList();
        List<T> pool;
        if (source == BAR_FAVORITES || usage == null) {
            pool = visible.subList(0, Math.max(0, Math.min(homeCount, visible.size())));
        } else {
            pool = rank(visible, key, usage, source == BAR_MOST_USED);
        }
        return new ArrayList<>(pool.subList(0, Math.min(max, pool.size())));
    }
}
