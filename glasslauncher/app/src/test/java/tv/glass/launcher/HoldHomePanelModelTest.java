package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import java.util.List;

import org.junit.Test;

public class HoldHomePanelModelTest {

    private static String kinds(List<HoldHomePanelModel.Item> items) {
        StringBuilder sb = new StringBuilder();
        for (HoldHomePanelModel.Item it : items) {
            if (sb.length() > 0) sb.append(',');
            sb.append(it.kind == HoldHomePanelModel.Kind.FAVORITE ? "F" + it.favorite : it.kind.name());
        }
        return sb.toString();
    }

    // --- items ---------------------------------------------------------------

    @Test public void items_favoritesThenAllButtons() {
        assertEquals("F0,F1,F2,HOME,INPUTS,BLUETOOTH,SLEEP,CONTROL_CENTER",
                kinds(HoldHomePanelModel.items(3, true, true, true)));
    }

    @Test public void items_dropButtonsThatDontApply() {
        // A streamer with no TV inputs and no Bluetooth, on Android 8 (no Sleep action).
        assertEquals("F0,HOME,CONTROL_CENTER", kinds(HoldHomePanelModel.items(1, false, false, false)));
    }

    @Test public void items_noFavoritesStillHasHomeAndSettings() {
        assertEquals("HOME,BLUETOOTH,CONTROL_CENTER", kinds(HoldHomePanelModel.items(0, false, true, false)));
        assertEquals("HOME,CONTROL_CENTER", kinds(HoldHomePanelModel.items(-3, false, false, false)));
    }

    @Test public void items_capFavoritesAtSeven() {
        List<HoldHomePanelModel.Item> items = HoldHomePanelModel.items(40, false, false, false);
        assertEquals(HoldHomePanelModel.MAX_FAVORITES + 2, items.size());
        assertEquals(6, items.get(6).favorite);
        assertEquals(HoldHomePanelModel.Kind.HOME, items.get(7).kind);
        assertFalse(items.get(6).isButton());
        assertTrue(items.get(7).isButton());
    }

    // --- move ----------------------------------------------------------------

    @Test public void move_stepsAndClampsWithoutWrapping() {
        assertEquals(1, HoldHomePanelModel.move(0, +1, 5));
        assertEquals(0, HoldHomePanelModel.move(0, -1, 5));
        assertEquals(4, HoldHomePanelModel.move(4, +1, 5));
        assertEquals(3, HoldHomePanelModel.move(4, -1, 5));
        assertEquals(0, HoldHomePanelModel.move(0, +1, 0));
    }

    // --- keys ----------------------------------------------------------------

    @Test public void keys_navigationAndActivation() {
        assertEquals(HoldHomePanelModel.KeyResult.MOVE_LEFT,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_DPAD_LEFT));
        assertEquals(HoldHomePanelModel.KeyResult.MOVE_RIGHT,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_DPAD_RIGHT));
        assertEquals(HoldHomePanelModel.KeyResult.ACTIVATE,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_DPAD_CENTER));
        assertEquals(HoldHomePanelModel.KeyResult.ACTIVATE,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_ENTER));
        assertEquals(HoldHomePanelModel.KeyResult.SWALLOW,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_DPAD_UP));
    }

    @Test public void keys_backHomeAndMenuClose() {
        assertEquals(HoldHomePanelModel.KeyResult.CLOSE,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_BACK));
        assertEquals(HoldHomePanelModel.KeyResult.CLOSE,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_HOME));
        assertEquals(HoldHomePanelModel.KeyResult.CLOSE,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_MENU));
    }

    @Test public void keys_volumeAndMediaReachTheAppAndKeepThePanel() {
        assertEquals(HoldHomePanelModel.KeyResult.PASS,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_VOLUME_UP));
        assertEquals(HoldHomePanelModel.KeyResult.PASS,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        assertFalse(HoldHomePanelModel.consumes(HoldHomePanelModel.KeyResult.PASS));
    }

    @Test public void keys_anythingElseClosesAndReachesTheApp() {
        assertEquals(HoldHomePanelModel.KeyResult.CLOSE_AND_PASS,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_CHANNEL_UP));
        assertEquals(HoldHomePanelModel.KeyResult.CLOSE_AND_PASS,
                HoldHomePanelModel.keyResult(KeyEvent.KEYCODE_PROG_RED));
        assertFalse(HoldHomePanelModel.consumes(HoldHomePanelModel.KeyResult.CLOSE_AND_PASS));
        assertTrue(HoldHomePanelModel.consumes(HoldHomePanelModel.KeyResult.ACTIVATE));
        assertTrue(HoldHomePanelModel.consumes(HoldHomePanelModel.KeyResult.SWALLOW));
    }

    // --- layout --------------------------------------------------------------

    @Test public void layout_fiveFavoritesMatchTheMockup() {
        // Five favorites and five buttons: 216 x 130 cards in a 1812 px bar.
        assertEquals(216, HoldHomePanelModel.cardWidth(5, 5));
        assertEquals(130, HoldHomePanelModel.cardHeight(216));
        assertEquals(1812, HoldHomePanelModel.barWidth(5, 5));
    }

    @Test public void layout_moreFavoritesShrinkCardsToFit() {
        for (int favorites = 1; favorites <= HoldHomePanelModel.MAX_FAVORITES; favorites++) {
            for (int buttons = 2; buttons <= 5; buttons++) {
                int w = HoldHomePanelModel.cardWidth(favorites, buttons);
                assertTrue("card " + w + " at " + favorites, w >= HoldHomePanelModel.CARD_MIN_W);
                assertTrue("card " + w + " at " + favorites, w <= HoldHomePanelModel.CARD_MAX_W);
                assertTrue("bar too wide at " + favorites + "/" + buttons,
                        HoldHomePanelModel.barWidth(favorites, buttons) <= HoldHomePanelModel.MAX_BAR_W);
            }
        }
        assertTrue(HoldHomePanelModel.cardWidth(7, 5) < HoldHomePanelModel.cardWidth(5, 5));
    }

    @Test public void layout_noFavoritesIsJustTheButtons() {
        assertEquals(0, HoldHomePanelModel.cardWidth(0, 2));
        assertEquals(2 * HoldHomePanelModel.BAR_PAD + HoldHomePanelModel.buttonsWidth(2),
                HoldHomePanelModel.barWidth(0, 2));
    }
}
