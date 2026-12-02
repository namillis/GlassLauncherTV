package tv.glass.launcher;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure rules for the Control Center (option A, design/settings-ia): which
 * tiles it shows and in what order. No Android state, so it is unit-tested
 * on the JVM like {@link HoldHomePanelModel}.
 *
 * <p>Tiles sit two to a line: Wi-Fi or Ethernet and Bluetooth, then Inputs
 * and Picture, then Sleep timer and Screensaver. A tile is left out when the
 * TV has nothing behind it, and the rest close up. Under the tiles come the Glass settings
 * and TV settings rows, then the Sleep and Accessibility buttons.
 */
final class ControlCenterLayout {

    static final String NETWORK = "network";
    static final String BLUETOOTH = "bluetooth";
    static final String INPUTS = "inputs";
    static final String PICTURE = "picture";
    static final String SLEEP_TIMER = "sleep_timer";
    static final String SCREENSAVER = "screensaver";

    static final String GLASS_SETTINGS = "glass_settings";
    static final String TV_SETTINGS = "tv_settings";
    static final String SLEEP = "sleep";
    static final String ACCESSIBILITY = "accessibility";

    private ControlCenterLayout() {}

    /** Tile keys in order for a TV with (or without) each feature. The
     *  network tile is always there: it also says when there is no network.
     *  {@code sleepTimer} is whether Android has the sleep action (9 and
     *  later); the tile shows, faded, while the Home button service is off. */
    static List<String> tiles(boolean bluetooth, boolean inputs, boolean picture,
                              boolean sleepTimer, boolean screensaver) {
        List<String> out = new ArrayList<>();
        out.add(NETWORK);
        if (bluetooth) out.add(BLUETOOTH);
        if (inputs) out.add(INPUTS);
        if (picture) out.add(PICTURE);
        if (sleepTimer) out.add(SLEEP_TIMER);
        if (screensaver) out.add(SCREENSAVER);
        return out;
    }
}
