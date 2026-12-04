package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import org.junit.Test;

/** {@link RemoteButtons}: which buttons can get an action, and their names. */
public class RemoteButtonsTest {

    @Test public void protectedButtonsKeepTheirJobs() {
        int[] kept = {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_VOLUME_UP,
                KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER,
                KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_UNKNOWN,
        };
        for (int kc : kept) assertFalse("key " + kc, RemoteButtons.isRemappable(kc));
    }

    @Test public void otherButtonsCanBeRemapped() {
        int[] remappable = {
                KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_CAPTIONS,
                KeyEvent.KEYCODE_TV_INPUT, KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_CHANNEL_UP,
                KeyEvent.KEYCODE_PROFILE_SWITCH, 4062, 4020, 4514,
        };
        for (int kc : remappable) assertTrue("key " + kc, RemoteButtons.isRemappable(kc));
    }

    @Test public void actionsAreTokensAndPackagesAreApps() {
        assertTrue(RemoteButtons.isAction(RemoteButtons.NONE));
        assertTrue(RemoteButtons.isAction(RemoteButtons.CONTROL_CENTER));
        assertTrue(RemoteButtons.isValidValue(RemoteButtons.CONTROL_CENTER));
        assertFalse(RemoteButtons.isAction("com.nuvio"));
        assertFalse(RemoteButtons.isAction(null));
        assertTrue(RemoteButtons.isValidValue("com.nuvio"));
        assertTrue(RemoteButtons.isValidValue(RemoteButtons.SLEEP));
        assertFalse(RemoteButtons.isValidValue("@unknown"));
        assertFalse(RemoteButtons.isValidValue(""));
        assertFalse(RemoteButtons.isValidValue(null));
    }

    @Test public void quickBarKeepsTheTokenSavedBeforeTheRename() {
        // Buttons set to "Control Center" before the Quick bar got its name
        // were saved as @control_center and must still open the bar.
        assertEquals("@control_center", RemoteButtons.QUICK_BAR);
        assertTrue(RemoteButtons.isValidValue(RemoteButtons.QUICK_BAR));
        assertFalse(RemoteButtons.QUICK_BAR.equals(RemoteButtons.CONTROL_CENTER));
    }

    @Test public void tclNamesFromTheButtonPass() {
        assertEquals("Netflix", RemoteButtons.tclName(4062));
        assertEquals("Prime Video", RemoteButtons.tclName(4099));
        assertEquals("TCL Channel", RemoteButtons.tclName(4020));
        assertEquals("123", RemoteButtons.tclName(4056));
        assertNull(RemoteButtons.tclName(KeyEvent.KEYCODE_TV_INPUT));
    }

    @Test public void commonTvButtonsHaveRemoteNames() {
        assertEquals("Input", RemoteButtons.commonName(KeyEvent.KEYCODE_TV_INPUT));
        assertEquals("Channel up", RemoteButtons.commonName(KeyEvent.KEYCODE_CHANNEL_UP));
        assertEquals("Profile", RemoteButtons.commonName(KeyEvent.KEYCODE_PROFILE_SWITCH));
        assertEquals("7", RemoteButtons.commonName(KeyEvent.KEYCODE_7));
        assertNull(RemoteButtons.commonName(4062));
    }

    @Test public void androidKeyNamesReadAsWords() {
        assertEquals("TV zoom mode", RemoteButtons.prettyKeyName("KEYCODE_TV_ZOOM_MODE"));
        assertEquals("Info", RemoteButtons.prettyKeyName("KEYCODE_INFO"));
        // Acronyms stay uppercase.
        assertEquals("TV input HDMI 1", RemoteButtons.prettyKeyName("KEYCODE_TV_INPUT_HDMI_1"));
        assertEquals("CC", RemoteButtons.prettyKeyName("KEYCODE_CC"));
        assertEquals("3D mode", RemoteButtons.prettyKeyName("KEYCODE_3D_MODE"));
        assertEquals("DVR", RemoteButtons.prettyKeyName("KEYCODE_DVR"));
        // Android gives just the number for codes it doesn't know.
        assertNull(RemoteButtons.prettyKeyName("4062"));
        assertNull(RemoteButtons.prettyKeyName("KEYCODE_"));
        assertNull(RemoteButtons.prettyKeyName(null));
    }
}
