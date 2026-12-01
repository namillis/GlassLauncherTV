package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

public class AppUsageTest {

    private static final AppUsage.Key<String> ID = s -> s;

    private static Map<String, AppUsage.Stat> usage(Object... pkgLastFg) {
        Map<String, AppUsage.Stat> m = new HashMap<>();
        for (int i = 0; i < pkgLastFg.length; i += 3) {
            m.put((String) pkgLastFg[i], new AppUsage.Stat(
                    ((Number) pkgLastFg[i + 1]).longValue(), ((Number) pkgLastFg[i + 2]).longValue()));
        }
        return m;
    }

    @Test public void rank_recentPutsLastUsedFirstAndKeepsUnusedInCustomOrder() {
        List<String> custom = Arrays.asList("a", "b", "c", "d", "e");
        Map<String, AppUsage.Stat> u = usage("c", 300, 1, "e", 500, 1, "a", 100, 9);
        assertEquals(Arrays.asList("e", "c", "a", "b", "d"), AppUsage.rank(custom, ID, u, false));
    }

    @Test public void rank_mostUsedRanksByForegroundTimeThenLastUse() {
        List<String> custom = Arrays.asList("a", "b", "c", "d");
        Map<String, AppUsage.Stat> u = usage("a", 100, 50, "b", 400, 900, "c", 300, 50);
        // c and a tie on time; c was used more recently.
        assertEquals(Arrays.asList("b", "c", "a", "d"), AppUsage.rank(custom, ID, u, true));
    }

    @Test public void rank_zeroTimeCountsAsUnused() {
        List<String> custom = Arrays.asList("a", "b", "c");
        Map<String, AppUsage.Stat> u = usage("c", 900, 0, "b", 0, 0);
        assertEquals(Arrays.asList("a", "b", "c"), AppUsage.rank(custom, ID, u, true));
        assertEquals(Arrays.asList("c", "a", "b"), AppUsage.rank(custom, ID, u, false));
    }

    @Test public void rank_fullTiesKeepCustomOrder() {
        List<String> custom = Arrays.asList("d", "c", "b", "a");
        Map<String, AppUsage.Stat> u = usage("a", 5, 5, "b", 5, 5, "c", 5, 5, "d", 5, 5);
        assertEquals(custom, AppUsage.rank(custom, ID, u, false));
        assertEquals(custom, AppUsage.rank(custom, ID, u, true));
    }

    @Test public void rank_syntheticEntriesWithNoStatsGoLast() {
        List<String> custom = Arrays.asList("tvinput://hdmi1", "a", "shortcut://x/1", "b");
        Map<String, AppUsage.Stat> u = usage("b", 10, 10);
        assertEquals(Arrays.asList("b", "tvinput://hdmi1", "a", "shortcut://x/1"),
                AppUsage.rank(custom, ID, u, false));
    }

    @Test public void rank_neverChangesItsInput() {
        List<String> custom = new ArrayList<>(Arrays.asList("a", "b", "c"));
        AppUsage.rank(custom, ID, usage("c", 9, 9), false);
        assertEquals(Arrays.asList("a", "b", "c"), custom);
    }

    @Test public void allAppsOrder_customOrNoUsageReturnsTheSameList() {
        List<String> custom = Arrays.asList("a", "b", "c");
        assertSame(custom, AppUsage.allAppsOrder(custom, 1, ID, usage("c", 9, 9), AppUsage.SORT_CUSTOM));
        assertSame(custom, AppUsage.allAppsOrder(custom, 1, ID, null, AppUsage.SORT_RECENT));
    }

    @Test public void allAppsOrder_keepsTheTopRowAndSortsTheRest() {
        List<String> custom = Arrays.asList("f1", "f2", "a", "b", "c");
        Map<String, AppUsage.Stat> u = usage("f2", 999, 999, "c", 50, 10, "b", 20, 90);
        assertEquals(Arrays.asList("f1", "f2", "c", "b", "a"),
                AppUsage.allAppsOrder(custom, 2, ID, u, AppUsage.SORT_RECENT));
        assertEquals(Arrays.asList("f1", "f2", "b", "c", "a"),
                AppUsage.allAppsOrder(custom, 2, ID, u, AppUsage.SORT_MOST_USED));
    }

    @Test public void allAppsOrder_switchingBackRestoresCustomOrder() {
        List<String> custom = new ArrayList<>(Arrays.asList("f1", "a", "b", "c"));
        Map<String, AppUsage.Stat> u = usage("c", 3, 3, "b", 2, 2);
        AppUsage.allAppsOrder(custom, 1, ID, u, AppUsage.SORT_RECENT);
        AppUsage.allAppsOrder(custom, 1, ID, u, AppUsage.SORT_MOST_USED);
        assertEquals(Arrays.asList("f1", "a", "b", "c"),
                AppUsage.allAppsOrder(custom, 1, ID, u, AppUsage.SORT_CUSTOM));
    }

    @Test public void allAppsOrder_clampsHomeCount() {
        List<String> custom = Arrays.asList("a", "b");
        Map<String, AppUsage.Stat> u = usage("b", 5, 5);
        assertEquals(Arrays.asList("a", "b"), AppUsage.allAppsOrder(custom, 9, ID, u, AppUsage.SORT_RECENT));
        assertEquals(Arrays.asList("b", "a"), AppUsage.allAppsOrder(custom, -1, ID, u, AppUsage.SORT_RECENT));
    }

    @Test public void barApps_favoritesOrNoUsageShowsTheHomeRow() {
        List<String> custom = Arrays.asList("f1", "f2", "f3", "a", "b");
        Map<String, AppUsage.Stat> u = usage("b", 9, 9);
        assertEquals(Arrays.asList("f1", "f2", "f3"),
                AppUsage.barApps(custom, 3, 7, ID, u, AppUsage.BAR_FAVORITES));
        assertEquals(Arrays.asList("f1", "f2", "f3"),
                AppUsage.barApps(custom, 3, 7, ID, null, AppUsage.BAR_RECENT));
        assertEquals(Arrays.asList("f1", "f2"),
                AppUsage.barApps(custom, 3, 2, ID, null, AppUsage.BAR_FAVORITES));
    }

    @Test public void barApps_recentRanksEveryAppAndFillsInCustomOrder() {
        List<String> custom = Arrays.asList("f1", "f2", "a", "b", "c");
        Map<String, AppUsage.Stat> u = usage("b", 900, 1, "f2", 800, 500);
        assertEquals(Arrays.asList("b", "f2", "f1", "a"),
                AppUsage.barApps(custom, 2, 4, ID, u, AppUsage.BAR_RECENT));
        assertEquals(Arrays.asList("f2", "b", "f1", "a"),
                AppUsage.barApps(custom, 2, 4, ID, u, AppUsage.BAR_MOST_USED));
    }

    @Test public void barApps_emptyOrZeroMax() {
        assertTrue(AppUsage.barApps(new ArrayList<String>(), 3, 7, ID, null, AppUsage.BAR_RECENT).isEmpty());
        assertTrue(AppUsage.barApps(Arrays.asList("a"), 1, 0, ID, null, AppUsage.BAR_RECENT).isEmpty());
    }

    @Test public void steps_wrapBothWaysInMenuOrder() {
        assertEquals(AppUsage.SORT_RECENT, AppUsage.stepSort(AppUsage.SORT_CUSTOM, 1));
        assertEquals(AppUsage.SORT_MOST_USED, AppUsage.stepSort(AppUsage.SORT_RECENT, 1));
        assertEquals(AppUsage.SORT_CUSTOM, AppUsage.stepSort(AppUsage.SORT_MOST_USED, 1));
        assertEquals(AppUsage.SORT_MOST_USED, AppUsage.stepSort(AppUsage.SORT_CUSTOM, -1));
        assertEquals(AppUsage.BAR_FAVORITES, AppUsage.stepBar(AppUsage.BAR_RECENT, 1));
        assertEquals(AppUsage.BAR_MOST_USED, AppUsage.stepBar(AppUsage.BAR_FAVORITES, 1));
        assertEquals(AppUsage.BAR_RECENT, AppUsage.stepBar(AppUsage.BAR_MOST_USED, 1));
        assertEquals(AppUsage.BAR_MOST_USED, AppUsage.stepBar(AppUsage.BAR_RECENT, -1));
    }

    @Test public void sanitize_unknownValuesFallBackToTheDefaults() {
        assertEquals(AppUsage.SORT_CUSTOM, AppUsage.sanitizeSort(7));
        assertEquals(AppUsage.SORT_CUSTOM, AppUsage.sanitizeSort(-1));
        assertEquals(AppUsage.BAR_RECENT, AppUsage.sanitizeBar(7));
        assertEquals(AppUsage.SORT_RECENT, AppUsage.stepSort(42, 1));
    }

    @Test public void needsUsage_onlyForUsageModes() {
        assertFalse(AppUsage.sortNeedsUsage(AppUsage.SORT_CUSTOM));
        assertTrue(AppUsage.sortNeedsUsage(AppUsage.SORT_RECENT));
        assertTrue(AppUsage.sortNeedsUsage(AppUsage.SORT_MOST_USED));
        assertFalse(AppUsage.barNeedsUsage(AppUsage.BAR_FAVORITES));
        assertTrue(AppUsage.barNeedsUsage(AppUsage.BAR_RECENT));
        assertTrue(AppUsage.barNeedsUsage(AppUsage.BAR_MOST_USED));
    }

    @Test public void singleRowOrder_ranksTheWholeRowWithNoFixedFavorites() {
        List<String> custom = Arrays.asList("a", "b", "c", "d", "tvinput://hdmi1");
        Map<String, AppUsage.Stat> u = usage("d", 400, 10, "a", 100, 90, "c", 300, 20);
        assertEquals(Arrays.asList("d", "c", "a", "b", "tvinput://hdmi1"),
                AppUsage.singleRowOrder(custom, ID, u, AppUsage.SORT_RECENT));
        assertEquals(Arrays.asList("a", "c", "d", "b", "tvinput://hdmi1"),
                AppUsage.singleRowOrder(custom, ID, u, AppUsage.SORT_MOST_USED));
    }

    @Test public void singleRowOrder_customOrNoUsageIsTheListItself() {
        List<String> custom = Arrays.asList("a", "b", "c");
        Map<String, AppUsage.Stat> u = usage("c", 300, 20);
        assertSame(custom, AppUsage.singleRowOrder(custom, ID, u, AppUsage.SORT_CUSTOM));
        assertSame(custom, AppUsage.singleRowOrder(custom, ID, null, AppUsage.SORT_RECENT));
        assertEquals(Arrays.asList("a", "b", "c"), custom);
    }

    @Test public void withUse_marksTheAppAsJustUsedAndKeepsItsTime() {
        Map<String, AppUsage.Stat> u = usage("a", 100, 70, "b", 500, 5);
        Map<String, AppUsage.Stat> after = AppUsage.withUse(u, "a", 900);
        assertEquals(900, after.get("a").lastUsedMs);
        assertEquals(70, after.get("a").foregroundMs);
        assertEquals(500, after.get("b").lastUsedMs);
        // The input map is left alone.
        assertEquals(100, u.get("a").lastUsedMs);
        // Under Recent the app just opened leads the row.
        assertEquals(Arrays.asList("a", "b", "c"),
                AppUsage.singleRowOrder(Arrays.asList("b", "c", "a"), ID, after, AppUsage.SORT_RECENT));
    }

    @Test public void withUse_neverMovesLastUseBackAndAddsMissingApps() {
        Map<String, AppUsage.Stat> u = usage("a", 1000, 3);
        assertEquals(1000, AppUsage.withUse(u, "a", 400).get("a").lastUsedMs);
        AppUsage.Stat added = AppUsage.withUse(null, "z", 50).get("z");
        assertEquals(50, added.lastUsedMs);
        assertEquals(0, added.foregroundMs);
    }
}
