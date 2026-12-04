package tv.glass.launcher;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * "Add a button" (Remote buttons, option A frame 2): a full-screen prompt
 * that waits for one remote button. Sits over the settings sheet; the
 * activity hands it every key first ({@link #onKey}), and the Home button
 * service hands it buttons the TV keeps from the window ({@link #onCaught}).
 *
 * <p>Back cancels, and so do 30 seconds with no key. The arrows and OK do nothing here, and volume and power
 * go on to Android, so the buttons that keep their jobs keep them.
 */
@SuppressLint("ViewConstructor")
final class RemoteCaptureView extends FrameLayout {

    interface Listener {
        void onCaught(int keyCode);
        void onCancel();
    }

    // Design px on 1920 x 1080, like SettingsSheet's full-screen pages.
    private static final int TITLE_CY = 92;
    private static final int CIRCLE_CY = 400;
    private static final int DISC = 300;
    private static final int RING_1 = 380;
    private static final int RING_2 = 460;
    private static final int RING_STROKE = 3;
    private static final int GLYPH = 150;
    private static final int PROMPT_TOP = 680;
    private static final int CANCEL_TOP = 756;
    private static final int FOOTER_TOP = 960;
    private static final int FOOTER_TWO_LINES_TOP = 930;

    private static final int DISC_COLOR = SettingsPageColors.ROW_FILL;
    private static final int RING_1_COLOR = 0x2EFFFFFF;
    private static final int RING_2_COLOR = 0x14FFFFFF;
    private static final int GLYPH_COLOR = 0xEBFFFFFF;

    private final float density;
    private final Listener listener;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** The remappable key whose DOWN reached this window; its UP picks it. */
    private int downKey = -1;
    private boolean done;

    RemoteCaptureView(Context context, float density, boolean serviceOff, Listener listener) {
        super(context);
        this.density = density;
        this.listener = listener;
        setBackgroundColor(SettingsPageColors.PAGE_BG);
        setWillNotDraw(false);
        setClickable(true);
        setFocusable(true);
        InterFonts.init(context);

        TextView title = text(57, InterFonts.semiBold(), SettingsPageColors.TITLE);
        title.setText(R.string.remote_button_add);
        LayoutParams titleLp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(80));
        titleLp.topMargin = px(TITLE_CY - 40);
        addView(title, titleLp);

        ImageView glyph = new ImageView(context);
        glyph.setImageResource(R.drawable.ic_btp_remote);
        glyph.setColorFilter(GLYPH_COLOR);
        glyph.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LayoutParams glyphLp = new LayoutParams(px(GLYPH), px(GLYPH), Gravity.CENTER_HORIZONTAL);
        glyphLp.topMargin = px(CIRCLE_CY - GLYPH / 2);
        addView(glyph, glyphLp);

        TextView prompt = text(48, InterFonts.medium(), SettingsPageColors.LABEL);
        prompt.setText(R.string.remote_capture_prompt);
        addAt(prompt, PROMPT_TOP);

        TextView cancel = text(30, InterFonts.regular(), SettingsPageColors.VALUE);
        cancel.setText(R.string.remote_capture_cancel);
        addAt(cancel, CANCEL_TOP);

        TextView footer = text(26, InterFonts.regular(), SettingsPageColors.VALUE);
        CharSequence kept = context.getString(R.string.remote_capture_kept);
        footer.setText(serviceOff
                ? kept + "\n" + context.getString(R.string.remote_capture_needs_service) : kept);
        footer.setLineSpacing(px(8), 1f);
        addAt(footer, serviceOff ? FOOTER_TWO_LINES_TOP : FOOTER_TOP);

        setContentDescription(context.getString(R.string.remote_capture_prompt));
    }

    /** With no key for this long, the prompt gives up and goes back to the
     *  Remote page, so a remote with no free buttons can't leave it up. */
    static final long IDLE_TIMEOUT_MS = 30_000L;

    private final Runnable idleTimeout = () -> finish(-1);

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        requestFocus();
        announceForAccessibility(getContentDescription());
        restartIdleTimeout();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(idleTimeout);
        super.onDetachedFromWindow();
    }

    private void restartIdleTimeout() {
        removeCallbacks(idleTimeout);
        if (!done) postDelayed(idleTimeout, IDLE_TIMEOUT_MS);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f;
        float cy = px(CIRCLE_CY);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(DISC_COLOR);
        canvas.drawCircle(cx, cy, px(DISC) / 2f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(px(RING_STROKE));
        paint.setColor(RING_1_COLOR);
        canvas.drawCircle(cx, cy, px(RING_1) / 2f, paint);
        paint.setColor(RING_2_COLOR);
        canvas.drawCircle(cx, cy, px(RING_2) / 2f, paint);
    }

    /** A key from the activity's dispatch. True when it is used up here. */
    boolean onKey(KeyEvent event) {
        if (done) return true;
        restartIdleTimeout();
        int kc = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        switch (kc) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_BUTTON_B:
                if (!down) finish(-1);
                return true;
            default:
                break;
        }
        if (RemoteButtons.isRemappable(event)) {
            if (down) {
                if (event.getRepeatCount() == 0) downKey = kc;
            } else if (event.getAction() == KeyEvent.ACTION_UP && kc == downKey) {
                finish(kc);
            }
            return true;
        }
        // Volume, power and the like go on to Android; the arrows and OK
        // do nothing here.
        return !isLetThrough(kc);
    }

    /** A button the Home button service caught for this screen. */
    void onCaught(int keyCode) {
        if (!done && RemoteButtons.isRemappable(keyCode)) finish(keyCode);
    }

    private void finish(int keyCode) {
        if (done) return;
        done = true;
        if (keyCode < 0) listener.onCancel();
        else listener.onCaught(keyCode);
    }

    private static boolean isLetThrough(int kc) {
        switch (kc) {
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_MUTE:
            case KeyEvent.KEYCODE_POWER:
            case KeyEvent.KEYCODE_TV_POWER:
            case KeyEvent.KEYCODE_SLEEP:
            case KeyEvent.KEYCODE_SOFT_SLEEP:
            case KeyEvent.KEYCODE_WAKEUP:
            case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_SEARCH:
            case KeyEvent.KEYCODE_ASSIST:
            case KeyEvent.KEYCODE_VOICE_ASSIST:
                return true;
            default:
                return false;
        }
    }

    private void addAt(TextView view, int top) {
        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(top);
        lp.leftMargin = px(96);
        lp.rightMargin = px(96);
        addView(view, lp);
    }

    private TextView text(int designPx, android.graphics.Typeface typeface, int color) {
        TextView t = new TextView(getContext());
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(designPx));
        t.setTypeface(typeface);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** 1920 x 1080 design pixels to device pixels (half a dp each). */
    private int px(int designPx) {
        return Math.round(designPx * density / 2f);
    }
}
