package tv.glass.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.util.SparseIntArray;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Debug-only screen for {@link KeyProbe}. Lists each button press newest
 * first: Android's key name and code, the scan code, the device that sent
 * it, how long it was held, and whether the Home button service's filter
 * ("service") or only this window ("app") saw it. Every press is also
 * appended to {@code files/key-probe.log} and logged under {@code
 * GlassKeyProbe}, so it can be read over adb:
 * {@code adb shell run-as tv.glass.launcher.debug cat files/key-probe.log}.
 *
 * <p>Start it from Default home &amp; backup &gt; Key probe, or with
 * {@code adb shell am start -n tv.glass.launcher.debug/tv.glass.launcher.KeyProbeActivity}.
 * Back closes it.
 */
public final class KeyProbeActivity extends Activity implements KeyProbe.Listener {

    private static final String TAG = "GlassKeyProbe";
    private static final String LOG_FILE = "key-probe.log";
    private static final int SHOWN = 16;

    private final ArrayDeque<String> lines = new ArrayDeque<>();
    /** Repeats seen per held key code, by path ("service" keys are offset). */
    private final SparseIntArray repeats = new SparseIntArray();
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private TextView status;
    private TextView list;
    /** Volume changes. On TVs Android handles the volume keys before the
     *  service's filter and doesn't pass them on, so this is the only sign
     *  that a volume button was pressed. */
    private final BroadcastReceiver volume = new BroadcastReceiver() {
        private long last;

        @Override public void onReceive(Context context, Intent intent) {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - last < 400) return;   // one line per press, not per stream
            last = now;
            record("system  volume changed, no key reached Glass", null);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        float d = getResources().getDisplayMetrics().density;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(0xFF1C1C1E);
        int pad = Math.round(48 * d);
        col.setPadding(pad, Math.round(32 * d), pad, pad);

        TextView title = new TextView(this);
        title.setText(R.string.key_probe_title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);

        TextView help = new TextView(this);
        help.setText(R.string.key_probe_help);
        help.setTextColor(0xFFB0B0B5);
        help.setTextSize(16);
        help.setPadding(0, Math.round(8 * d), 0, Math.round(8 * d));
        col.addView(help);

        status = new TextView(this);
        status.setTextColor(0xFFB0B0B5);
        status.setTextSize(16);
        col.addView(status);

        list = new TextView(this);
        list.setTextColor(Color.WHITE);
        list.setTextSize(15);
        list.setTypeface(Typeface.MONOSPACE);
        list.setGravity(Gravity.TOP);
        list.setPadding(0, Math.round(16 * d), 0, 0);
        col.addView(list);

        setContentView(col);
    }

    @Override protected void onResume() {
        super.onResume();
        boolean service = HomeOverridePlan.isServiceEnabled(
                Settings.Secure.getString(getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                getPackageName(), HomeButtonService.class.getName());
        status.setText(service ? R.string.key_probe_service_on : R.string.key_probe_service_off);
        String start = "# probe opened " + now() + ", Home button service "
                + (service ? "on" : "off");
        trimLog();
        append(start);
        KeyProbe.setListener(this);
        IntentFilter filter = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(volume, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(volume, filter);
        }
        render();
    }

    @Override protected void onPause() {
        KeyProbe.setListener(null);
        try {
            unregisterReceiver(volume);
        } catch (RuntimeException ignored) {
            // not registered
        }
        append("# probe closed " + now());
        super.onPause();
    }

    @Override protected void onDestroy() {
        writer.shutdown();
        super.onDestroy();
    }

    /** Keys that reach this window: all of them while the service is off,
     *  only Back while it is on. Everything is used up here; Back closes. */
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        onKey("app", event);
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                && event.getAction() == KeyEvent.ACTION_UP) {
            finish();
        }
        return true;
    }

    @Override public void onKey(String path, KeyEvent e) {
        int slot = e.getKeyCode() + ("service".equals(path) ? 100_000 : 0);
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0) repeats.put(slot, 0);
            else repeats.put(slot, repeats.get(slot) + 1);
            return;
        }
        if (e.getAction() != KeyEvent.ACTION_UP) return;
        if (repeats.indexOfKey(slot) < 0) return;   // its down came before the probe
        int reps = repeats.get(slot);
        repeats.delete(slot);
        record(describe(path, e, reps), shortLine(path, e));
    }

    /** Log the full line; show the short one (or the full one if null). */
    private void record(String full, String shown) {
        Log.i(TAG, full);
        append(full);
        lines.addFirst(shown != null ? shown : full);
        while (lines.size() > SHOWN) lines.removeLast();
        render();
    }

    /** The on-screen line: path, key, scan code, hold time, device. */
    static String shortLine(String path, KeyEvent e) {
        InputDevice dev = InputDevice.getDevice(e.getDeviceId());
        return path + "  " + KeyEvent.keyCodeToString(e.getKeyCode()).replace("KEYCODE_", "")
                + " (" + e.getKeyCode() + ")  scan " + e.getScanCode()
                + "  " + (e.getEventTime() - e.getDownTime()) + " ms"
                + "  " + (dev != null ? dev.getName() : "device " + e.getDeviceId());
    }

    /** One press, at its UP: what a remapping feature would match on. */
    static String describe(String path, KeyEvent e, int repeats) {
        StringBuilder sb = new StringBuilder();
        sb.append(path).append("  ")
                .append(KeyEvent.keyCodeToString(e.getKeyCode()))
                .append(" (").append(e.getKeyCode()).append(")")
                .append("  scan ").append(e.getScanCode())
                .append("  held ").append(e.getEventTime() - e.getDownTime()).append(" ms");
        if (repeats > 0) sb.append(", ").append(repeats).append(" repeats");
        InputDevice dev = InputDevice.getDevice(e.getDeviceId());
        if (dev != null) {
            sb.append("  from \"").append(dev.getName()).append("\"")
                    .append(String.format(Locale.US, " %04x:%04x",
                            dev.getVendorId(), dev.getProductId()));
        } else {
            sb.append("  from device ").append(e.getDeviceId());
        }
        sb.append(String.format(Locale.US, "  source 0x%x", e.getSource()));
        if ((e.getFlags() & KeyEvent.FLAG_FROM_SYSTEM) != 0) sb.append("  system");
        return sb.toString();
    }

    private void render() {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append('\n');
        if (lines.isEmpty()) sb.append(getString(R.string.key_probe_empty));
        list.setText(sb);
    }

    /** Start the log over once it passes this size (about 2,000 presses). */
    private static final long LOG_MAX_BYTES = 256 * 1024;

    /** Called before the "probe opened" line, so a capped log starts there. */
    private void trimLog() {
        final File f = new File(getFilesDir(), LOG_FILE);
        try {
            writer.execute(() -> {
                if (f.length() > LOG_MAX_BYTES && !f.delete()) Log.w(TAG, "trim");
            });
        } catch (RuntimeException ignored) {
            // Shut down: the probe is closing.
        }
    }

    private void append(String line) {
        final File f = new File(getFilesDir(), LOG_FILE);
        try {
            writer.execute(() -> {
                try (FileWriter w = new FileWriter(f, true)) {
                    w.write(line);
                    w.write('\n');
                } catch (IOException ex) {
                    Log.w(TAG, "write", ex);
                }
            });
        } catch (RuntimeException ignored) {
            // Shut down: the probe is closing.
        }
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }
}
