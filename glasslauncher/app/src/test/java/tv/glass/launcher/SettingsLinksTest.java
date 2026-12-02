package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SettingsLinksTest {

    @Test public void accessibility_triesTheTvSettingsPageFirst() {
        assertEquals(2, SettingsLinks.ACCESSIBILITY_ACTIONS.length);
        assertEquals("android.settings.ACCESSIBILITY_TV_OEM_LINK", SettingsLinks.ACCESSIBILITY_ACTIONS[0]);
        assertEquals("android.settings.ACCESSIBILITY_SETTINGS", SettingsLinks.ACCESSIBILITY_ACTIONS[1]);
    }

    @Test public void isStub_matchesGoogleTvAndAndroidTvPlaceholders() {
        // hometv (TCL, Android 11): ACCESSIBILITY_SETTINGS resolves here.
        assertTrue(SettingsLinks.isStub("com.google.android.tv.frameworkpackagestubs"));
        // Android TV 14 emulator: PRIVACY_SETTINGS resolves here.
        assertTrue(SettingsLinks.isStub("com.android.tv.frameworkpackagestubs"));
    }

    @Test public void isStub_leavesRealSettingsAlone() {
        assertFalse(SettingsLinks.isStub("com.android.tv.settings"));
        assertFalse(SettingsLinks.isStub("com.tcl.settings"));
        assertFalse(SettingsLinks.isStub(null));
    }

    @Test public void usable_needsARealPackage() {
        assertTrue(SettingsLinks.usable("com.android.tv.settings"));
        assertFalse(SettingsLinks.usable("com.google.android.tv.frameworkpackagestubs"));
        assertFalse(SettingsLinks.usable(null));
    }
}
