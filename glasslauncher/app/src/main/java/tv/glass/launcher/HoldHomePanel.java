package tv.glass.launcher;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;

import java.util.Collections;
import java.util.List;

/**
 * The Quick bar (the hold-Home bar): holding the remote's Home button in any app
 * shows app cards and a few buttons in one bar along the bottom
 * (mockup option C, glass-tvos/design/structure/cc-overlay). The Home button
 * service ({@link HomeButtonService}) draws it as an accessibility overlay, so
 * it sits over the app without taking focus and the video behind keeps
 * playing; the service hands it the remote's keys while it is open.
 *
 * <p>Nothing behind the bar can be blurred (Android 11 has no blur-behind and
 * Glass can't read another app's frames), so the bar uses the Control
 * Center's solid fallback, {@code 0xF0262629}, with its thin top-bright rim.
 *
 * <p>The apps (recent, favorites or most used, a launcher setting) and their
 * artwork come from the running launcher through {@link Source}. When the
 * launcher isn't running (after an update, before Glass has opened again) the
 * service's {@link BarAppSource} stands in, reading what the launcher saved.
 */
final class HoldHomePanel {

    private static final String TAG = "GlassHoldHome";

    /** Prefs file and key for the Hold Home setting (on: the Quick bar),
     *  shared by the launcher (which writes it) and the service. */
    static final String PREFS = "glass_launcher";
    static final String KEY_HOLD_HOME = "hold_home_panel";
    static final boolean DEFAULT_HOLD_HOME = true;

    /** Extra on the intent that brings Glass forward, naming what to open. */
    static final String EXTRA_OPEN = "tv.glass.launcher.extra.PANEL_OPEN";
    static final String OPEN_INPUTS = "inputs";
    static final String OPEN_BLUETOOTH = "bluetooth";
    /** Glass's Control Center, the corner panel. */
    static final String OPEN_CONTROL_CENTER = "control_center";
    /** The app grid; asked for by a remote button (see RemoteButtons). */
    static final String OPEN_ALL_APPS = "all_apps";

    // Colors from SettingsSheet / SettingsPageColors / TvGlass (main).
    private static final int SOLID = 0xF0262629;          // CC_SOLID
    private static final int LABEL = 0xF2FFFFFF;          // CC_LABEL
    private static final int SEL_TEXT = 0xFF111114;       // SELECTED_TEXT
    private static final int CHIP_IDLE = 0x14FFFFFF;      // CC_CHIP_IDLE
    private static final int ACTIVE = 0xFF3B82F6;         // TILE_ICON_ACTIVE_BG
    private static final int FOCUS_FILL = 0xFFF2F2F2;
    private static final int DIVIDER = 0x2EFFFFFF;
    private static final int PLACEHOLDER = 0x2EFFFFFF;
    private static final float CARD_FOCUS_SCALE = 1.10f;

    /** What the panel needs from the launcher. Main thread only. */
    interface Source {
        /** The apps to show, in order (the panel shows the first 7): recent,
         *  favorites or most used, per the launcher's setting. */
        List<AppInfo> panelApps();
        /** Home went down and may become a hold: refresh what
         *  {@link #panelApps} reads, in the background. */
        void panelPrefetch();
        /** The app's home-row artwork if it is ready; otherwise null, and it
         *  arrives later through {@code target}. */
        Bitmap panelBanner(AppInfo app, IconTarget target);
        /** A bare logo with no card behind it (custom art with transparency
         *  and no plate). Like the home row, it gets no glow when selected. */
        boolean panelArtIsBare(Bitmap art);
        boolean panelHasInputs();
        boolean panelHasBluetooth();
        boolean panelBluetoothOn();
        /** Open an app the same way the home row does. */
        void panelLaunch(AppInfo app);
    }

    /** What the panel's buttons do, supplied by the service. */
    interface Actions {
        /** Bring Glass forward; {@code request} is one of the OPEN_ values or null. */
        void openGlass(String request);
        void sleep();
        /** The bar closed by itself after {@link HoldHomePanelModel#AUTO_HIDE_MS}
         *  with no key, so the service can turn key filtering back off. */
        void panelAutoHidden();
    }

    /** The running launcher, when there is one. */
    private static volatile Source source;
    /** Stands in for {@link #source} while the launcher isn't running. */
    private static volatile Source fallback;

    static void setSource(Source s) {
        source = s;
    }

    static void clearSource(Source s) {
        if (source == s) source = null;
    }

    static void setFallback(Source s) {
        fallback = s;
    }

    static void clearFallback(Source s) {
        if (fallback == s) fallback = null;
    }

    /** The launcher if it is running, else the stand-in, else null. */
    private static Source current() {
        Source s = source;
        return s != null ? s : fallback;
    }

    /** See {@link Source#panelPrefetch}. Main thread. */
    static void prefetch() {
        Source src = current();
        if (src == null) return;
        try {
            src.panelPrefetch();
        } catch (RuntimeException e) {
            Log.w(TAG, "prefetch", e);
        }
    }

    private final AccessibilityService service;
    private final Actions actions;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float density;
    private final Runnable autoHide = this::autoHideNow;

    private PanelView view;
    /** {@link #view} is added to the window manager. Not isAttachedToWindow(),
     *  which stays false until the first frame after addView. */
    private boolean added;
    private boolean showing;
    private List<AppInfo> apps = Collections.emptyList();
    private List<HoldHomePanelModel.Item> items = Collections.emptyList();
    private Bitmap[] art = new Bitmap[0];
    private int selected;
    private boolean btOn;
    /** The source the open bar's apps and art came from. */
    private Source openSource;

    HoldHomePanel(AccessibilityService service, Actions actions) {
        this.service = service;
        this.actions = actions;
        this.density = service.getResources().getDisplayMetrics().density;
    }

    boolean isShowing() {
        return showing;
    }

    /** 1920 x 1080 design pixels to device pixels, as in SettingsSheet. */
    private float px(float design) {
        return design * density / 2f;
    }

    void show() {
        if (showing) return;
        // A bar still fading out goes now; cancelling its fade also drops
        // the end action that would otherwise remove the new bar.
        removeView();
        try {
            InterFonts.init(service);
            Source src = current();
            openSource = src;
            apps = src != null ? src.panelApps() : Collections.<AppInfo>emptyList();
            if (apps.size() > HoldHomePanelModel.MAX_FAVORITES) {
                apps = apps.subList(0, HoldHomePanelModel.MAX_FAVORITES);
            }
            boolean canSleep = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P;
            items = HoldHomePanelModel.items(apps.size(),
                    src != null && src.panelHasInputs(),
                    src != null && src.panelHasBluetooth(), canSleep);
            btOn = src != null && src.panelBluetoothOn();
            selected = 0;
            art = new Bitmap[apps.size()];
            view = new PanelView(service);
            for (int i = 0; i < apps.size(); i++) {
                AppInfo app = apps.get(i);
                if (src != null) art[i] = src.panelBanner(app, new CardTarget(i, app.packageName, view));
            }
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    Math.round(px(HoldHomePanelModel.STRIP_H)),
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM;
            lp.setTitle(service.getString(R.string.settings_value_quick_bar));
            service.getSystemService(WindowManager.class).addView(view, lp);
            added = true;
            showing = true;
            view.post(this::announceSelected);   // once the window is attached
            view.setAlpha(0f);
            view.setTranslationY(px(24));
            view.animate().alpha(1f).translationY(0f).setDuration(160)
                    .setInterpolator(new DecelerateInterpolator()).start();
            resetAutoHide();
        } catch (RuntimeException e) {
            Log.w(TAG, "show", e);
            removeView();
        }
    }

    /** Fade out and remove. Safe to call when hidden. */
    void hide() {
        if (!showing) return;
        showing = false;
        handler.removeCallbacks(autoHide);
        PanelView v = view;
        if (v == null) return;
        v.animate().cancel();
        v.animate().alpha(0f).setDuration(110).withEndAction(this::removeView).start();
    }

    /** Remove at once (the service is going away). */
    void hideNow() {
        showing = false;
        handler.removeCallbacks(autoHide);
        removeView();
    }

    private void removeView() {
        PanelView v = view;
        boolean wasAdded = added;
        view = null;
        added = false;
        if (v == null) return;
        try {
            v.animate().cancel();
            if (wasAdded) service.getSystemService(WindowManager.class).removeViewImmediate(v);
        } catch (RuntimeException e) {
            Log.w(TAG, "removeView", e);
        }
    }

    /** No key for {@link HoldHomePanelModel#AUTO_HIDE_MS}: close, and tell
     *  the service, which only re-checks key filtering after its own keys. */
    private void autoHideNow() {
        hide();
        actions.panelAutoHidden();
    }

    private void resetAutoHide() {
        handler.removeCallbacks(autoHide);
        handler.postDelayed(autoHide, HoldHomePanelModel.AUTO_HIDE_MS);
    }

    /**
     * A key while the panel is open. Acts on the DOWN (repeats move along the
     * bar) and reports what the model says about the key, so the service can
     * swallow the matching UP.
     */
    HoldHomePanelModel.KeyResult onKey(KeyEvent event) {
        HoldHomePanelModel.KeyResult r = HoldHomePanelModel.keyResult(event.getKeyCode());
        if (event.getAction() != KeyEvent.ACTION_DOWN) return r;
        resetAutoHide();
        switch (r) {
            case MOVE_LEFT:
            case MOVE_RIGHT: {
                int next = HoldHomePanelModel.move(selected,
                        r == HoldHomePanelModel.KeyResult.MOVE_LEFT ? -1 : 1, items.size());
                if (next != selected) {
                    selected = next;
                    PanelView v = view;
                    if (v != null) v.invalidate();
                    announceSelected();
                }
                break;
            }
            case ACTIVATE:
                if (event.getRepeatCount() == 0) activate();
                break;
            case CLOSE:
            case CLOSE_AND_PASS:
                hide();
                break;
            default:
                break;
        }
        return r;
    }

    private void activate() {
        if (selected < 0 || selected >= items.size()) return;
        HoldHomePanelModel.Item item = items.get(selected);
        List<AppInfo> shown = apps;
        // Hide first, so the bar is not left over the app or screen that opens.
        hideNow();
        try {
            switch (item.kind) {
                case FAVORITE: {
                    Source src = openSource;
                    if (src != null && item.favorite < shown.size()) src.panelLaunch(shown.get(item.favorite));
                    else actions.openGlass(null);
                    break;
                }
                case HOME:
                    actions.openGlass(null);
                    break;
                case INPUTS:
                    actions.openGlass(OPEN_INPUTS);
                    break;
                case BLUETOOTH:
                    actions.openGlass(OPEN_BLUETOOTH);
                    break;
                case SLEEP:
                    actions.sleep();
                    break;
                case CONTROL_CENTER:
                default:
                    actions.openGlass(OPEN_CONTROL_CENTER);
                    break;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "activate", e);
        }
    }

    /** The bar draws everything on one canvas, so TalkBack hears the
     *  selected app or button's name each time the selection moves. */
    private void announceSelected() {
        PanelView v = view;
        if (v == null || selected < 0 || selected >= items.size()) return;
        HoldHomePanelModel.Item item = items.get(selected);
        String name = item.isButton() ? buttonLabel(item.kind)
                : item.favorite < apps.size() ? apps.get(item.favorite).label : null;
        if (name != null && !name.isEmpty()) v.announceForAccessibility(name);
    }

    private String buttonLabel(HoldHomePanelModel.Kind kind) {
        switch (kind) {
            case HOME: return service.getString(R.string.panel_home);
            case INPUTS: return service.getString(R.string.cc_inputs);
            case BLUETOOTH:
                return service.getString(R.string.panel_label_state, service.getString(R.string.bt_title),
                        service.getString(btOn ? R.string.settings_value_on : R.string.settings_value_off));
            case SLEEP: return service.getString(R.string.panel_sleep);
            case CONTROL_CENTER:
            default: return service.getString(R.string.panel_control_center);
        }
    }

    private int buttonIcon(HoldHomePanelModel.Kind kind) {
        switch (kind) {
            case HOME: return R.drawable.ic_cc_home;
            case INPUTS: return R.drawable.ic_cc_input;
            case BLUETOOTH: return btOn ? R.drawable.ic_bt : R.drawable.ic_bt_off;
            case SLEEP: return R.drawable.ic_cc_power;
            case CONTROL_CENTER:
            default: return R.drawable.ic_control_center;
        }
    }

    /** Delivers an app card's artwork when the launcher finishes loading it. */
    private final class CardTarget implements IconTarget {
        private final int index;
        private final String pkg;
        private final PanelView owner;

        CardTarget(int index, String pkg, PanelView owner) {
            this.index = index;
            this.pkg = pkg;
            this.owner = owner;
        }

        @Override public void setIconBitmap(Bitmap bmp) {
            if (view != owner || index >= art.length) return;
            art[index] = bmp;
            owner.invalidate();
        }

        @Override public String iconTargetPackage() {
            return pkg;
        }

        @Override public boolean iconTargetVisible() {
            return showing && view == owner;
        }
    }

    /** The whole bar, drawn in one view. */
    private final class PanelView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bmp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final android.util.SparseArray<Drawable> icons = new android.util.SparseArray<>();
        /** The selected card's glow, built off the UI thread; the bar
         *  redraws once it is ready. */
        private final FocusGlow.Cache glows = new FocusGlow.Cache(this::invalidate);
        private Shader rimShader;
        private float rimTop = Float.NaN, rimBottom = Float.NaN;

        PanelView(Context context) {
            super(context);
            text.setTypeface(InterFonts.medium());
            text.setColor(LABEL);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1f, px(1.5f)));
        }

        /** The rim's top-bright gradient for a box, rebuilt only when the box moves. */
        private Shader rimShader(float top, float bottom) {
            if (rimShader == null || top != rimTop || bottom != rimBottom) {
                rimShader = new LinearGradient(0, top, 0, bottom, 0x57FFFFFF, 0x14FFFFFF,
                        Shader.TileMode.CLAMP);
                rimTop = top;
                rimBottom = bottom;
            }
            return rimShader;
        }

        private Drawable icon(int res) {
            Drawable d = icons.get(res);
            if (d == null) {
                Drawable src = getContext().getDrawable(res);
                if (src == null) return null;
                d = src.mutate();
                icons.put(res, d);
            }
            return d;
        }

        /** The glow for a card of this size, or null while it is being built. */
        private FocusGlow glowFor(float w, float h, float corner) {
            return glows.get(Math.round(w), Math.round(h), corner, CARD_FOCUS_SCALE);
        }

        private CharSequence fit(String label, float maxW) {
            return TextUtils.ellipsize(label != null ? label : "", text, maxW, TextUtils.TruncateAt.END);
        }

        private int buttonCount() {
            int n = 0;
            for (HoldHomePanelModel.Item it : items) if (it.isButton()) n++;
            return n;
        }

        private void panel(Canvas c, RectF box, float radius, boolean shadow) {
            fill.setColor(SOLID);
            if (shadow && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                fill.setShadowLayer(px(14), 0, px(4), 0x38000000);
            } else {
                fill.clearShadowLayer();
            }
            c.drawRoundRect(box, radius, radius, fill);
            fill.clearShadowLayer();
            rim.setShader(rimShader(box.top, box.bottom));
            c.drawRoundRect(box, radius, radius, rim);
            rim.setShader(null);
        }

        @Override protected void onDraw(Canvas c) {
            int nFav = apps.size();
            int nBtn = buttonCount();
            float barW = px(HoldHomePanelModel.barWidth(nFav, nBtn));
            float barBottom = getHeight() - px(HoldHomePanelModel.BAR_BOTTOM_GAP);
            float barTop = barBottom - px(HoldHomePanelModel.BAR_H);
            float barLeft = (getWidth() - barW) / 2f;
            float cy = (barTop + barBottom) / 2f;
            r.set(barLeft, barTop, barLeft + barW, barBottom);
            panel(c, r, px(HoldHomePanelModel.BAR_RADIUS), true);

            float x = barLeft + px(HoldHomePanelModel.BAR_PAD);
            float cw = px(HoldHomePanelModel.cardWidth(nFav, nBtn));
            float ch = px(HoldHomePanelModel.cardHeight(HoldHomePanelModel.cardWidth(nFav, nBtn)));
            float corner = px(18);
            float pillCx = -1;
            String pill = null;
            int idx = 0;
            // App cards: the selected one grows 1.10x with its own-color glow.
            for (int i = 0; i < nFav; i++, idx++) {
                boolean sel = idx == selected;
                float s = sel ? CARD_FOCUS_SCALE : 1f;
                float w = cw * s, h = ch * s;
                float left = x + (cw - w) / 2f, top = cy - h / 2f;
                Bitmap a = art.length > i ? art[i] : null;
                boolean usable = a != null && !a.isRecycled();
                Source src = openSource;
                FocusGlow glow = sel ? glowFor(w, h, corner * s) : null;
                if (glow != null && usable && (src == null || !src.panelArtIsBare(a))) {
                    int color;
                    try {
                        color = FocusGlow.colorOf(a);
                    } catch (RuntimeException e) {   // a hardware bitmap can't be read
                        color = 0xFF808080;
                    }
                    glow.draw(c, left, top, color);
                }
                r.set(left, top, left + w, top + h);
                if (usable) {
                    c.drawBitmap(a, null, r, bmp);
                } else {
                    fill.setColor(PLACEHOLDER);
                    c.drawRoundRect(r, corner * s, corner * s, fill);
                    text.setTextSize(px(26));
                    CharSequence name = fit(apps.get(i).label, w - px(24));
                    c.drawText(name, 0, name.length(), r.centerX() - text.measureText(name, 0, name.length()) / 2f,
                            r.centerY() - (text.ascent() + text.descent()) / 2f, text);
                }
                x += cw + px(HoldHomePanelModel.CARD_GAP);
            }
            if (nFav > 0) {
                float dx = x - px(HoldHomePanelModel.CARD_GAP) + px(HoldHomePanelModel.DIVIDER_W) / 2f;
                fill.setColor(DIVIDER);
                r.set(dx - px(1), cy - px(42), dx + px(1), cy + px(42));
                c.drawRect(r, fill);
                x = dx + px(HoldHomePanelModel.DIVIDER_W) / 2f;
            }
            // Buttons: a disc each, blue when on, white when selected.
            float d = px(HoldHomePanelModel.BUTTON);
            float grow = px(4);
            int glyph = Math.round(px(38));
            for (HoldHomePanelModel.Item it : items) {
                if (!it.isButton()) continue;
                boolean sel = idx == selected;
                boolean active = it.kind == HoldHomePanelModel.Kind.BLUETOOTH && btOn;
                float bcx = x + d / 2f;
                if (sel) {
                    r.set(bcx - d / 2f - grow, cy - d / 2f - grow, bcx + d / 2f + grow, cy + d / 2f + grow);
                    fill.setColor(FOCUS_FILL);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        fill.setShadowLayer(px(9), 0, 0, 0x29000000);
                    }
                    c.drawOval(r, fill);
                    fill.clearShadowLayer();
                    pillCx = bcx;
                    pill = buttonLabel(it.kind);
                } else {
                    r.set(bcx - d / 2f, cy - d / 2f, bcx + d / 2f, cy + d / 2f);
                    fill.setColor(active ? ACTIVE : CHIP_IDLE);
                    c.drawOval(r, fill);
                }
                Drawable g = icon(buttonIcon(it.kind));
                if (g != null) {
                    g.setTint(sel ? (active ? ACTIVE : SEL_TEXT) : (active ? 0xFFFFFFFF : LABEL));
                    int gl = Math.round(bcx - glyph / 2f), gt = Math.round(cy - glyph / 2f);
                    g.setBounds(gl, gt, gl + glyph, gt + glyph);
                    g.draw(c);
                }
                x += d + px(HoldHomePanelModel.BUTTON_GAP);
                idx++;
            }
            // The selected button's name (and Bluetooth's state) above it.
            if (pill != null) {
                text.setTextSize(px(26));
                float tw = text.measureText(pill);
                float pw = tw + px(44), ph = px(HoldHomePanelModel.PILL_H);
                float left = Math.max(barLeft, Math.min(barLeft + barW - pw, pillCx - pw / 2f));
                float top = barTop - px(HoldHomePanelModel.PILL_GAP) - ph;
                r.set(left, top, left + pw, top + ph);
                panel(c, r, ph / 2f, false);
                c.drawText(pill, r.centerX() - tw / 2f, r.centerY() - (text.ascent() + text.descent()) / 2f, text);
            }
        }
    }
}
