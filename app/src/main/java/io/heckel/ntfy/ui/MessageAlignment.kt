package io.heckel.ntfy.ui

import android.text.TextDirectionHeuristics
import android.view.View
import android.widget.TextView
import io.heckel.ntfy.util.MessagePreview

/** Keep sender fields on the headline edge without forcing their paragraph direction. */
internal fun alignMessageDetails(title: TextView, body: TextView, content: MessagePreview.Presentation) {
    val headline = title.text
    if (headline.isNullOrBlank() || !content.isFieldList) {
        body.textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        return
    }
    val rtl = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(headline, 0, headline.length)
    val followsLayout = rtl == (body.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL)
    body.textAlignment = if (followsLayout) View.TEXT_ALIGNMENT_VIEW_START else View.TEXT_ALIGNMENT_VIEW_END
}
