package tv.glass.launcher;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;

import org.junit.Test;

public class ControlCenterLayoutTest {

    @Test public void everyTile_inPairs_networkBluetooth_inputsPicture_sleepTimerScreensaver() {
        // hometv (TCL): HDMI inputs and TCL's picture menu.
        assertEquals(Arrays.asList("network", "bluetooth", "inputs", "picture", "sleep_timer", "screensaver"),
                ControlCenterLayout.tiles(true, true, true, true, true));
    }

    @Test public void missingFeatures_closeUp() {
        // The Android TV emulator: no inputs and no picture menu.
        assertEquals(Arrays.asList("network", "bluetooth", "sleep_timer", "screensaver"),
                ControlCenterLayout.tiles(true, false, false, true, true));
        // A box with inputs but no Bluetooth or picture menu.
        assertEquals(Arrays.asList("network", "inputs", "sleep_timer", "screensaver"),
                ControlCenterLayout.tiles(false, true, false, true, true));
        // Android 8: no sleep action, so no Sleep timer.
        assertEquals(Arrays.asList("network", "bluetooth", "screensaver"),
                ControlCenterLayout.tiles(true, false, false, false, true));
    }

    @Test public void networkTile_isAlwaysThere() {
        assertEquals(Arrays.asList("network"), ControlCenterLayout.tiles(false, false, false, false, false));
    }

    @Test public void screensaverAction_isTvSettingsSleepVoiceAction() {
        assertEquals("com.google.android.pano.action.SLEEP", SettingsLinks.SCREENSAVER);
        assertEquals("android.settings.DISPLAY_SETTINGS", SettingsLinks.PICTURE);
    }
}
