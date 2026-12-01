package tv.glass.launcher;

import android.app.Activity;
import android.view.KeyEvent;

/** Release copy: no key probe. See the debug source set. */
final class KeyProbe {
    private KeyProbe() {}

    static boolean active() {
        return false;
    }

    static boolean onServiceKey(KeyEvent event) {
        return false;
    }

    static SettingsSheet.Row settingsRow(Activity activity) {
        return null;
    }
}
