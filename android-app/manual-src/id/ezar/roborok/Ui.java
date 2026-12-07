package id.ezar.roborok;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.widget.Button;

/**
 * Stitch design-system styling shared by MainActivity and OverlayService:
 * the dark color tokens, the bundled fonts (assets/fonts, loaded once and
 * cached, with silent fallback to system fonts if an asset is missing),
 * and factories for the recurring shapes (cards, pills, inputs, insets).
 *
 * Pure presentation — nothing in here touches bot or connection state.
 */
final class Ui {

    // ---- Dark theme tokens (Stitch design system) ----
    static final int BG = 0xFF0B0F12;
    static final int CARD = 0xFF141A20;
    static final int CARD_HIGH = 0xFF192027;
    static final int CARD_HIGHEST = 0xFF1E272E;
    static final int TEXT = 0xFFDEE6F1;
    static final int TEXT_VAR = 0xFFA3ACB6;
    static final int OUTLINE = 0xFF6E7680;
    static final int OUTLINE_VAR = 0xFF404951;
    static final int DIVIDER = 0x33404951;
    static final int PRIMARY = 0xFF9CD1C7;
    static final int ON_PRIMARY = 0xFF104841;
    static final int PRIMARY_CONTAINER = 0xFF275B53;
    static final int ON_PRIMARY_CONTAINER = 0xFFB8EEE3;
    static final int SUCCESS = 0xFF4AE176;
    static final int SUCCESS_CONTAINER = 0xFF005321;
    static final int ON_SUCCESS_CONTAINER = 0xFF6BFF8F;
    static final int WARNING = 0xFFFFB95F;
    static final int WARNING_CONTAINER = 0xFF653E00;
    static final int ON_WARNING_CONTAINER = 0xFFFFDDB8;
    static final int ERROR = 0xFFFA746F;
    static final int ERROR_CONTAINER = 0xFF871F21;
    static final int ON_ERROR_CONTAINER = 0xFFFF9993;

    private Ui() {
    }

    static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    // ---- Fonts (bundled in assets/fonts; system fallback if missing) ----

    private static Typeface heading;
    private static Typeface body;
    private static Typeface bodySemi;
    private static Typeface mono;

    private static Typeface load(Context ctx, String asset, Typeface fallback) {
        try {
            Typeface tf = Typeface.createFromAsset(ctx.getAssets(), asset);
            return tf != null ? tf : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    /** Alata — display/headline text. */
    static synchronized Typeface headingFont(Context ctx) {
        if (heading == null) {
            heading = load(ctx, "fonts/alata.ttf",
                    Typeface.create("sans-serif", Typeface.NORMAL));
        }
        return heading;
    }

    /** Instrument Sans — body text. */
    static synchronized Typeface bodyFont(Context ctx) {
        if (body == null) {
            body = load(ctx, "fonts/instrument_sans.ttf", Typeface.DEFAULT);
        }
        return body;
    }

    /** Instrument Sans SemiBold — titles, labels, button text. */
    static synchronized Typeface bodySemiFont(Context ctx) {
        if (bodySemi == null) {
            bodySemi = load(ctx, "fonts/instrument_sans_semibold.ttf",
                    Typeface.DEFAULT_BOLD);
        }
        return bodySemi;
    }

    /** Spline Sans Mono — log output and API key fields. */
    static synchronized Typeface monoFont(Context ctx) {
        if (mono == null) {
            mono = load(ctx, "fonts/spline_sans_mono.ttf", Typeface.MONOSPACE);
        }
        return mono;
    }

    // ---- Shapes ----

    private static GradientDrawable roundRect(Context ctx, int fill, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(dp(ctx, radiusDp));
        return d;
    }

    /** Card surface: #141A20 fill, 20dp corners, subtle outline. */
    static GradientDrawable cardBg(Context ctx) {
        GradientDrawable d = roundRect(ctx, CARD, 20);
        d.setStroke(dp(ctx, 1), OUTLINE_VAR);
        return d;
    }

    /** Fully rounded pill with the given fill. */
    static GradientDrawable pillBg(Context ctx, int fill) {
        return roundRect(ctx, fill, 999);
    }

    /** Text field surface: elevated fill, 12dp corners, subtle outline. */
    static GradientDrawable inputBg(Context ctx) {
        GradientDrawable d = roundRect(ctx, CARD_HIGH, 12);
        d.setStroke(dp(ctx, 1), OUTLINE_VAR);
        return d;
    }

    /** Segmented-control track: elevated fill, pill shape, subtle outline. */
    static GradientDrawable segmentTrackBg(Context ctx) {
        GradientDrawable d = roundRect(ctx, CARD_HIGH, 999);
        d.setStroke(dp(ctx, 1), OUTLINE_VAR);
        return d;
    }

    /** Dark inset panel (log viewers): page background fill, 12dp corners. */
    static GradientDrawable insetBg(Context ctx) {
        return roundRect(ctx, BG, 12);
    }

    /** Small filled circle (status dots, icon tiles use roundRect). */
    static GradientDrawable circleBg(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        return d;
    }

    // ---- Widgets ----

    /** Pill button with a solid fill, matching text color and no all-caps. */
    static void stylePillButton(Context ctx, Button button, int fill, int textColor) {
        button.setBackground(pillBg(ctx, fill));
        button.setTextColor(textColor);
        button.setAllCaps(false);
        button.setTypeface(bodySemiFont(ctx));
    }

    /** Switch colors matching the Stitch toggle: teal track/thumb when on. */
    static void styleSwitch(android.widget.Switch sw) {
        sw.setTrackTintList(new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_checked},
                        new int[]{}
                },
                new int[]{PRIMARY, CARD_HIGHEST}));
        sw.setThumbTintList(new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_checked},
                        new int[]{}
                },
                new int[]{ON_PRIMARY, TEXT_VAR}));
    }
}
