package tv.glass.launcher;

import android.app.Activity;
import android.content.Intent;
import android.util.SparseBooleanArray;
import android.view.KeyEvent;

/**
 * Debug-only key probe: shows every key the Home button service's key filter
 * sees while {@link KeyProbeActivity} is in front, to learn which buttons on
 * a real remote Glass could remap and what Android calls them.
 *
 * <p>While the probe is open the service keeps key filtering on and swallows
 * every key except Back, which reaches the probe so it can close. Keys the
 * system handles before the filter and doesn't pass on (Power, volume on
 * TVs, Assistant) never reach it and still do their usual thing; the probe
 * notes a volume change so that case is visible. The release copy does
 * nothing.
 */
final class KeyProbe {
    private KeyProbe() {}

    /** Receives each key event and which path saw it: "service" (the
     *  accessibility filter) or "app" (the probe's own window). Main thread. */
    interface Listener {
        void onKey(String path, KeyEvent event);
    }

    private static volatile Listener listener;

    static boolean active() {
        return listener != null;
    }

    /** Set while the probe is resumed, cleared when it pauses. */
    static void setListener(Listener l) {
        listener = l;
        taken.clear();
        HomeButtonService.refreshIfRunning();   // turn key filtering on or back
    }

    /** Keys whose first down the probe swallowed, so it swallows their
     *  repeats and up too. Main thread. */
    private static final SparseBooleanArray taken = new SparseBooleanArray();

    /** From {@link HomeButtonService#onKeyEvent}: record, and swallow
     *  everything but Back. A key that was already down when the probe
     *  opened (the OK press on its settings row) passes through, so its up
     *  reaches the window that got its down and the key doesn't stick. */
    static boolean onServiceKey(KeyEvent event) {
        Listener l = listener;
        if (l == null) return false;
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_BACK) {
            l.onKey("service", event);
            return false;
        }
        boolean mine = taken.get(code);
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            taken.put(code, true);
        } else if (!mine) {
            return false;
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            taken.delete(code);
        }
        l.onKey("service", event);
        return true;
    }

    /** A row on the Default home & backup page that opens the probe. */
    static SettingsSheet.Row settingsRow(Activity activity) {
        return new SettingsSheet.Row("key_probe", activity.getString(R.string.key_probe_title))
                .description(activity.getString(R.string.key_probe_row_desc))
                .onActivate(() -> activity.startActivity(new Intent(activity, KeyProbeActivity.class)));
    }
}
