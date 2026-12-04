package tv.glass.launcher;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Optional Home-button service for Google TV / Android TV (issue #45).
 *
 * <p>On Google TV the remote's Home key always goes to Google's launcher, and
 * the only full fix is the one-time ADB setup ({@link GoogleTvSetup}). This
 * service is the no-ADB alternative: it filters the Home key and brings Glass
 * to the front, and as a fallback it reclaims the foreground when a stock
 * launcher window appears on boot, on wake, or from a HOME intent. Holding
 * Home opens the Quick bar ({@link HoldHomePanel}) over the
 * current app, with or without the ADB setup.
 *
 * <p>Design notes, all load-bearing:
 * <ul>
 *   <li><b>Filtering only when needed.</b> Key filtering is requested at
 *       runtime only ({@link HomeOverridePlan#wantsKeyFiltering}): while Glass
 *       is not the default Home, or while the hold-Home setting is on, and not
 *       during the volume pause. With Glass already Home and the setting off
 *       (the ADB setup) the service does nothing and filtering stays off, so
 *       the two approaches never fight and volume holds are untouched. The
 *       config XML leaves filtering off.</li>
 *   <li><b>{@link #onKeyEvent} stays trivial.</b> Every key on the device
 *       passes through it while filtering is on. Any key that isn't Home, and
 *       isn't for an open panel, returns immediately with no allocation and no
 *       binder call; Android disables a service that throws from a callback,
 *       so everything is wrapped.</li>
 *   <li><b>Volume long-press.</b> On TV, key filtering makes the system handle
 *       volume itself and drop the event, which kills key auto-repeat (holding
 *       volume stops ramping). Matching Projectivy / CleanYourTV, a
 *       VOLUME_CHANGED broadcast pauses key filtering for a few seconds so a
 *       hold repeats; the window-state reclaim still works during the pause.
 *       While the panel is open there is no pause, because the panel gets its
 *       arrow keys through filtering.</li>
 *   <li><b>Remote buttons.</b> With at least one button given an action,
 *       filtering is on while Glass's home screen is in front, and everywhere
 *       with "Works in any app" on. Over another app the service runs the
 *       action; over Glass it hands the button to Glass, because the TV keeps
 *       some buttons (TCL's app buttons) from the window. While "Add a
 *       button" is open, the next remappable button goes to it. Other keys
 *       pass straight through.</li>
 *   <li><b>No screen content.</b> {@code canRetrieveWindowContent=false} and
 *       {@code isAccessibilityTool=false} in the config XML; only the Home key,
 *       the panel's keys while it is open, the assigned shortcut buttons with
 *       that setting on, and the foreground launcher package are read.</li>
 * </ul>
 */
public final class HomeButtonService extends AccessibilityService implements HoldHomePanel.Actions {

    private static final String TAG = "GlassHomeBtn";

    /** Hold time at or beyond which a Home press counts as a long press.
     *  Shorter than Hold OK (600 ms, SettingsSheet.LONG_PRESS_MS) on purpose:
     *  the Quick bar opens while Home is still down, like tvOS, and a short
     *  Home press is never held this long. */
    private static final long LONG_PRESS_MS = 500L;
    /** How long key filtering is paused after a volume change (see class doc). */
    private static final long VOLUME_PAUSE_MS = 4_000L;
    /** Reclaim suppression window after our own launch or a long press. */
    private static final long SUPPRESS_MS = 1_500L;
    /** AudioService's volume broadcast. Not a public constant, but a stable
     *  string; the receiver only flips a timer, so a rename degrades to "no
     *  volume pause", never a crash. */
    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";

    private final Handler handler = new Handler(Looper.getMainLooper());

    /** The connected service, so code in the same process (the ADB setup and
     *  restore, the settings panel) can ask it to re-check the default Home.
     *  Written on the main thread; read from any thread, and the work itself
     *  is always posted back to the main thread. */
    private static volatile HomeButtonService running;

    /** Cached "is Glass the default Home". Refreshed on connect, when a stock
     *  launcher window appears, after each Home press the service handles, and
     *  when {@link #refreshIfRunning()} is called; never inside a key callback. */
    private volatile boolean glassIsHome = false;
    /** The Hold Home setting (Quick bar or Android recents), read with the default Home. */
    private volatile boolean holdPanelOn = HoldHomePanel.DEFAULT_HOLD_HOME;
    /** True while key filtering is paused after a volume change. */
    private volatile boolean filteringPaused = false;
    /** Whether FLAG_REQUEST_FILTER_KEY_EVENTS is currently requested, so the
     *  service only calls setServiceInfo when the state actually changes. The
     *  config XML leaves the flag off, so filtering starts off. */
    private boolean filteringOn = false;

    private HoldHomePanel panel;
    /** The bar's apps while the launcher isn't running (see BarAppSource),
     *  and the apps Button shortcuts open from other apps. */
    private BarAppSource barApps;
    /** Remote buttons with an action: keycode to an app's package or a
     *  {@link RemoteButtons} token. Main thread. */
    private SparseArray<String> shortcutKeys = new SparseArray<>();
    /** Remote buttons' "Works in any app". Off: the service catches the
     *  buttons only while Glass is in front. */
    private volatile boolean shortcutsAnyApp = false;
    /** "Add a button" is open in Glass: the next remappable button goes to
     *  it (see {@link #setCapture}). */
    private static volatile boolean capturing = false;
    /** A Home press is down and the service consumed its DOWN. */
    private boolean homeHeld = false;
    /** The long-press timer ran for the current Home press. */
    private boolean longRan = false;
    /** A key the panel used up on its DOWN; its UP is swallowed too, even if
     *  the panel has closed since, so the app behind never sees half a press. */
    private int swallowUpKey = -1;

    private long lastForwardTime = 0L;
    private long lastLongPressTime = 0L;

    private final BroadcastReceiver volumeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            onVolumeChanged();
        }
    };

    private final Runnable resumeFiltering = new Runnable() {
        @Override public void run() {
            filteringPaused = false;
            updateKeyFiltering();
        }
    };

    /** The Sleep timer ({@link SleepTimer}): when it is due, in
     *  {@code SystemClock.elapsedRealtime()}, and the choice it was set to;
     *  0 for both when off. Static so the Control Center can read them, and
     *  written on the main thread. The timer lives only while the service is
     *  connected. */
    private static volatile long sleepDueAt = 0L;
    private static volatile int sleepMinutes = 0;

    private final Runnable sleepTimerDue = new Runnable() {
        @Override public void run() {
            clearSleepTimer();
            sleep();
        }
    };

    /** The screen went off some other way (the power button, the TV's own
     *  timer): the Sleep timer is no longer needed, so it is cleared and
     *  doesn't fire after the TV wakes. */
    private final BroadcastReceiver screenOffReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            handler.removeCallbacks(sleepTimerDue);
            clearSleepTimer();
        }
    };

    private final Runnable refreshHome = new Runnable() {
        @Override public void run() {
            refreshGlassIsHome();
        }
    };

    /** Home has been held for {@link #LONG_PRESS_MS}: open the panel now,
     *  while it is still held, the way tvOS opens its Control Center. */
    private final Runnable longPressTimer = new Runnable() {
        @Override public void run() {
            if (!homeHeld) return;
            longRan = true;
            doLongPressHome();
        }
    };

    /** Re-check whether Glass is the default Home and the hold-Home setting,
     *  and turn key filtering on or off to match. Safe to call when the
     *  service is off. Call it after anything in the app that can change the
     *  default Home or the setting. */
    static void refreshIfRunning() {
        HomeButtonService service = running;
        if (service != null) service.handler.post(service.refreshAll);
    }

    /** True while the system has the service connected. It runs in the home
     *  screen's process, so the settings page can tell a service that is
     *  switched on but not running (see {@link HomeOverridePlan.Status#STOPPED}). */
    static boolean isConnected() {
        return running != null;
    }

    /** {@link #refreshHome}, plus the saved app list, which a new shortcut
     *  may need. */
    private final Runnable refreshAll = new Runnable() {
        @Override public void run() {
            refreshGlassIsHome();
            BarAppSource b = barApps;
            if (b != null) b.refresh();
        }
    };

    /** The service can run without Glass's home screen (after an update),
     *  so it installs the crash log too. Idempotent (audit F13). */
    @Override
    public void onCreate() {
        super.onCreate();
        CrashLogger.install(this);
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        try {
            running = this;
            panel = new HoldHomePanel(this, this);
            barApps = new BarAppSource(this);
            HoldHomePanel.setFallback(barApps);
            registerVolumeReceiver();
            registerScreenOffReceiver();
            refreshGlassIsHome();
            updateKeyFiltering();
        } catch (Throwable t) {
            Log.w(TAG, "onServiceConnected", t);
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        try {
            if (event == null) return false;
            // Debug builds' key probe sees every key while it is open.
            if (KeyProbe.active()) return KeyProbe.onServiceKey(event);
            int keyCode = event.getKeyCode();
            boolean isDown = event.getAction() == KeyEvent.ACTION_DOWN;

            // The panel is open: it gets the remote's keys.
            HoldHomePanel p = panel;
            if (p != null && p.isShowing()) {
                // The UP of the remote button that opened the panel.
                if (!isDown && keyCode == swallowUpKey && keyCode != KeyEvent.KEYCODE_HOME) {
                    swallowUpKey = -1;
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_HOME && !isDown && homeHeld) {
                    // The UP of the press that opened the panel.
                    endHomePress();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_HOME && isDown && event.getRepeatCount() > 0) {
                    return true;   // the opening press, still held
                }
                // A remote button with an action does its own job over the
                // bar, not the TV's: a Quick bar button closes the bar, any
                // other closes it and runs its action.
                if (isDown && event.getRepeatCount() == 0 && RemoteButtons.isRemappable(event)) {
                    String value = shortcutKeys.get(keyCode);
                    boolean inFront = LauncherActivity.inFront;
                    if (HomeOverridePlan.takesShortcut(value != null, shortcutsAnyApp, inFront)
                            && !(inFront && appKnownGone(value))) {
                        boolean taken = true;
                        if (RemoteButtons.QUICK_BAR.equals(value)) {
                            p.hide();
                        } else {
                            p.hideNow();
                            if (inFront) {
                                handler.post(() -> LauncherActivity.runRemoteButtonInFront(keyCode));
                            } else {
                                taken = runRemoteButton(value);
                            }
                        }
                        if (taken) swallowUpKey = keyCode;
                        updateKeyFiltering();
                        return taken;
                    }
                }
                boolean consume = HoldHomePanelModel.consumes(p.onKey(event));
                if (consume && isDown) swallowUpKey = keyCode;
                if (!isDown && keyCode == swallowUpKey) swallowUpKey = -1;
                if (!p.isShowing()) updateKeyFiltering();
                return consume;
            }
            if (!isDown && keyCode == swallowUpKey) {
                swallowUpKey = -1;
                return true;
            }

            // Anything else that is not Home passes, unless it is a remote
            // button with an action (or "Add a button" is waiting for one).
            if (keyCode != KeyEvent.KEYCODE_HOME) {
                boolean capture = capturing;
                SparseArray<String> keys = shortcutKeys;
                if (!isDown || (!capture && keys.size() == 0)) return false;
                // A held button: its repeats go with the consumed DOWN.
                if (event.getRepeatCount() > 0) return keyCode == swallowUpKey;
                if (!RemoteButtons.isRemappable(event)) return false;
                boolean inFront = LauncherActivity.inFront;
                String value = keys.get(keyCode);
                if (capture && inFront) {
                    // Glass shows "Add a button"; it takes this button.
                } else if (!HomeOverridePlan.takesShortcut(value != null, shortcutsAnyApp, inFront)) {
                    return false;
                } else if (inFront && appKnownGone(value)) {
                    // The press does its own job; Glass drops the binding.
                    return false;
                } else if (!inFront && !runRemoteButton(value)) {
                    return false;
                }
                // Over Glass, Glass runs it: the TV keeps some buttons (such
                // as TCL's app buttons) from the window.
                if (inFront) handler.post(() -> LauncherActivity.runRemoteButtonInFront(keyCode));
                swallowUpKey = keyCode;
                return true;
            }

            if (isDown) {
                if (!HomeOverridePlan.homeKeyEngaged(glassIsHome, holdPanelOn)) return false;
                if (event.getRepeatCount() == 0) {
                    homeHeld = true;
                    longRan = false;
                    handler.removeCallbacks(longPressTimer);
                    if (holdPanelOn) {
                        handler.postDelayed(longPressTimer, LONG_PRESS_MS);
                        // Read fresh usage now, so a Recent bar is current
                        // by the time the hold opens it.
                        HoldHomePanel.prefetch();
                    }
                }
                return true;
            }
            long heldMs = event.getEventTime() - event.getDownTime();
            HomeOverridePlan.KeyAction decision = HomeOverridePlan.decideKey(
                    true, false, homeHeld, heldMs, LONG_PRESS_MS, longRan);
            endHomePress();
            switch (decision) {
                case CONSUME_SHORT:
                    bringGlassForward(null);
                    // The default Home may have changed since the last check
                    // (e.g. chosen in system Settings). Re-check after the key,
                    // off the key path, so filtering turns off if it is no
                    // longer needed.
                    handler.post(refreshHome);
                    return true;
                case CONSUME_LONG:
                    doLongPressHome();
                    handler.post(refreshHome);
                    return true;
                case CONSUME_HOLD:
                    return true;
                case PASS:
                default:
                    return false;
            }
        } catch (Throwable t) {
            Log.w(TAG, "onKeyEvent", t);
            return false;
        }
    }

    private void endHomePress() {
        homeHeld = false;
        longRan = false;
        handler.removeCallbacks(longPressTimer);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            if (event == null
                    || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                return;
            }
            CharSequence pkg = event.getPackageName();
            String pkgName = pkg == null ? null : pkg.toString();
            // A launcher window changing is exactly when the default-Home
            // answer can change, so keep the cache fresh here (never on a key).
            refreshGlassIsHome();
            long now = SystemClock.uptimeMillis();
            // overrideActive(), not the filtering state: during the volume
            // pause a Home press reaches the stock launcher, and this is what
            // brings Glass back.
            if (HomeOverridePlan.shouldReclaim(pkgName, overrideActive(),
                    now - lastForwardTime, now - lastLongPressTime, SUPPRESS_MS)) {
                bringGlassForward(null);
            }
        } catch (Throwable t) {
            Log.w(TAG, "onAccessibilityEvent", t);
        }
    }

    @Override
    public void onInterrupt() {
        // Nothing to interrupt — this service renders no spoken feedback.
    }

    @Override
    public boolean onUnbind(Intent intent) {
        cleanup();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        cleanup();
        super.onDestroy();
    }

    /** The Home override is engaged whenever Glass is not the default Home.
     *  The volume pause only turns key filtering off; it does not disengage
     *  the window-event reclaim. */
    private boolean overrideActive() {
        return !glassIsHome;
    }

    private boolean panelShowing() {
        HoldHomePanel p = panel;
        return p != null && p.isShowing();
    }

    // ------------------------------------------------------- HoldHomePanel.Actions

    @Override
    public void openGlass(String request) {
        bringGlassForward(request);
    }

    @Override
    public void sleep() {
        boolean slept = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // On TV this puts the device to sleep (PowerManager.goToSleep in
            // the system's accessibility action), which HDMI-CEC passes on.
            slept = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        }
        if (!slept) Log.w(TAG, "sleep: global action refused");
        updateKeyFiltering();
    }

    @Override
    public void panelAutoHidden() {
        // The bar no longer needs the keys; filtering may be unneeded now.
        updateKeyFiltering();
    }

    /** Bring Glass to the front with a real MAIN+HOME intent so the activity's
     *  own onNewIntent handling — including the "Home opens all apps" option —
     *  behaves exactly as it does when Glass is the default Home. A panel
     *  button adds {@link HoldHomePanel#EXTRA_OPEN} to say what to open. */
    private void bringGlassForward(String request) {
        lastForwardTime = SystemClock.uptimeMillis();
        HoldHomePanel p = panel;
        if (p != null) p.hideNow();
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .setComponent(new ComponentName(this, LauncherActivity.class))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (request != null) intent.putExtra(HoldHomePanel.EXTRA_OPEN, request);
            startActivity(intent);
        } catch (Throwable t) {
            Log.w(TAG, "bringGlassForward", t);
        }
        updateKeyFiltering();
    }

    /** Long-press Home: the hold-Home panel when the setting is on, else
     *  Recents. A consumed DOWN cannot be handed back to the system, so the
     *  stock launcher's own long-press panel cannot be reproduced directly. */
    private void doLongPressHome() {
        lastLongPressTime = SystemClock.uptimeMillis();
        if (holdPanelOn && panel != null) {
            showPanelNow();
            return;
        }
        try {
            if (!performGlobalAction(GLOBAL_ACTION_RECENTS)) {
                bringGlassForward(null);
            }
        } catch (Throwable t) {
            bringGlassForward(null);
        }
    }

    /** Run a remote button's action over another app. False when its app
     *  isn't known or installed, so the key goes to the app in front instead. */
    private boolean runRemoteButton(String value) {
        if (value == null) return false;
        if (!RemoteButtons.isAction(value)) {
            BarAppSource b = barApps;
            AppInfo app = b != null ? b.appFor(value) : null;
            if (app == null) return false;
            b.panelLaunch(app);
            return true;
        }
        switch (value) {
            case RemoteButtons.HOME:
                bringGlassForward(null);
                break;
            case RemoteButtons.ALL_APPS:
                bringGlassForward(HoldHomePanel.OPEN_ALL_APPS);
                break;
            case RemoteButtons.QUICK_BAR:
                showPanelNow();
                break;
            case RemoteButtons.CONTROL_CENTER:
                bringGlassForward(HoldHomePanel.OPEN_CONTROL_CENTER);
                break;
            case RemoteButtons.INPUTS:
                bringGlassForward(HoldHomePanel.OPEN_INPUTS);
                break;
            case RemoteButtons.SLEEP:
                sleep();
                break;
            case RemoteButtons.NONE:
            default:
                break;
        }
        return true;
    }

    /** A button set to an app this TV no longer has. Over Glass the service
     *  leaves such a press alone, so it isn't used up for nothing; Glass
     *  drops the binding once its own app list shows the app is gone. */
    private boolean appKnownGone(String value) {
        if (value == null || RemoteButtons.isAction(value)) return false;
        BarAppSource b = barApps;
        return b != null && b.hasApps() && b.appFor(value) == null;
    }

    /** The Quick bar (the hold-Home bar), now. */
    private void showPanelNow() {
        lastLongPressTime = SystemClock.uptimeMillis();
        HoldHomePanel p = panel;
        if (p == null) return;
        // A volume pause would hand the panel's arrow keys to the app.
        handler.removeCallbacks(resumeFiltering);
        filteringPaused = false;
        updateKeyFiltering();
        p.show();
    }

    /** Glass came to the front or left it: remote buttons are caught over
     *  Glass, so key filtering may need to change. */
    static void onGlassFrontChanged() {
        HomeButtonService service = running;
        if (service != null) service.handler.post(service::updateKeyFiltering);
    }

    /** "Add a button" opened or closed in Glass. While it is open the
     *  service hands it the first remappable button, including ones the TV
     *  keeps from Glass's window. */
    static void setCapture(boolean on) {
        capturing = on;
        HomeButtonService service = running;
        if (service != null) service.handler.post(service::updateKeyFiltering);
    }

    /** The hold-Home panel for a remote button pressed over Glass. False
     *  when the service isn't running. */
    static boolean showQuickBarIfRunning() {
        HomeButtonService service = running;
        if (service == null) return false;
        service.handler.post(service::showPanelNow);
        return true;
    }

    /** Sleep for a remote button pressed over Glass. False when the service
     *  isn't running or Android is older than 9. */
    static boolean sleepIfRunning() {
        HomeButtonService service = running;
        if (service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false;
        service.handler.post(service::sleep);
        return true;
    }

    /** Start the Sleep timer for one of {@link SleepTimer#CHOICES}, or turn
     *  it off with 0. Main thread. False when the service isn't running or
     *  Android is older than 9 (no sleep action), and then nothing changes. */
    static boolean setSleepTimer(int minutes) {
        HomeButtonService service = running;
        if (service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false;
        int choice = SleepTimer.checkedChoice(minutes);
        service.handler.removeCallbacks(service.sleepTimerDue);
        if (choice == 0) {
            clearSleepTimer();
            return true;
        }
        sleepMinutes = choice;
        sleepDueAt = SleepTimer.dueAt(choice, SystemClock.elapsedRealtime());
        // Handler time stops in deep sleep, but the TV stays awake while the
        // screen is on, and the screen-off receiver clears the timer.
        service.handler.postDelayed(service.sleepTimerDue, choice * 60_000L);
        return true;
    }

    /** When the Sleep timer is due ({@code elapsedRealtime}), or 0 when off. */
    static long sleepTimerDueAt() {
        return running != null ? sleepDueAt : 0L;
    }

    /** The choice the running Sleep timer was set to, or 0 when off. */
    static int sleepTimerMinutes() {
        return running != null && sleepDueAt > 0L ? sleepMinutes : 0;
    }

    private static void clearSleepTimer() {
        sleepDueAt = 0L;
        sleepMinutes = 0;
    }

    /** Remote buttons need every key: "Add a button" is open, or a button has
     *  an action and either "Works in any app" is on or Glass is in front. */
    private boolean remoteButtonsNeedKeys() {
        return capturing || (shortcutKeys.size() > 0 && (shortcutsAnyApp || LauncherActivity.inFront));
    }

    private void onVolumeChanged() {
        // Nothing to pause when filtering isn't needed, and no pause while
        // the panel or the debug key probe is open: they need the keys.
        if (KeyProbe.active()) return;
        if (!HomeOverridePlan.wantsKeyFiltering(glassIsHome, false, holdPanelOn,
                remoteButtonsNeedKeys())) return;
        if (panelShowing()) return;
        filteringPaused = true;
        updateKeyFiltering();
        handler.removeCallbacks(resumeFiltering);
        handler.postDelayed(resumeFiltering, VOLUME_PAUSE_MS);
    }

    /** Request key filtering only when {@link HomeOverridePlan#wantsKeyFiltering}
     *  says so. Off takes the service off the key-event path entirely, which is
     *  what keeps volume holds repeating. */
    private void updateKeyFiltering() {
        boolean want = HomeOverridePlan.wantsKeyFiltering(glassIsHome,
                filteringPaused && !panelShowing() && !capturing, holdPanelOn, remoteButtonsNeedKeys())
                || panelShowing() || capturing || KeyProbe.active();
        if (want == filteringOn) return;
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) return;
            if (want) {
                info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            } else {
                info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            }
            setServiceInfo(info);
            filteringOn = want;
        } catch (Throwable t) {
            Log.w(TAG, "updateKeyFiltering", t);
        }
    }

    private void refreshGlassIsHome() {
        try {
            PackageManager pm = getPackageManager();
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            String pkg = (ri != null && ri.activityInfo != null)
                    ? ri.activityInfo.packageName : null;
            glassIsHome = getPackageName().equals(pkg);
        } catch (Throwable t) {
            // Keep the last known value; never let this crash a callback.
        }
        try {
            SharedPreferences prefs = getSharedPreferences(HoldHomePanel.PREFS, MODE_PRIVATE);
            holdPanelOn = prefs.getBoolean(HoldHomePanel.KEY_HOLD_HOME,
                    HoldHomePanel.DEFAULT_HOLD_HOME);
            SparseArray<String> keys = new SparseArray<>();
            KeymapStore.parseKeyMap(prefs.getString(LauncherActivity.KEY_KEYMAP, null), keys::put);
            shortcutKeys = keys;
            shortcutsAnyApp = prefs.getBoolean(LauncherActivity.KEY_SHORTCUTS_ANY_APP, false);
        } catch (Throwable t) {
            // Keep the last known values.
        }
        updateKeyFiltering();
    }

    private void registerVolumeReceiver() {
        try {
            IntentFilter filter = new IntentFilter(ACTION_VOLUME_CHANGED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(volumeReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(volumeReceiver, filter);
            }
        } catch (Throwable t) {
            Log.w(TAG, "registerVolumeReceiver", t);
        }
    }

    private void registerScreenOffReceiver() {
        try {
            // A protected system broadcast: no export flag needed.
            registerReceiver(screenOffReceiver, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        } catch (Throwable t) {
            Log.w(TAG, "registerScreenOffReceiver", t);
        }
    }

    private void cleanup() {
        if (running == this) {
            running = null;
            clearSleepTimer();
        }
        handler.removeCallbacks(sleepTimerDue);
        try {
            HoldHomePanel p = panel;
            if (p != null) p.hideNow();
            BarAppSource b = barApps;
            barApps = null;
            if (b != null) {
                HoldHomePanel.clearFallback(b);
                b.release();
            }
            handler.removeCallbacks(resumeFiltering);
            handler.removeCallbacks(refreshHome);
            handler.removeCallbacks(refreshAll);
            handler.removeCallbacks(longPressTimer);
        } catch (Throwable ignored) {
            // no-op
        }
        try {
            unregisterReceiver(volumeReceiver);
        } catch (Throwable ignored) {
            // not registered yet, or already removed
        }
        try {
            unregisterReceiver(screenOffReceiver);
        } catch (Throwable ignored) {
            // not registered yet, or already removed
        }
    }
}
