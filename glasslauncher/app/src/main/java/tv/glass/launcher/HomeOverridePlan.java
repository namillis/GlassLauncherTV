package tv.glass.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Pure, Android-free decision logic for the optional Home-button override
 * (issue #45). Keeping the logic out of {@link HomeButtonService} makes it
 * fully unit-testable on the JVM, the same pattern as {@link GoogleTvSetupPlan}.
 *
 * <p>The override lets a Google TV / Android TV user open Glass with the
 * remote's Home key WITHOUT the one-time ADB setup ({@link GoogleTvSetup}),
 * by filtering the Home key in an accessibility service and bringing Glass to
 * the front. It is a no-op whenever Glass is already the default Home app, so
 * the ADB setup (full replacement) and this service never fight each other.
 */
final class HomeOverridePlan {

    /** Google TV's launcher. Its window coming to the front means Home was
     *  pressed (or the system returned to it on boot / wake). */
    static final String GOOGLE_TV_LAUNCHER = "com.google.android.apps.tv.launcherx";
    /** Classic Android TV / leanback launcher (e.g. the AOSP TV emulator,
     *  many 2018-2021 boxes). The research for #45 flagged that this package
     *  was never referenced in the app and has to be handled here too. */
    static final String ANDROID_TV_LAUNCHER = "com.google.android.tvlauncher";
    /** Google TV setup wizard, which can also claim HOME on some firmwares. */
    static final String GOOGLE_TV_SETUP = "com.google.android.tungsten.setupwraith";

    private static final Set<String> STOCK_LAUNCHERS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    GOOGLE_TV_LAUNCHER, ANDROID_TV_LAUNCHER, GOOGLE_TV_SETUP)));

    /** What the service should do with a key event. */
    enum KeyAction {
        /** Not ours — let the system handle it (service returns {@code false},
         *  so there is no filtering cost for any non-Home key). */
        PASS,
        /** A Home DOWN while the override is engaged — swallow it and wait for
         *  the UP to tell a short press from a long press. */
        CONSUME_HOLD,
        /** Home released as a short press — swallow it and bring Glass forward. */
        CONSUME_SHORT,
        /** Home released as a long press — swallow it and run the long-press
         *  action instead. */
        CONSUME_LONG
    }

    /** Status shown on the settings row. */
    enum Status {
        /** Service off; Home still goes to the stock launcher. */
        OFF,
        /** Service on and performing the override. */
        ON,
        /** Glass is already the default Home (e.g. after the ADB setup), so the
         *  Home key already opens Glass and the service is unnecessary. */
        ALREADY_HOME,
        /** Switched on in Accessibility settings, but the system isn't running
         *  it. Seen on TCL TVs after an update: Android marks the service as
         *  crashed and doesn't retry until it is turned off and on (see
         *  {@link TclAutoLaunch}). */
        STOPPED
    }

    private HomeOverridePlan() { }

    static boolean isStockLauncher(String packageName) {
        return packageName != null && STOCK_LAUNCHERS.contains(packageName);
    }

    /**
     * Decide what to do with a key event delivered to the service.
     *
     * @param isHomeKey   whether the key is KEYCODE_HOME (passed in so this
     *                    class needs no {@code android.view.KeyEvent})
     * @param isDown      true for ACTION_DOWN, false for ACTION_UP
     * @param active      the override is engaged (service on, Glass not the
     *                    default Home, key filtering not paused for volume)
     * @param heldMs      for an UP, how long Home was held (UP time - DOWN time)
     * @param longPressMs the long-press threshold
     */
    static KeyAction decideKey(boolean isHomeKey, boolean isDown, boolean active,
                               long heldMs, long longPressMs) {
        return decideKey(isHomeKey, isDown, active, heldMs, longPressMs, false);
    }

    /**
     * As above, for a service that runs the long-press action while Home is
     * still held (a timer started on the DOWN). {@code longAlreadyRan} says the
     * timer fired for this press, so its UP is only swallowed. If the timer
     * could not run (the main thread was busy), a long UP still runs it.
     */
    static KeyAction decideKey(boolean isHomeKey, boolean isDown, boolean active,
                               long heldMs, long longPressMs, boolean longAlreadyRan) {
        if (!active || !isHomeKey) return KeyAction.PASS;
        if (isDown) return KeyAction.CONSUME_HOLD;
        if (longAlreadyRan) return KeyAction.CONSUME_HOLD;
        return heldMs >= longPressMs ? KeyAction.CONSUME_LONG : KeyAction.CONSUME_SHORT;
    }

    /**
     * Whether the service handles the Home key at all: while Glass is not the
     * default Home (the override), or whenever the hold-Home panel is on. With
     * Glass already Home and the panel on, a short press still opens Glass,
     * the same thing the system would have done.
     */
    static boolean homeKeyEngaged(boolean glassIsHome, boolean holdPanelOn) {
        return !glassIsHome || holdPanelOn;
    }

    /**
     * Whether a window from {@code packageName} coming to the front should make
     * the service reclaim the foreground for Glass. This is the fallback path
     * for the cases a consumed key press cannot cover: boot, waking from
     * standby, and a HOME <em>intent</em> (not a key) that an app fires.
     *
     * @param packageName       the package whose window just appeared
     * @param active            override engaged: Glass is not the default Home.
     *                          Not affected by the volume pause, so a Home
     *                          press during the pause still comes back to Glass
     * @param sinceOwnLaunchMs  ms since the service itself last brought Glass
     *                          forward (debounce against our own transition)
     * @param sinceLongPressMs  ms since the last long-press action (so a
     *                          long-press that opens a stock-launcher panel is
     *                          not immediately bounced away)
     * @param suppressWindowMs  length of both suppression windows
     */
    static boolean shouldReclaim(String packageName, boolean active,
                                 long sinceOwnLaunchMs, long sinceLongPressMs,
                                 long suppressWindowMs) {
        if (!active) return false;
        if (!isStockLauncher(packageName)) return false;
        if (sinceOwnLaunchMs < suppressWindowMs) return false;
        if (sinceLongPressMs < suppressWindowMs) return false;
        return true;
    }

    /**
     * Parse {@code Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES} (a
     * colon-separated list of flattened component names) and report whether our
     * service is in it. Android may store the full {@code pkg/pkg.Inner.Class}
     * form or the short {@code pkg/.Class} form, so both are accepted.
     */
    static boolean isServiceEnabled(String enabledServicesSetting, String packageName,
                                    String className) {
        if (enabledServicesSetting == null || packageName == null || className == null) {
            return false;
        }
        String full = packageName + "/" + className;
        String shortForm = packageName + "/"
                + (className.startsWith(packageName)
                        ? className.substring(packageName.length())
                        : className);
        for (String entry : enabledServicesSetting.split(":")) {
            String e = entry.trim();
            if (e.isEmpty()) continue;
            if (e.equalsIgnoreCase(full) || e.equalsIgnoreCase(shortForm)) return true;
        }
        return false;
    }

    /**
     * Whether the service should have key filtering on. Filtering is the
     * expensive part of the service: while it is on, every key on the device
     * passes through it, and on many TVs a held volume key stops repeating. So
     * it is on only when something needs it:
     *
     * <ul>
     *   <li>Off when Glass is already the default Home and the hold-Home
     *       panel is off: Home reaches Glass without help, so filtering would
     *       cost volume holds for nothing.</li>
     *   <li>Off during the pause after a volume change, so a hold ramps.</li>
     *   <li>Never paused while the panel is open, because the panel gets its
     *       arrow keys through filtering; the caller passes
     *       {@code volumePaused=false} then.</li>
     * </ul>
     *
     * <p>The stock-launcher reclaim does not depend on this: it runs on window
     * events, so it keeps working while filtering is paused.
     */
    static boolean wantsKeyFiltering(boolean glassIsHome, boolean volumePaused,
                                     boolean holdPanelOn) {
        return wantsKeyFiltering(glassIsHome, volumePaused, holdPanelOn, false);
    }

    /** As above. {@code shortcutsAnyApp}: Button shortcuts are set to work in
     *  any app and at least one button is assigned, so the service needs every
     *  key to catch those buttons, even with Glass as the default Home. */
    static boolean wantsKeyFiltering(boolean glassIsHome, boolean volumePaused,
                                     boolean holdPanelOn, boolean shortcutsAnyApp) {
        return (homeKeyEngaged(glassIsHome, holdPanelOn) || shortcutsAnyApp) && !volumePaused;
    }

    /** The status to show. "Not needed" only when Glass is already the default
     *  Home and the service isn't giving it the hold-Home panel either. */
    static Status status(boolean serviceEnabled, boolean glassIsHome, boolean holdPanelOn) {
        return status(serviceEnabled, glassIsHome, holdPanelOn, false);
    }

    /** As above, where {@code otherUse} says something else needs the
     *  service: remote buttons with an action, Works in any app, or Sleep and
     *  the Sleep timer (Android 9+). The launcher passes all of them, so an
     *  enabled service doing that work reads On, not Not needed. */
    static Status status(boolean serviceEnabled, boolean glassIsHome, boolean holdPanelOn,
                         boolean otherUse) {
        boolean needed = holdPanelOn || otherUse;
        if (glassIsHome && !(serviceEnabled && needed)) return Status.ALREADY_HOME;
        return serviceEnabled ? Status.ON : Status.OFF;
    }

    /** As above, where {@code serviceRunning} says whether the system has the
     *  service connected. A service that would be On but isn't running is
     *  Stopped; when it isn't needed anyway, the status stays Not needed. */
    static Status status(boolean serviceEnabled, boolean serviceRunning, boolean glassIsHome,
                         boolean holdPanelOn, boolean otherUse) {
        Status s = status(serviceEnabled, glassIsHome, holdPanelOn, otherUse);
        return s == Status.ON && !serviceRunning ? Status.STOPPED : s;
    }

    /**
     * Whether the service takes this press of a remote button that has an
     * action ({@code bound}). Over other apps only with "Works in any app"
     * on. Over Glass always: the service hands the button to Glass, which
     * runs it (or ignores it while its settings are open), because the TV
     * keeps some buttons, such as TCL's app buttons, from Glass's window.
     */
    static boolean takesShortcut(boolean bound, boolean anyApp, boolean glassInFront) {
        return bound && (anyApp || glassInFront);
    }
}
