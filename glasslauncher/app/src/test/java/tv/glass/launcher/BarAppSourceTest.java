package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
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
}
