package tv.glass.launcher;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/**
 * JVM tests for the reconcile checks in {@link AppInfo}: whether a fresh scan
 * differs from the current list, and whether it is a failed scan. Entries use
 * a null component because {@code ComponentName} is an Android stub here.
 */
public class AppInfoScanTest {

    private static AppInfo app(String pkg, String label) {
        return new AppInfo(pkg, label, null, null);
    }

    @Test public void sameEntries_identicalLists() {
        List<AppInfo> a = Arrays.asList(app("a", "Alpha"), app("b", "Beta"));
        List<AppInfo> b = Arrays.asList(app("a", "Alpha"), app("b", "Beta"));
        assertTrue(AppInfo.sameEntries(a, b));
    }

    @Test public void sameEntries_renamedAppIsAChange() {
        List<AppInfo> cached = Arrays.asList(app("a", "Alpha"), app("b", "Beta"));
        List<AppInfo> fresh  = Arrays.asList(app("a", "Alpha"), app("b", "Beta TV"));
        assertFalse(AppInfo.sameEntries(cached, fresh));
    }

    @Test public void sameEntries_customNameAloneIsNoChange() {
        AppInfo renamed = app("a", "Alpha");
        renamed.setCustomLabel("My Alpha");
        assertTrue(AppInfo.sameEntries(
                Collections.singletonList(renamed), Collections.singletonList(app("a", "Alpha"))));
    }

    @Test public void sameEntries_differentOrderOrSize() {
        List<AppInfo> a = Arrays.asList(app("a", "Alpha"), app("b", "Beta"));
        assertFalse(AppInfo.sameEntries(a, Arrays.asList(app("b", "Beta"), app("a", "Alpha"))));
        assertFalse(AppInfo.sameEntries(a, Collections.singletonList(app("a", "Alpha"))));
    }

    @Test public void failedScan_onlyInputsAndShortcutsCameBack() {
        List<AppInfo> current = Arrays.asList(app("a", "Alpha"), AppInfo.tvInput("hdmi1", "HDMI 1"));
        List<AppInfo> fresh = Arrays.asList(AppInfo.tvInput("hdmi1", "HDMI 1"),
                AppInfo.pinnedShortcut("a", "s1", "Shortcut"));
        assertTrue(AppInfo.isFailedScan(current, fresh));
        assertTrue(AppInfo.isFailedScan(current, Collections.<AppInfo>emptyList()));
    }

    @Test public void failedScan_notWhenAppsCameBackOrListWasEmpty() {
        List<AppInfo> current = Collections.singletonList(app("a", "Alpha"));
        assertFalse(AppInfo.isFailedScan(current, Collections.singletonList(app("b", "Beta"))));
        assertFalse(AppInfo.isFailedScan(Collections.<AppInfo>emptyList(),
                Collections.<AppInfo>emptyList()));
        assertFalse(AppInfo.isFailedScan(
                Collections.singletonList(AppInfo.tvInput("hdmi1", "HDMI 1")),
                Collections.<AppInfo>emptyList()));
    }
}
