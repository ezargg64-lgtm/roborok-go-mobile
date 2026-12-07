package id.ezar.roborok

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.Button
import android.widget.Switch

/**
 * Stitch design-system styling shared by MainActivity and OverlayService:
 * the dark color tokens, the bundled fonts (assets/fonts, loaded once and
 * cached, with silent fallback to system fonts if an asset is missing),
 * and factories for the recurring shapes (cards, pills, inputs, insets).
 *
 * Pure presentation — nothing in here touches bot or connection state.
 */
object Ui {

    // ---- Dark theme tokens (Stitch design system) ----
    val BG = 0xFF0B0F12.toInt()
    val CARD = 0xFF141A20.toInt()
    val CARD_HIGH = 0xFF192027.toInt()
    val CARD_HIGHEST = 0xFF1E272E.toInt()
    val TEXT = 0xFFDEE6F1.toInt()
    val TEXT_VAR = 0xFFA3ACB6.toInt()
    val OUTLINE = 0xFF6E7680.toInt()
    val OUTLINE_VAR = 0xFF404951.toInt()
    val DIVIDER = 0x33404951
    val PRIMARY = 0xFF9CD1C7.toInt()
    val ON_PRIMARY = 0xFF104841.toInt()
    val PRIMARY_CONTAINER = 0xFF275B53.toInt()
    val ON_PRIMARY_CONTAINER = 0xFFB8EEE3.toInt()
    val SUCCESS = 0xFF4AE176.toInt()
    val SUCCESS_CONTAINER = 0xFF005321.toInt()
    val ON_SUCCESS_CONTAINER = 0xFF6BFF8F.toInt()
    val WARNING = 0xFFFFB95F.toInt()
    val WARNING_CONTAINER = 0xFF653E00.toInt()
    val ON_WARNING_CONTAINER = 0xFFFFDDB8.toInt()
    val ERROR = 0xFFFA746F.toInt()
    val ERROR_CONTAINER = 0xFF871F21.toInt()
    val ON_ERROR_CONTAINER = 0xFFFF9993.toInt()

    fun dp(ctx: Context, value: Int): Int =
        Math.round(value * ctx.resources.displayMetrics.density)

    // ---- Fonts (bundled in assets/fonts; system fallback if missing) ----

    private var heading: Typeface? = null
    private var body: Typeface? = null
    private var bodySemi: Typeface? = null
    private var mono: Typeface? = null

    private fun load(ctx: Context, asset: String, fallback: Typeface): Typeface {
        return try {
            Typeface.createFromAsset(ctx.assets, asset) ?: fallback
        } catch (e: Exception) {
            fallback
        }
    }

    /** Alata — display/headline text. */
    @Synchronized
    fun headingFont(ctx: Context): Typeface {
        if (heading == null) {
            heading = load(ctx, "fonts/alata.ttf",
                Typeface.create("sans-serif", Typeface.NORMAL))
        }
        return heading!!
    }

    /** Instrument Sans — body text. */
    @Synchronized
    fun bodyFont(ctx: Context): Typeface {
        if (body == null) {
            body = load(ctx, "fonts/instrument_sans.ttf", Typeface.DEFAULT)
        }
        return body!!
    }

    /** Instrument Sans SemiBold — titles, labels, button text. */
    @Synchronized
    fun bodySemiFont(ctx: Context): Typeface {
        if (bodySemi == null) {
            bodySemi = load(ctx, "fonts/instrument_sans_semibold.ttf",
                Typeface.DEFAULT_BOLD)
        }
        return bodySemi!!
    }

    /** Spline Sans Mono — log output and API key fields. */
    @Synchronized
    fun monoFont(ctx: Context): Typeface {
        if (mono == null) {
            mono = load(ctx, "fonts/spline_sans_mono.ttf", Typeface.MONOSPACE)
        }
        return mono!!
    }

    // ---- Shapes ----

    private fun roundRect(ctx: Context, fill: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = dp(ctx, radiusDp).toFloat()
        }

    /** Card surface: #141A20 fill, 20dp corners, subtle outline. */
    fun cardBg(ctx: Context): GradientDrawable = roundRect(ctx, CARD, 20).apply {
        setStroke(dp(ctx, 1), OUTLINE_VAR)
    }

    /** Fully rounded pill with the given fill. */
    fun pillBg(ctx: Context, fill: Int): GradientDrawable = roundRect(ctx, fill, 999)

    /** Text field surface: elevated fill, 12dp corners, subtle outline. */
    fun inputBg(ctx: Context): GradientDrawable = roundRect(ctx, CARD_HIGH, 12).apply {
        setStroke(dp(ctx, 1), OUTLINE_VAR)
    }

    /** Segmented-control track: elevated fill, pill shape, subtle outline. */
    fun segmentTrackBg(ctx: Context): GradientDrawable =
        roundRect(ctx, CARD_HIGH, 999).apply {
            setStroke(dp(ctx, 1), OUTLINE_VAR)
        }

    /** Dark inset panel (log viewers): page background fill, 12dp corners. */
    fun insetBg(ctx: Context): GradientDrawable = roundRect(ctx, BG, 12)

    /** Small filled circle (status dots, icon tiles use roundRect). */
    fun circleBg(fill: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
    }

    // ---- Widgets ----

    /** Pill button with a solid fill, matching text color and no all-caps. */
    fun stylePillButton(ctx: Context, button: Button, fill: Int, textColor: Int) {
        button.background = pillBg(ctx, fill)
        button.setTextColor(textColor)
        button.isAllCaps = false
        button.typeface = bodySemiFont(ctx)
    }

    /** Switch colors matching the Stitch toggle: teal track/thumb when on. */
    fun styleSwitch(sw: Switch) {
        sw.trackTintList = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf()
            ),
            intArrayOf(PRIMARY, CARD_HIGHEST)
        )
        sw.thumbTintList = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf()
            ),
            intArrayOf(ON_PRIMARY, TEXT_VAR)
        )
    }
}
