package io.heckel.ntfy.ui

import io.heckel.ntfy.msg.AlertBehavior
import io.heckel.ntfy.msg.AlertMode

internal data class ChannelRules(
    val groups: Map<AlertMode, List<Int>>,
    val wakeDurations: Map<Int, List<Int>>,
    val needsPermission: Boolean
)

internal fun channelRules(
    channelOverride: Int,
    canShowFullScreen: Boolean,
    wake: (Int) -> Boolean,
    fullScreen: (Int) -> Boolean,
    duration: (Int) -> Int
): ChannelRules {
    val requested = (5 downTo 1).associateWith { AlertBehavior.resolve(channelOverride, wake(it), fullScreen(it)) }
    val blocked = !canShowFullScreen && AlertMode.FULL_SCREEN in requested.values
    val groups = requested.keys.groupBy { priority ->
        val mode = requested.getValue(priority)
        if (blocked && mode == AlertMode.FULL_SCREEN) AlertMode.WAKE else mode
    }
    return ChannelRules(groups, groups[AlertMode.WAKE].orEmpty().groupBy(duration), blocked)
}
