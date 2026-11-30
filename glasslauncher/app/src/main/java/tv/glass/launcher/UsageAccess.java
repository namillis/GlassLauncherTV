package tv.glass.launcher;

import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import java.util.HashMap;
import java.util.Map;

/**
 * Android's Usage access, read for the Recent and Most used orders
 * ({@link AppUsage}). The user grants it on the system Usage access screen,
 * or the ADB setup grants it. Nothing read here is stored or sent anywhere:
 * the launcher keeps the latest numbers in memory to order its own lists.
 */
final class UsageAccess {

    private static final String TAG = "GlassUsage";

    private UsageAccess() { }

    /** Whether Android lets this app read usage stats. */
    @SuppressWarnings("deprecation")
    static boolean granted(Context context) {
        try {
            AppOpsManager ops = context.getSystemService(AppOpsManager.class);
            if (ops == null) return false;
            int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                            Process.myUid(), context.getPackageName())
                    : ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                            Process.myUid(), context.getPackageName());
            if (mode == AppOpsManager.MODE_DEFAULT) {
                return context.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS)
                        == PackageManager.PERMISSION_GRANTED;
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (RuntimeException e) {
            Log.w(TAG, "granted", e);
            return false;
        }
    }

    /**
     * Each package's last use and foreground time over
     * {@link AppUsage#MOST_USED_WINDOW_MS}, or {@code null} without access.
     * A binder call that can read the system's usage files, so call it off
     * the main thread.
     */
    static Map<String, AppUsage.Stat> read(Context context, long nowMs) {
        if (!granted(context)) return null;
        try {
            UsageStatsManager usm = context.getSystemService(UsageStatsManager.class);
            if (usm == null) return null;
            Map<String, UsageStats> raw = usm.queryAndAggregateUsageStats(
                    nowMs - AppUsage.MOST_USED_WINDOW_MS, nowMs);
            Map<String, AppUsage.Stat> out = new HashMap<>(raw != null ? raw.size() * 2 : 4);
            if (raw == null) return out;
            for (Map.Entry<String, UsageStats> e : raw.entrySet()) {
                UsageStats s = e.getValue();
                if (s == null) continue;
                out.put(e.getKey(), new AppUsage.Stat(s.getLastTimeUsed(),
                        s.getTotalTimeInForeground()));
            }
            return out;
        } catch (RuntimeException e) {
            Log.w(TAG, "read", e);
            return null;
        }
    }

    /** The system Usage access screen. */
    static Intent settingsIntent() {
        return new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
}
