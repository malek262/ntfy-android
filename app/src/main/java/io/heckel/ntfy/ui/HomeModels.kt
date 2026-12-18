package io.heckel.ntfy.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import androidx.core.content.ContextCompat
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Subscription

/**
 * One entry of the "Active" feed on the Home screen: the notification plus the display name of the
 * channel it belongs to (resolved by the activity, since the notification itself only carries the
 * subscription id).
 */
data class HomeFeedItem(val notification: Notification, val channelName: String)

/**
 * One row of the "Channels" list: the subscription, its newest notification (active or archived,
 * may be null) and whether the row is the last one, because the last row carries no divider.
 */
data class HomeChannelItem(
    val subscription: Subscription,
    val latest: Notification?,
    val isLast: Boolean
)

/**
 * Backgrounds for the Home screen. They are built in code so that the design tokens stay in one
 * place (colors_design.xml) without adding a parallel set of drawables.
 */
object HomeShapes {
    /** Width of the priority accent bar on the left edge of an active card. */
    const val ACCENT_BAR_WIDTH_DP = 3

    /** Gap between the accent bar and the card content. */
    const val ACCENT_BAR_GAP_DP = 11

    /**
     * Active notification card: surface with a 1dp border and 14dp corners, plus the full-height
     * priority accent bar on the left edge. The bar is drawn as a layer of the background so that it
     * always spans the full card height, independent of how the item is measured.
     */
    fun activeCardBackground(context: Context, accentColor: Int): LayerDrawable {
        val card = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = Design.dp(context, 14).toFloat()
            setColor(ContextCompat.getColor(context, R.color.exec_surface))
            setStroke(Design.dp(context, 1), ContextCompat.getColor(context, R.color.exec_border))
        }
        val bar = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = Design.dp(context, 2).toFloat()
            setColor(accentColor)
        }
        return LayerDrawable(arrayOf<Drawable>(card, bar)).apply {
            // FILL_VERTICAL stretches the bar over the full card height, whatever the card measures
            setLayerSize(1, Design.dp(context, ACCENT_BAR_WIDTH_DP), -1)
            setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
        }
    }

    /** Ripple foreground that respects the 14dp card corners. */
    fun activeCardRipple(context: Context): RippleDrawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = Design.dp(context, 14).toFloat()
            setColor(0xFFFFFFFF.toInt())
        }
        return RippleDrawable(ColorStateList.valueOf(0x26FFFFFF), null, mask)
    }

    /** Filled "Acknowledge" pill. */
    fun acknowledgeBackground(context: Context): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = Design.dp(context, 100).toFloat()
        setColor(ContextCompat.getColor(context, R.color.exec_accent))
    }

    /** Unread count pill of a channel row. */
    fun countPillBackground(context: Context): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = Design.dp(context, 100).toFloat()
        setColor(ContextCompat.getColor(context, R.color.exec_pill_background))
        setStroke(Design.dp(context, 1), ContextCompat.getColor(context, R.color.exec_border))
    }

    /** Delivery status chip in the app bar. */
    fun statusChipBackground(context: Context): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = Design.dp(context, 100).toFloat()
        setColor(ContextCompat.getColor(context, R.color.exec_surface_nested))
        setStroke(Design.dp(context, 1), ContextCompat.getColor(context, R.color.exec_border))
    }

    /** White oval, tinted by the caller with Design.channelAccent() or a status color. */
    fun dot(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(0xFFFFFFFF.toInt())
    }
}
