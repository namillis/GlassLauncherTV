package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HomeOverridePlanTest {

    private static final String PKG = "tv.glass.launcher.debug";
    private static final String CLASS = "tv.glass.launcher.HomeButtonService";
    private static final long LONG_PRESS = 500L;
    private static final long SUPPRESS = 1_500L;

    // --- isStockLauncher -----------------------------------------------------

    @Test public void isStockLauncher_recognisesTheThreeStockPackages() {
        assertTrue(HomeOverridePlan.isStockLauncher(HomeOverridePlan.GOOGLE_TV_LAUNCHER));
        assertTrue(HomeOverridePlan.isStockLauncher(HomeOverridePlan.ANDROID_TV_LAUNCHER));
        assertTrue(HomeOverridePlan.isStockLauncher(HomeOverridePlan.GOOGLE_TV_SETUP));
    }

    @Test public void isStockLauncher_rejectsOthersAndNull() {
        assertFalse(HomeOverridePlan.isStockLauncher("tv.glass.launcher.debug"));
        assertFalse(HomeOverridePlan.isStockLauncher("com.example.other"));
        assertFalse(HomeOverridePlan.isStockLauncher(null));
    }

    // --- decideKey -----------------------------------------------------------

    @Test public void decideKey_nonHomeKeyAlwaysPasses() {
        assertEquals(HomeOverridePlan.KeyAction.PASS,
                HomeOverridePlan.decideKey(false, true, true, 0, LONG_PRESS));
        assertEquals(HomeOverridePlan.KeyAction.PASS,
                HomeOverridePlan.decideKey(false, false, true, 9_999, LONG_PRESS));
    }

    @Test public void decideKey_inactivePassesEvenForHome() {
        assertEquals(HomeOverridePlan.KeyAction.PASS,
                HomeOverridePlan.decideKey(true, true, false, 0, LONG_PRESS));
        assertEquals(HomeOverridePlan.KeyAction.PASS,
                HomeOverridePlan.decideKey(true, false, false, 10, LONG_PRESS));
    }

    @Test public void decideKey_homeDownIsHeld() {
        assertEquals(HomeOverridePlan.KeyAction.CONSUME_HOLD,
                HomeOverridePlan.decideKey(true, true, true, 0, LONG_PRESS));
    }

    @Test public void decideKey_shortReleaseBringsGlassForward() {
        assertEquals(HomeOverridePlan.KeyAction.CONSUME_SHORT,
                HomeOverridePlan.decideKey(true, false, true, 0, LONG_PRESS));
        assertEquals(HomeOverridePlan.KeyAction.CONSUME_SHORT,
                HomeOverridePlan.decideKey(true, false, true, LONG_PRESS - 1, LONG_PRESS));
    }

    @Test public void decideKey_longReleaseRunsLongPress() {
        assertEquals(HomeOverridePlan.KeyAction.CONSUME_LONG,
                HomeOverridePlan.decideKey(true, false, true, LONG_PRESS, LONG_PRESS));
        assertEquals(HomeOverridePlan.KeyAction.CONSUME_LONG,
                HomeOverridePlan.decideKey(true, false, true, 2_000, LONG_PRESS));
    }

    // --- shouldReclaim -------------------------------------------------------

    @Test public void shouldReclaim_stockLauncherWhileActiveOutsideWindows() {
        assertTrue(HomeOverridePlan.shouldReclaim(HomeOverridePlan.GOOGLE_TV_LAUNCHER,
                true, SUPPRESS + 1, SUPPRESS + 1, SUPPRESS));
        assertTrue(HomeOverridePlan.shouldReclaim(HomeOverridePlan.ANDROID_TV_LAUNCHER,
                true, 10_000, 10_000, SUPPRESS));
    }

    @Test public void shouldReclaim_falseWhenInactive() {
        assertFalse(HomeOverridePlan.shouldReclaim(HomeOverridePlan.GOOGLE_TV_LAUNCHER,
                false, 10_000, 10_000, SUPPRESS));
    }

    @Test public void shouldReclaim_falseForNonStockWindow() {
        assertFalse(HomeOverridePlan.shouldReclaim("com.netflix.ninja",
                true, 10_000, 10_000, SUPPRESS));
        assertFalse(HomeOverridePlan.shouldReclaim(null,
                true, 10_000, 10_000, SUPPRESS));
    }

    @Test public void shouldReclaim_suppressedRightAfterOwnLaunch() {
        assertFalse(HomeOverridePlan.shouldReclaim(HomeOverridePlan.GOOGLE_TV_LAUNCHER,
                true, 10, 10_000, SUPPRESS));
    }

    @Test public void shouldReclaim_suppressedRightAfterLongPress() {
        assertFalse(HomeOverridePlan.shouldReclaim(HomeOverridePlan.GOOGLE_TV_LAUNCHER,
                true, 10_000, 10, SUPPRESS));
    }

    // --- isServiceEnabled ----------------------------------------------------

    @Test public void isServiceEnabled_matchesFullComponentForm() {
        String setting = "com.other/.Svc:" + PKG + "/" + CLASS;
        assertTrue(HomeOverridePlan.isServiceEnabled(setting, PKG, CLASS));
    }

    @Test public void isServiceEnabled_matchesShortComponentForm() {
        // When the class lives under the application id, Android stores pkg/.Class.
        String underAppId = PKG + ".HomeButtonService";
        String setting = PKG + "/.HomeButtonService";
        assertTrue(HomeOverridePlan.isServiceEnabled(setting, PKG, underAppId));
    }

    @Test public void isServiceEnabled_caseInsensitiveAndTrimmed() {
        String setting = "  " + PKG.toUpperCase() + "/" + CLASS.toUpperCase() + "  ";
        assertTrue(HomeOverridePlan.isServiceEnabled(setting, PKG, CLASS));
    }

    @Test public void isServiceEnabled_falseWhenAbsentOrNull() {
        assertFalse(HomeOverridePlan.isServiceEnabled("com.other/.Svc", PKG, CLASS));
        assertFalse(HomeOverridePlan.isServiceEnabled("", PKG, CLASS));
        assertFalse(HomeOverridePlan.isServiceEnabled(null, PKG, CLASS));
        assertFalse(HomeOverridePlan.isServiceEnabled("a:b:c", null, CLASS));
        assertFalse(HomeOverridePlan.isServiceEnabled("a:b:c", PKG, null));
    }

    @Test public void isServiceEnabled_ignoresEmptyEntries() {
        String setting = ":" + PKG + "/" + CLASS + "::";
        assertTrue(HomeOverridePlan.isServiceEnabled(setting, PKG, CLASS));
    }

    // --- wantsKeyFiltering ---------------------------------------------------

    @Test public void wantsKeyFiltering_onlyWhenGlassIsNotHomeAndNoVolumePause() {
        assertTrue(HomeOverridePlan.wantsKeyFiltering(false, false, false));
        assertTrue(HomeOverridePlan.wantsKeyFiltering(false, false, true));
    }

    @Test public void wantsKeyFiltering_offWhenGlassIsAlreadyHomeAndNoPanel() {
        // The ADB setup case with hold-Home off: Home already reaches Glass,
        // so filtering would only cost volume holds.
        assertFalse(HomeOverridePlan.wantsKeyFiltering(true, false, false));
        assertFalse(HomeOverridePlan.wantsKeyFiltering(true, true, false));
    }

    @Test public void wantsKeyFiltering_onWhenGlassIsHomeButHoldHomePanelIsOn() {
        assertTrue(HomeOverridePlan.wantsKeyFiltering(true, false, true));
    }

    @Test public void wantsKeyFiltering_offDuringVolumePause() {
        assertFalse(HomeOverridePlan.wantsKeyFiltering(false, true, false));
        assertFalse(HomeOverridePlan.wantsKeyFiltering(true, true, true));
    }

    @Test public void shouldReclaim_ignoresTheVolumePause() {
        // The service passes "Glass is not Home" here, never the filtering
        // state, so the reclaim keeps working while filtering is paused.
        boolean glassIsHome = false;
        boolean volumePaused = true;
        assertFalse(HomeOverridePlan.wantsKeyFiltering(glassIsHome, volumePaused, false));
        assertTrue(HomeOverridePlan.shouldReclaim(HomeOverridePlan.GOOGLE_TV_LAUNCHER,
                !glassIsHome, 10_000, 10_000, SUPPRESS));
    }

    // --- homeKeyEngaged / long press while held ------------------------------

    @Test public void homeKeyEngaged_byOverrideOrPanel() {
        assertTrue(HomeOverridePlan.homeKeyEngaged(false, false));
        assertTrue(HomeOverridePlan.homeKeyEngaged(true, true));
        assertFalse(HomeOverridePlan.homeKeyEngaged(true, false));
    }

    @Test public void decideKey_upAfterTheHeldTimerRanIsOnlySwallowed() {
        assertEquals(HomeOverridePlan.KeyAction.CONSUME_HOLD,
                HomeOverridePlan.decideKey(true, false, true, 900, LONG_PRESS, true));
    }

    @Test public void decideKey_longUpRunsLongPressIfTheTimerCouldNotRun() {
        assertEquals(HomeOverridePlan.KeyAction.CONSUME_LONG,
                HomeOverridePlan.decideKey(true, false, true, 900, LONG_PRESS, false));
        assertEquals(HomeOverridePlan.KeyAction.CONSUME_SHORT,
                HomeOverridePlan.decideKey(true, false, true, 100, LONG_PRESS, false));
    }

    // --- status --------------------------------------------------------------

    @Test public void status_alreadyHomeUnlessTheServiceGivesHoldHome() {
        assertEquals(HomeOverridePlan.Status.ALREADY_HOME,
                HomeOverridePlan.status(false, true, true));
        assertEquals(HomeOverridePlan.Status.ALREADY_HOME,
                HomeOverridePlan.status(true, true, false));
        assertEquals(HomeOverridePlan.Status.ON,
                HomeOverridePlan.status(true, true, true));
    }

    @Test public void status_onWhenEnabledAndNotHome() {
        assertEquals(HomeOverridePlan.Status.ON, HomeOverridePlan.status(true, false, false));
    }

    @Test public void status_offWhenDisabledAndNotHome() {
        assertEquals(HomeOverridePlan.Status.OFF, HomeOverridePlan.status(false, false, true));
    }

    // --- Button shortcuts in any app -----------------------------------------

    @Test public void wantsKeyFiltering_onForShortcutsEvenWithGlassHomeAndNoPanel() {
        assertTrue(HomeOverridePlan.wantsKeyFiltering(true, false, false, true));
        assertFalse(HomeOverridePlan.wantsKeyFiltering(true, false, false, false));
    }

    @Test public void wantsKeyFiltering_shortcutsStillPauseForVolume() {
        assertFalse(HomeOverridePlan.wantsKeyFiltering(true, true, false, true));
        assertFalse(HomeOverridePlan.wantsKeyFiltering(false, true, true, true));
    }

    @Test public void status_shortcutsMakeTheServiceNeededWithGlassHome() {
        assertEquals(HomeOverridePlan.Status.ON,
                HomeOverridePlan.status(true, true, false, true));
        assertEquals(HomeOverridePlan.Status.ALREADY_HOME,
                HomeOverridePlan.status(false, true, false, true));
        assertEquals(HomeOverridePlan.Status.ALREADY_HOME,
                HomeOverridePlan.status(true, true, false, false));
    }

    @Test public void takesShortcut_boundKeysOverGlassAlwaysAndOverAppsOnlyInAnyApp() {
        // bound, any app, Glass in front
        assertTrue(HomeOverridePlan.takesShortcut(true, true, false));
        assertFalse(HomeOverridePlan.takesShortcut(true, false, false));
        // Over Glass the service hands it to Glass: the TV may keep it from the window.
        assertTrue(HomeOverridePlan.takesShortcut(true, false, true));
        assertTrue(HomeOverridePlan.takesShortcut(true, true, true));
        assertFalse(HomeOverridePlan.takesShortcut(false, true, false));
        assertFalse(HomeOverridePlan.takesShortcut(false, false, true));
    }

    // --- switched on but not running -----------------------------------------

    @Test public void status_stoppedWhenOnButNotRunning() {
        assertEquals(HomeOverridePlan.Status.STOPPED,
                HomeOverridePlan.status(true, false, false, true, false));
        // Needed with Glass as Home (hold-Home on), still not running.
        assertEquals(HomeOverridePlan.Status.STOPPED,
                HomeOverridePlan.status(true, false, true, true, false));
        assertEquals(HomeOverridePlan.Status.ON,
                HomeOverridePlan.status(true, true, false, true, false));
    }

    @Test public void status_notRunningDoesNotChangeOffOrNotNeeded() {
        assertEquals(HomeOverridePlan.Status.OFF,
                HomeOverridePlan.status(false, false, false, true, false));
        assertEquals(HomeOverridePlan.Status.ALREADY_HOME,
                HomeOverridePlan.status(true, false, true, false, false));
    }

    @Test public void status_onWhenButtonsOrSleepUseTheServiceWithHoldHomeOff() {
        // ADB setup (Glass is Home), Hold Home set to Android recents, but
        // remote buttons or Sleep still go through the running service.
        assertEquals(HomeOverridePlan.Status.ON,
                HomeOverridePlan.status(true, true, true, false, true));
        assertEquals(HomeOverridePlan.Status.STOPPED,
                HomeOverridePlan.status(true, false, true, false, true));
        assertEquals(HomeOverridePlan.Status.ALREADY_HOME,
                HomeOverridePlan.status(true, true, true, false, false));
    }

    // --- TCL Auto Launch -------------------------------------------------------

    @Test public void tclAutoLaunch_rowOnlyWhenServiceOnAndNotAllowed() {
        assertTrue(TclAutoLaunch.needsAttention(true, 1));    // MODE_IGNORED
        assertTrue(TclAutoLaunch.needsAttention(true, 3));    // MODE_DEFAULT
        assertFalse(TclAutoLaunch.needsAttention(true, 0));   // MODE_ALLOWED
        assertFalse(TclAutoLaunch.needsAttention(true, TclAutoLaunch.ABSENT));
        assertFalse(TclAutoLaunch.needsAttention(false, 1));
    }
}
