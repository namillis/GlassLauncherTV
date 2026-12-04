package tv.glass.launcher;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;

/**
 * The launcher's typeface, Inter 4.1 (SIL Open Font License 1.1, see
 * Inter-LICENSE.txt and NOTICE.md), in the four weights the tvOS design
 * uses: Light, Regular, Medium and SemiBold (for every bold use). The files
 * are subset to Latin, Greek and Cyrillic (scripts/subset_fonts.sh); other
 * characters fall back to the system font.
 *
 * <p>Loaded once from res/font by {@link #init} (the activity's onCreate);
 * until then, or if a font fails to load, each getter returns the matching
 * system sans-serif. TextViews without an explicit typeface get Inter from
 * the theme's android:fontFamily.
 */
final class InterFonts {
    private InterFonts() {}

    private static Typeface light, regular, medium, semiBold;

    static void init(Context context) {
        if (regular != null) return;
        Resources res = context.getResources();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Load the family once: Resources caches it by file, so the
            // theme's @font/inter reuses it instead of loading the four
            // files a second time. Each weight is then picked from it (the
            // four files cover the same characters, so nothing else
            // changes). API 26-27 has no weight picker; load the files.
            Typeface family = load(res, R.font.inter);
            if (family != null) {
                light = Typeface.create(family, 300, false);
                regular = Typeface.create(family, 400, false);
                medium = Typeface.create(family, 500, false);
                semiBold = Typeface.create(family, 600, false);
                return;
            }
        }
        light = load(res, R.font.inter_light);
        regular = load(res, R.font.inter_regular);
        medium = load(res, R.font.inter_medium);
        semiBold = load(res, R.font.inter_semibold);
    }

    private static Typeface load(Resources res, int id) {
        try {
            return res.getFont(id);
        } catch (RuntimeException e) {   // NotFoundException, a bad font file
            return null;
        }
    }

    static Typeface light() {
        return light != null ? light : Typeface.create("sans-serif-light", Typeface.NORMAL);
    }

    static Typeface regular() {
        return regular != null ? regular : Typeface.create("sans-serif", Typeface.NORMAL);
    }

    static Typeface medium() {
        return medium != null ? medium : Typeface.create("sans-serif-medium", Typeface.NORMAL);
    }

    static Typeface semiBold() {
        return semiBold != null ? semiBold : Typeface.create("sans-serif", Typeface.BOLD);
    }

    /** A span that sets one Typeface. TypefaceSpan(Typeface) needs API 28;
     *  this works from API 26 (the clock's AM/PM and date line). */
    static final class Span extends MetricAffectingSpan {
        private final Typeface face;

        Span(Typeface face) {
            this.face = face;
        }

        @Override public void updateDrawState(TextPaint tp) {
            apply(tp);
        }

        @Override public void updateMeasureState(TextPaint tp) {
            apply(tp);
        }

        private void apply(Paint p) {
            p.setTypeface(face);
        }
    }
}
