package tv.glass.launcher;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * TCL TVs' Auto Launch Permission, in the TCL Guard app (Permission Shield).
 *
 * <p>TCL's system refuses to start an app's process for a service bind
 * unless the app has this permission, the app op {@code android:auto_start}.
 * Without it, the Home button service doesn't come back once Glass's process
 * is gone: after an update, a crash, or TCL's memory manager stopping Glass.
 * Android then marks the service as crashed and doesn't retry until it is
 * turned off and on. Seen on a TCL Android 11 TV, whose log says
 * "forbid bind service" for {@code HomeButtonService}.
 *
 * <p>TCL Guard sets the permission itself while its Auto manager is on, which
 * is the default, so the user has to close Auto manager to allow Glass. The
 * one-time ADB setup allows it directly instead (see
 * {@link GoogleTvSetupPlan#allowAutoLaunchCommand}).
 */
final class TclAutoLaunch {

    /** The app op behind the permission. Other TVs don't have it. */
    static final String OP = "android:auto_start";
    /** TCL Guard's permission list, opened on one permission's page. */
    static final String ACTION_APP_PERMISSION = "com.tcl.guard.action.AppPermission";
    static final String EXTRA_PAGE = "safety_guard_intent_extra_name";
    /** The page number for Auto Launch Permission (1 is Microphone, 3 is
     *  Relevance Start), read on the TV. */
    static final int PAGE_AUTO_LAUNCH = 2;
    /** TCL Guard's Permission Shield, one step above that page. */
    static final String ACTION_PERMISSION_SHIELD = "com.tcl.guard.action.PermissionShield";

    /** This TV has no TCL Auto Launch permission. */
    static final int ABSENT = -1;

    private TclAutoLaunch() { }

    /** Glass's own mode for the permission ({@link AppOpsManager#MODE_ALLOWED}
     *  and so on), or {@link #ABSENT}. Needs no permission. */
    static int mode(Context context) {
        try {
            AppOpsManager ops = context.getSystemService(AppOpsManager.class);
            if (ops == null) return ABSENT;
            int uid = context.getApplicationInfo().uid;
            String pkg = context.getPackageName();
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? ops.unsafeCheckOpNoThrow(OP, uid, pkg)
                    : ops.checkOpNoThrow(OP, uid, pkg);
        } catch (RuntimeException e) {
            // IllegalArgumentException "Unknown operation string": not a TCL TV.
            return ABSENT;
        }
    }

    /** Whether the Home button page shows the Auto Launch row: the service is
     *  switched on, the TV has the permission, and Glass doesn't have it. */
    static boolean needsAttention(boolean serviceEnabled, int mode) {
        return serviceEnabled && mode != ABSENT && mode != AppOpsManager.MODE_ALLOWED;
    }

    /** Auto Launch Permission's page, then Permission Shield if that fails. */
    static Intent[] settingsIntents() {
        return new Intent[] {
                new Intent(ACTION_APP_PERMISSION)
                        .putExtra(EXTRA_PAGE, PAGE_AUTO_LAUNCH)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                new Intent(ACTION_PERMISSION_SHIELD)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        };
    }
}
