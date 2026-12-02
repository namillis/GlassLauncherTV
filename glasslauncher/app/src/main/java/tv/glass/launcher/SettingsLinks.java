package tv.glass.launcher;

/**
 * Which system screen Glass opens for a settings shortcut. Pure rules, so
 * they are unit-tested on the JVM like {@link HomeOverridePlan}.
 *
 * <p>Google TV ships placeholder activities in a "framework package stubs"
 * app. On some TVs a standard settings action resolves to one of them: on
 * TCL's Android 11 Google TV, {@code android.settings.ACCESSIBILITY_SETTINGS}
 * opens {@code com.google.android.tv.frameworkpackagestubs/.Stubs$SettingsStub},
 * which only says "You don't have an app that can do that". TV Settings'
 * own page is still there under its Android TV link, so Glass tries that
 * link first and skips any stub.
 */
final class SettingsLinks {

    private SettingsLinks() {}

    /** TV Settings' own Accessibility page ({@code oemlink.AccessibilitySettingsActivity}). */
    static final String ACCESSIBILITY_TV = "android.settings.ACCESSIBILITY_TV_OEM_LINK";
    /** {@code Settings.ACTION_ACCESSIBILITY_SETTINGS}. */
    static final String ACCESSIBILITY = "android.settings.ACCESSIBILITY_SETTINGS";

    /** Actions for the Accessibility screen, in the order to try them. */
    static final String[] ACCESSIBILITY_ACTIONS = { ACCESSIBILITY_TV, ACCESSIBILITY };

    /** The TV's own picture menu, for the Control Center's Picture tile. On
     *  TCL it is {@code com.tcl.settings/.PictureActivity}; many TVs and the
     *  emulator have none, and then the tile is left out. */
    static final String PICTURE = "android.settings.DISPLAY_SETTINGS";
    /** TV Settings' exported "go to sleep" voice action
     *  ({@code device.display.daydream.DaydreamVoiceAction}). It starts the
     *  screensaver now (Ambient mode on Google TV) and needs no permission. */
    static final String SCREENSAVER = "com.google.android.pano.action.SLEEP";

    /** True for Google's placeholder apps (com.google.android.tv.frameworkpackagestubs
     *  on Google TV, com.android.tv.frameworkpackagestubs on Android TV). */
    static boolean isStub(String packageName) {
        return packageName != null && packageName.endsWith(".frameworkpackagestubs");
    }

    /** Whether an action that resolved to {@code packageName} (null: nothing
     *  resolved) leads to a real screen. */
    static boolean usable(String packageName) {
        return packageName != null && !isStub(packageName);
    }
}
