package tv.glass.launcher;

import android.view.InputDevice;
import android.view.KeyEvent;

import java.util.Locale;

/**
 * Remote buttons (Settings &gt; Remote &gt; Your buttons): which
 * buttons can get a new action, the actions besides opening an app, and how
 * a button is named. Pure Java, so the rules are unit tested.
 *
 * <p>A button's action is saved in the key map ({@link KeymapStore}) as
 * {@code keycode=value}: an app's package name, or one of the {@code @}
 * tokens below. Package names never start with {@code @}.
 */
final class RemoteButtons {
    private RemoteButtons() {}

    /** Ignore the button: Glass takes the press and does nothing. */
    static final String NONE = "@none";
    /** Glass's home screen. */
    static final String HOME = "@home";
    /** The app grid. */
    static final String ALL_APPS = "@all_apps";
    /** The Quick bar, the hold-Home bar drawn by the Home button service;
     *  without the service, on Glass, the Control Center. */
    static final String QUICK_BAR = "@quick_bar";
    /** The Quick bar's token in pre-release 2.0 builds, from when the bar
     *  was called the Control Center. {@link #upgrade} reads it as
     *  {@link #QUICK_BAR}. */
    static final String OLD_QUICK_BAR = "@control_center";
    /** Glass's Control Center, the corner panel on the home screen. */
    static final String CONTROL_CENTER = "@control_center_panel";
    /** The TV inputs page. */
    static final String INPUTS = "@inputs";
    /** Put the TV to sleep. */
    static final String SLEEP = "@sleep";

    private static final String[] ACTIONS = {NONE, HOME, ALL_APPS, QUICK_BAR, CONTROL_CENTER, INPUTS, SLEEP};

    /** Buttons that keep their jobs: moving around and choosing (the arrows,
     *  OK, Back), Home (the Home button service's), volume, mute, power and
     *  the mic or search button. On most TVs the volume, power and mic
     *  buttons never reach Glass anyway. */
    static boolean isProtected(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_DPAD_UP_LEFT:
            case KeyEvent.KEYCODE_DPAD_UP_RIGHT:
            case KeyEvent.KEYCODE_DPAD_DOWN_LEFT:
            case KeyEvent.KEYCODE_DPAD_DOWN_RIGHT:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_MUTE:
            case KeyEvent.KEYCODE_POWER:
            case KeyEvent.KEYCODE_TV_POWER:
            case KeyEvent.KEYCODE_SLEEP:
            case KeyEvent.KEYCODE_SOFT_SLEEP:
            case KeyEvent.KEYCODE_WAKEUP:
            case KeyEvent.KEYCODE_SEARCH:
            case KeyEvent.KEYCODE_ASSIST:
            case KeyEvent.KEYCODE_VOICE_ASSIST:
                return true;
            default:
                return isTextKey(keyCode);
        }
    }

    /** Keys only a keyboard has, which type text: letters, space, Tab, Del,
     *  punctuation and the number pad. They stay text, so typing in an app
     *  never runs a button (with Works in any app on, the Home button
     *  service sees every key). TV remotes don't have them. */
    static boolean isTextKey(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_PERIOD) return true;
        if (keyCode >= KeyEvent.KEYCODE_GRAVE && keyCode <= KeyEvent.KEYCODE_AT) return true;
        if (keyCode >= KeyEvent.KEYCODE_NUMPAD_0 && keyCode <= KeyEvent.KEYCODE_NUMPAD_RIGHT_PAREN) {
            return true;
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_TAB:
            case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_DEL:
            case KeyEvent.KEYCODE_FORWARD_DEL:
            case KeyEvent.KEYCODE_PLUS:
                return true;
            default:
                return false;
        }
    }

    /** Keys a TV remote shares with a keyboard: the number buttons, * and #.
     *  Remappable from a remote, but not from a full keyboard, where they
     *  type text. */
    static boolean isSharedTypingKey(int keyCode) {
        return keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_POUND;
    }

    /** A button the user can give a new action. */
    static boolean isRemappable(int keyCode) {
        return keyCode > KeyEvent.KEYCODE_UNKNOWN && !isProtected(keyCode);
    }

    /** As above for one press: a number key typed on a full keyboard is
     *  text, not a remote button. The device is looked up only for those. */
    static boolean isRemappable(KeyEvent event) {
        int keyCode = event.getKeyCode();
        if (!isRemappable(keyCode)) return false;
        if (!isSharedTypingKey(keyCode)) return true;
        InputDevice device = event.getDevice();
        return device == null || device.getKeyboardType() != InputDevice.KEYBOARD_TYPE_ALPHABETIC;
    }

    /** A saved value in today's form: {@link #OLD_QUICK_BAR} becomes
     *  {@link #QUICK_BAR}; anything else is returned as is. */
    static String upgrade(String value) {
        return OLD_QUICK_BAR.equals(value) ? QUICK_BAR : value;
    }

    /** One of the action tokens above (not an app). */
    static boolean isAction(String value) {
        return value != null && value.startsWith("@");
    }

    /** A value the key map keeps: a known action token, or a package name. */
    static boolean isValidValue(String value) {
        if (value == null || value.isEmpty()) return false;
        if (!isAction(value)) return true;
        for (String a : ACTIONS) if (a.equals(value)) return true;
        return false;
    }

    /** TCL's own key codes on its TV remotes (BT_RC923 and similar), read
     *  from a key probe pass on a TCL Android 11 TV. Android has no names for
     *  them; other brands may use the same numbers for something else, so
     *  these names apply only on TCL TVs. English, like TCL's labels. */
    static String tclName(int keyCode) {
        switch (keyCode) {
            case 4001: return "Live TV";
            case 4020: return "TCL Channel";
            case 4056: return "123";
            case 4062: return "Netflix";
            case 4065: return "YouTube";
            case 4077: return "Settings";
            case 4099: return "Prime Video";
            case 4137: return "TCL Home";
            case 4158: return "TV Plus";
            case 4160: return "Apple TV";
            case 4514: return "Menu";
            default: return null;
        }
    }

    /** Names for TV remote buttons Android knows, as remotes label them.
     *  Null for others. */
    static String commonName(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            return Integer.toString(keyCode - KeyEvent.KEYCODE_0);
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_TV_INPUT:           return "Input";
            case KeyEvent.KEYCODE_INFO:               return "Info";
            case KeyEvent.KEYCODE_CHANNEL_UP:         return "Channel up";
            case KeyEvent.KEYCODE_CHANNEL_DOWN:       return "Channel down";
            case KeyEvent.KEYCODE_LAST_CHANNEL:       return "Last channel";
            case KeyEvent.KEYCODE_PROFILE_SWITCH:     return "Profile";
            case KeyEvent.KEYCODE_GUIDE:              return "Guide";
            case KeyEvent.KEYCODE_SETTINGS:           return "Settings";
            case KeyEvent.KEYCODE_BOOKMARK:           return "Bookmark";
            case KeyEvent.KEYCODE_DVR:                return "DVR";
            case KeyEvent.KEYCODE_TV:                 return "TV";
            case KeyEvent.KEYCODE_TV_TELETEXT:        return "Teletext";
            case KeyEvent.KEYCODE_ALL_APPS:           return "Apps";
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:   return "Play/pause";
            case KeyEvent.KEYCODE_MEDIA_PLAY:         return "Play";
            case KeyEvent.KEYCODE_MEDIA_PAUSE:        return "Pause";
            case KeyEvent.KEYCODE_MEDIA_STOP:         return "Stop";
            case KeyEvent.KEYCODE_MEDIA_REWIND:       return "Rewind";
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: return "Fast forward";
            case KeyEvent.KEYCODE_MEDIA_NEXT:         return "Next";
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:     return "Previous";
            case KeyEvent.KEYCODE_MEDIA_RECORD:       return "Record";
            case KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK:  return "Audio";
            default:                                  return null;
        }
    }

    /**
     * A readable name from Android's key name ({@code KeyEvent.keyCodeToString}),
     * for buttons {@link #commonName} doesn't cover: {@code "KEYCODE_TV_ZOOM_MODE"}
     * becomes {@code "TV zoom mode"}. Android returns just the number for
     * codes it doesn't know; then this returns null and the caller shows
     * "Button 285".
     */
    static String prettyKeyName(String keyCodeString) {
        if (keyCodeString == null || !keyCodeString.startsWith("KEYCODE_")) return null;
        String rest = keyCodeString.substring("KEYCODE_".length());
        if (rest.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (String word : rest.split("_")) {
            if (word.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            String lower = word.toLowerCase(Locale.US);
            switch (lower) {
                case "tv": case "hdmi": case "dvr": case "cc": case "3d":
                    sb.append(word.toUpperCase(Locale.US));
                    break;
                default:
                    sb.append(lower);
                    break;
            }
        }
        if (sb.length() == 0) return null;
        sb.setCharAt(0, Character.toUpperCase(sb.charAt(0)));
        return sb.toString();
    }
}
