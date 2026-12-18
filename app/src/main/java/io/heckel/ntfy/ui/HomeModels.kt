package io.heckel.ntfy.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import androidx.core.content.ContextCompat
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification

/**
 * One entry of the "Active notifications" feed on the Home screen: the notification plus the
 * display name of the channel it belongs to (resolved by the activity, since the notification
 * itself only carries the subscription id).
 */
data class HomeFeedItem(val notification: Notification, val channelName: String)

/**
 * Backgrounds for the Home screen. They are built in code so that the design tokens stay in one
 * place (colors_design.xml) without adding a parallel set of drawables.
 */
object HomeShapes {
    fun channelBackground(context: Context): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = Design.dp(context, 12).toFloat()
        setColor(ContextCompat.getColor(context, R.color.exec_surface))
        setStroke(Design.dp(context, 1), ContextCompat.getColor(context, R.color.exec_border))
    }

    fun cardBackground(context: Context): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = Design.dp(context, 12).toFloat()
        setColor(ContextCompat.getColor(context, R.color.exec_surface_nested))
    }

    fun boxBackground(context: Context): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = Design.dp(context, 16).toFloat()
        setColor(ContextCompat.getColor(context, R.color.exec_surface))
        setStroke(Design.dp(context, 1), ContextCompat.getColor(context, R.color.exec_border))
    }

    fun pillBackground(context: Context): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = Design.dp(context, 8).toFloat()
        setColor(ContextCompat.getColor(context, R.color.exec_pill_background))
    }

    /** White oval, tinted by the caller with Design.channelAccent(). */
    fun dot(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(0xFFFFFFFF.toInt())
    }

    fun bar(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(color)
    }
}
