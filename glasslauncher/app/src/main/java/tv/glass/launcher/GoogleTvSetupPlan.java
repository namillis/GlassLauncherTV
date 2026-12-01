package tv.glass.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Fixed shell-command plan used by the one-time local-ADB Google TV setup.
 *
 * <p>No user-supplied value is ever interpolated into a command. Keeping the
 * complete command surface here makes the elevated operation easy to audit and
 * prevents the setup UI from turning into an arbitrary shell.
 */
final class GoogleTvSetupPlan {

    static final String LAUNCHER_ACTIVITY = "tv.glass.launcher.LauncherActivity";
    static final String GOOGLE_TV_LAUNCHER = "com.google.android.apps.tv.launcherx";
    static final String GOOGLE_TV_SETUP = "com.google.android.tungsten.setupwraith";

    private GoogleTvSetupPlan() { }

    static String launcherHomeComponent(String applicationId) {
        if (applicationId == null || !applicationId.matches("[A-Za-z0-9_.$]+")) {
            throw new IllegalArgumentException("Invalid application ID");
        }
        return applicationId + "/" + LAUNCHER_ACTIVITY;
    }

    static String setHomeCommand(String component) {
        if (!isSafeComponent(component)) {
            throw new IllegalArgumentException("Invalid HOME component");
        }
        return "cmd package set-home-activity --user 0 " + component;
    }

    static boolean isSafeComponent(String component) {
        if (component == null) return false;
        return component.matches("[A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+");
    }

    static List<String> setupCommands(String homeComponent,
                                      boolean hasGoogleTvLauncher, boolean hasGoogleTvSetup) {
        ArrayList<String> commands = new ArrayList<>(5);
        // Best effort before disabling the competing packages, then repeat
        // after the package state changes so the final HOME resolution wins.
        commands.add(setHomeCommand(homeComponent));
        if (hasGoogleTvSetup) {
            commands.add("pm disable-user --user 0 " + GOOGLE_TV_SETUP);
        }
        if (hasGoogleTvLauncher) {
            commands.add("pm disable-user --user 0 " + GOOGLE_TV_LAUNCHER);
        }
        commands.add(setHomeCommand(homeComponent));
        // Usage access for the Recent and Most used orders, then TCL's Auto
        // Launch for the Home button service. Last, and best effort: the
        // takeover works without them, and only TCL TVs have the second one.
        String applicationId = homeComponent.substring(0, homeComponent.indexOf('/'));
        commands.add(grantUsageAccessCommand(applicationId));
        commands.add(allowAutoLaunchCommand(applicationId));
        return Collections.unmodifiableList(commands);
    }

    /** {@code appops set <id> APP_AUTO_START allow}: what TCL's Auto Launch
     *  Permission switch does, for this app only (see {@link TclAutoLaunch}).
     *  Fails harmlessly on TVs without that app op. */
    static String allowAutoLaunchCommand(String applicationId) {
        if (applicationId == null || !applicationId.matches("[A-Za-z0-9_.]+")) {
            throw new IllegalArgumentException("Invalid application ID");
        }
        return "appops set " + applicationId + " APP_AUTO_START allow";
    }

    /** {@code appops set <id> GET_USAGE_STATS allow}: what the system Usage
     *  access switch does, for this app only. */
    static String grantUsageAccessCommand(String applicationId) {
        if (applicationId == null || !applicationId.matches("[A-Za-z0-9_.]+")) {
            throw new IllegalArgumentException("Invalid application ID");
        }
        return "appops set " + applicationId + " GET_USAGE_STATS allow";
    }

    /** Setup steps whose failure does not fail the setup: the first
     *  set-home, which runs again after the packages are disabled, and the
     *  closing Usage access and Auto Launch grants. */
    static boolean setupStepIsBestEffort(int index, int count) {
        return index == 0 || index >= count - 2;
    }

    static List<String> restoreCommands(String homeComponent,
                                        boolean hasGoogleTvLauncher, boolean hasGoogleTvSetup,
                                        String previousHomeComponent) {
        if (!isSafeComponent(homeComponent)) {
            throw new IllegalArgumentException("Invalid current HOME component");
        }
        ArrayList<String> commands = new ArrayList<>(3);
        if (hasGoogleTvLauncher) {
            commands.add("pm enable --user 0 " + GOOGLE_TV_LAUNCHER);
        }
        if (hasGoogleTvSetup) {
            commands.add("pm enable --user 0 " + GOOGLE_TV_SETUP);
        }
        if (isSafeComponent(previousHomeComponent)
                && !homeComponent.equals(previousHomeComponent)) {
            commands.add(setHomeCommand(previousHomeComponent));
        }
        return Collections.unmodifiableList(commands);
    }

    static boolean responseLooksSuccessful(int exitCode, String output) {
        if (exitCode != 0) return false;
        if (output == null || output.isEmpty()) return true;
        String lower = output.toLowerCase(java.util.Locale.ROOT);
        return !lower.contains("error:")
                && !lower.contains("exception")
                && !lower.contains("unknown command")
                && !lower.contains("not allowed");
    }
}
