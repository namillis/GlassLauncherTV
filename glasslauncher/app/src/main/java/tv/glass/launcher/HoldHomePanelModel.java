package tv.glass.launcher;

import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure rules for the hold-Home panel ({@link HoldHomePanel}): which items it
 * shows, how the remote moves between them, what each key does while it is
 * open, and its layout in 1920 x 1080 design pixels. No Android state, so it
 * is unit-tested on the JVM like {@link HomeOverridePlan}. (The KeyEvent
 * key codes are compile-time constants and need no Android runtime.)
 *
 * <p>Layout is mockup option C ("bottom switcher",
 * glass-tvos/design/structure/cc-overlay): one solid bar along the bottom
 * holding the home-row favorites as cards, a divider, then round buttons.
 */
final class HoldHomePanelModel {

    /** At most this many favorites, the most the home row shows per row. */
    static final int MAX_FAVORITES = 7;

    // Design pixels (1920 x 1080), from the option C mockup.
    static final int SCREEN_W = 1920;
    static final int MAX_BAR_W = 1812;          // the mockup's bar at five favorites
    static final int BAR_H = 196;
    static final int BAR_BOTTOM_GAP = 50;      // bar bottom at y 1030
    static final int BAR_RADIUS = 52;
    static final int BAR_PAD = 40;
    static final int CARD_GAP = 24;
    static final int CARD_MAX_W = 216;
    static final int CARD_MIN_W = 140;
    static final int DIVIDER_W = 56;
    static final int BUTTON = 84;
    static final int BUTTON_GAP = 20;
    static final int PILL_H = 48;
    static final int PILL_GAP = 18;
    /** Height of the overlay strip: the bar, the label pill above it, and
     *  room for the selected card's glow. */
    static final int STRIP_H = BAR_BOTTOM_GAP + BAR_H + PILL_GAP + PILL_H + 18;

    /** Close the panel after this long without a key press, so it can never
     *  be left on screen. */
    static final long AUTO_HIDE_MS = 15_000L;

    enum Kind { FAVORITE, HOME, INPUTS, BLUETOOTH, SLEEP, CONTROL_CENTER }

    static final class Item {
        final Kind kind;
        /** Index into the favorites list for {@link Kind#FAVORITE}, else -1. */
        final int favorite;

        Item(Kind kind, int favorite) {
            this.kind = kind;
            this.favorite = favorite;
        }

        boolean isButton() {
            return kind != Kind.FAVORITE;
        }
    }

    /** What a key does while the panel is open. */
    enum KeyResult {
        MOVE_LEFT,
        MOVE_RIGHT,
        /** Run the selected item (and close the panel). */
        ACTIVATE,
        /** Close the panel; the key is used up. */
        CLOSE,
        /** Use the key up and do nothing (Up and Down). */
        SWALLOW,
        /** Not the panel's key: let the app behind have it, keep the panel. */
        PASS,
        /** Not the panel's key: close the panel and let the app have it. */
        CLOSE_AND_PASS
    }

    private HoldHomePanelModel() { }

    /** The panel's items in order: favorites, then the buttons that apply. */
    static List<Item> items(int favorites, boolean hasInputs, boolean hasBluetooth,
                            boolean canSleep) {
        int n = Math.max(0, Math.min(MAX_FAVORITES, favorites));
        ArrayList<Item> out = new ArrayList<>(n + 5);
        for (int i = 0; i < n; i++) out.add(new Item(Kind.FAVORITE, i));
        out.add(new Item(Kind.HOME, -1));
        if (hasInputs) out.add(new Item(Kind.INPUTS, -1));
        if (hasBluetooth) out.add(new Item(Kind.BLUETOOTH, -1));
        if (canSleep) out.add(new Item(Kind.SLEEP, -1));
        out.add(new Item(Kind.CONTROL_CENTER, -1));
        return Collections.unmodifiableList(out);
    }

    /** Left / Right without wrapping, like the home row. */
    static int move(int index, int direction, int size) {
        if (size <= 0) return 0;
        int next = index + (direction < 0 ? -1 : direction > 0 ? 1 : 0);
        return Math.max(0, Math.min(size - 1, next));
    }

    static KeyResult keyResult(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                return KeyResult.MOVE_LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                return KeyResult.MOVE_RIGHT;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                return KeyResult.ACTIVATE;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_MENU:
                return KeyResult.CLOSE;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return KeyResult.SWALLOW;
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_MUTE:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                return KeyResult.PASS;
            default:
                return KeyResult.CLOSE_AND_PASS;
        }
    }

    /** Whether the panel uses a key up: everything it acts on, so the app
     *  behind never sees half a key press. */
    static boolean consumes(KeyResult r) {
        return r != KeyResult.PASS && r != KeyResult.CLOSE_AND_PASS;
    }

    // ---------------------------------------------------------------- layout

    static int buttonsWidth(int buttons) {
        return buttons <= 0 ? 0 : buttons * BUTTON + (buttons - 1) * BUTTON_GAP;
    }

    /** Card width so the whole bar fits in {@link #MAX_BAR_W}: the mockup's
     *  216 at five favorites, narrower at six or seven, never under 140. */
    static int cardWidth(int favorites, int buttons) {
        if (favorites <= 0) return 0;
        int fixed = 2 * BAR_PAD + DIVIDER_W + buttonsWidth(buttons)
                + (favorites - 1) * CARD_GAP;
        int w = (MAX_BAR_W - fixed) / favorites;
        return Math.max(CARD_MIN_W, Math.min(CARD_MAX_W, w));
    }

    /** 5:3, like the home row's cards. */
    static int cardHeight(int cardWidth) {
        return Math.round(cardWidth * 0.6f);
    }

    static int barWidth(int favorites, int buttons) {
        int w = 2 * BAR_PAD + buttonsWidth(buttons);
        if (favorites > 0) {
            int cw = cardWidth(favorites, buttons);
            w += favorites * cw + (favorites - 1) * CARD_GAP + DIVIDER_W;
        }
        return w;
    }
}
