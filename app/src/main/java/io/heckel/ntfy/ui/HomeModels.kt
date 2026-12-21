package io.heckel.ntfy.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import androidx.core.content.ContextCompat
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification

/** One notification row of the inbox plus the display name of the channel it belongs to. */
data class HomeFeedItem(val notification: Notification, val channelName: String)

/** A day group of the inbox: the day label and its rows, newest first. */
data class HomeGroup(val dayLabel: String, val items: List<HomeFeedItem>)

/** Which notifications the inbox currently shows. */
sealed class HomeFilter {
    object All : HomeFilter()
    object Important : HomeFilter()
    data class Channel(val subscriptionId: Long) : HomeFilter()
}

/** One channel tab above the list. */
data class HomeTab(
    val filter: HomeFilter,
    val label: String,
    val count: Int,
    val important: Boolean,
    val selected: Boolean
)

/**
 * Backgrounds of the Home screen. They are built in code so that the design tokens stay in one
 * place (colors_design.xml) without adding a parallel set of drawables.
 */
object HomeShapes {
    /** Rounded rectangle with an optional hairline border. */
    fun rounded(context: Context, radiusDp: Int, fillColor: Int, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = Design.dp(context, radiusDp).toFloat()
            setColor(fillColor)
            if (strokeColor != null) {
                setStroke(Design.dp(context, 1), strokeColor)
            }
        }

    /** White oval, tinted by the caller. */
    fun dot(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(0xFFFFFFFF.toInt())
    }

    /** Same color with a reduced alpha, for the 90% text variants of the urgent card. */
    fun withAlpha(color: Int, fraction: Float): Int {
        val alpha = (255 * fraction).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (alpha shl 24)
    }

    /** Ripple foreground that respects the corners of the surface it is applied to. */
    fun ripple(context: Context, radiusDp: Int): RippleDrawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = Design.dp(context, radiusDp).toFloat()
            setColor(0xFFFFFFFF.toInt())
        }
        return RippleDrawable(ColorStateList.valueOf(0x26FFFFFF), null, mask)
    }

    fun statusPillBackground(context: Context): GradientDrawable =
        rounded(context, 100, Design.surfaceNested(context), Design.border(context))

    fun searchFieldBackground(context: Context): GradientDrawable =
        rounded(context, 100, Design.surfaceNested(context), Design.border(context))

    fun groupBackground(context: Context): GradientDrawable =
        rounded(context, 12, Design.surfaceLow(context), Design.border(context))

    /**
     * Pinned urgent card: `exec_surface_high` with the `exec_urgent_tint` overlay on top. The
     * overlay is an opaque 12%-red-over-surface-high token, so stacking it keeps the base colour
     * in one place without a saturated red block.
     */
    fun pinnedCardBackground(context: Context): LayerDrawable {
        val base = rounded(context, 12, Design.surfaceHigh(context))
        val overlay = rounded(
            context,
            12,
            ContextCompat.getColor(context, R.color.exec_urgent_tint)
        )
        return LayerDrawable(arrayOf(base, overlay))
    }

    /** Tonal destructive icon button (SOS): 12dp radius, `exec_error_tint` fill, with a ripple. */
    fun tonalDangerBackground(context: Context): RippleDrawable {
        val content = rounded(
            context,
            12,
            ContextCompat.getColor(context, R.color.exec_error_tint)
        )
        val mask = rounded(context, 12, 0xFFFFFFFF.toInt())
        return RippleDrawable(ColorStateList.valueOf(0x26FFFFFF), content, mask)
    }

    /** Secondary action button: `exec_surface_highest` fill with a 1dp `exec_border` stroke. */
    fun secondaryButtonBackground(context: Context): GradientDrawable =
        rounded(context, 12, Design.surfaceHighest(context), Design.border(context))

    fun navPillBackground(context: Context): GradientDrawable =
        rounded(context, 100, Design.accentContainer(context))
}
