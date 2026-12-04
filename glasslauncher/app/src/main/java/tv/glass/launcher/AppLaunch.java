package tv.glass.launcher;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * Opening an app the way the home row does. Shared by the home screen and by
 * the hold-Home bar when the home screen isn't running ({@link BarAppSource}),
 * so a card opens the same thing from either. Works from any context: every
 * intent is started with {@link Intent#FLAG_ACTIVITY_NEW_TASK}.
 */
final class AppLaunch {

    private AppLaunch() { /* no instances */ }

    enum Result { OK, INPUT_UNAVAILABLE, SHORTCUT_UNAVAILABLE, APP_UNAVAILABLE }

    /** @param anim launch-animation options, or null for the system default */
    static Result start(Context ctx, AppInfo app, Bundle anim) {
        // TV-input entry: switch to the passthrough source (HDMI/AV/...) via
        // the system Live-TV app instead of starting an activity.
        if (app.tvInputId != null) {
            return TvInputs.launch(ctx, app.tvInputId, anim) ? Result.OK : Result.INPUT_UNAVAILABLE;
        }
        if (app.shortcutId != null) {
            return PinnedShortcuts.launch(ctx, app, null, anim)
                    ? Result.OK : Result.SHORTCUT_UNAVAILABLE;
        }
        // Direct-intent fast path. PackageManager.getLaunchIntentForPackage
        // does two synchronous binder calls to discover the launcher
        // activity, but app.component already names it, and setComponent
        // starts the named activity without resolution. That saves 50-200 ms
        // per launch on stripped TV ROMs where PackageManager is slow. The
        // intent mirrors what getLaunchIntentForPackage returns (MAIN,
        // LAUNCHER, package, component, NEW_TASK), so apps that look at their
        // launching intent see the same shape.
        try {
            Intent fast = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setPackage(app.packageName)
                    .setComponent(app.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(fast, anim);
            return Result.OK;
        } catch (Exception ignored) {
            // Fall through to the slower paths, which have caught every
            // launch failure seen in production.
        }
        // Resolve the current launch intent through PackageManager and use it
        // as is. Reached when the direct intent failed, for example because
        // an update renamed the activity app.component names (audit F2).
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            Intent i = pm.getLeanbackLaunchIntentForPackage(app.packageName);
            if (i == null) i = pm.getLaunchIntentForPackage(app.packageName);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i, anim);
                return Result.OK;
            }
        } catch (Exception ignored) { /* last resort below */ }
        // Bare ACTION_MAIN + component, for the rare "resolution refuses but
        // the explicit component still launches" case seen in CrashLogger logs.
        try {
            Intent d = new Intent(Intent.ACTION_MAIN);
            d.setComponent(app.component);
            d.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(d, anim);
            return Result.OK;
        } catch (Exception e) {
            return Result.APP_UNAVAILABLE;
        }
    }
}
