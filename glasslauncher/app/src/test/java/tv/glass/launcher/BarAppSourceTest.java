package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import org.junit.Test;

/** The pure part of {@link BarAppSource}: the saved list minus hidden apps. */
public class BarAppSourceTest {

    private static final AppUsage.Key<String> KEY = s -> s;

    @Test public void noHiddenApps_returnsTheSameList() {
        List<String> all = Arrays.asList("a", "b", "c");
        assertSame(all, BarAppSource.withoutHidden(all, Collections.<String>emptySet(), KEY));
    }

    @Test public void hiddenAppsAreDropped_orderKept() {
        List<String> all = Arrays.asList("a", "b", "c", "d");
        assertEquals(Arrays.asList("a", "c"),
                BarAppSource.withoutHidden(all, new HashSet<>(Arrays.asList("d", "b")), KEY));
    }

    @Test public void hiddenNamesNotInTheListAreIgnored() {
        List<String> all = Arrays.asList("a", "b");
        assertEquals(all, BarAppSource.withoutHidden(all, new HashSet<>(Arrays.asList("z")), KEY));
    }

    @Test public void ownerPackage_appShortcutAndInput() {
        assertEquals("com.app", BarAppSource.ownerPackage(new AppInfo("com.app", "App", null, null)));
        // A pinned shortcut needs the app that owns it, not its synthetic id.
        assertEquals("com.maker", BarAppSource.ownerPackage(
                AppInfo.pinnedShortcut("com.maker", "s1", "Shortcut")));
        assertNull(BarAppSource.ownerPackage(AppInfo.tvInput("hdmi1", "HDMI 1")));
    }
}
