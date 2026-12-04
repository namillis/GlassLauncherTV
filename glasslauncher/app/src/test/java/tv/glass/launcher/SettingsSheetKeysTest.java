package tv.glass.launcher;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import org.junit.Test;

public class SettingsSheetKeysTest {

    @Test public void okAndBackActOncePerPress() {
        assertTrue(SettingsSheet.ignoresRepeat(KeyEvent.KEYCODE_DPAD_CENTER));
        assertTrue(SettingsSheet.ignoresRepeat(KeyEvent.KEYCODE_ENTER));
        assertTrue(SettingsSheet.ignoresRepeat(KeyEvent.KEYCODE_BUTTON_A));
        assertTrue(SettingsSheet.ignoresRepeat(KeyEvent.KEYCODE_BACK));
        assertTrue(SettingsSheet.ignoresRepeat(KeyEvent.KEYCODE_ESCAPE));
    }

    @Test public void arrowsKeepRepeating() {
        assertFalse(SettingsSheet.ignoresRepeat(KeyEvent.KEYCODE_DPAD_UP));
        assertFalse(SettingsSheet.ignoresRepeat(KeyEvent.KEYCODE_DPAD_DOWN));
        assertFalse(SettingsSheet.ignoresRepeat(KeyEvent.KEYCODE_DPAD_LEFT));
        assertFalse(SettingsSheet.ignoresRepeat(KeyEvent.KEYCODE_DPAD_RIGHT));
    }
}
