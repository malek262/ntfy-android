package io.heckel.ntfy.util

import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Subscription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChannelNameTest {
    private val defaultServer = "https://ntfy.sh"
    private val channel = Subscription(
        id = 17L, baseUrl = "https://alerts.example.org", topic = "ops_928", instant = true,
        mutedUntil = 0L, minPriority = 1, autoDelete = 0L, insistent = -1, lastNotificationId = "last",
        icon = null, upAppId = null, upConnectorToken = null, displayName = "  تنبيهات API  ",
        dedicatedChannels = false, accentColor = null, autoClearOverride = -1, alertModeOverride = -1
    )
    private val message = Notification(
        id = "msg", subscriptionId = channel.id, timestamp = 1L, sequenceId = "", title = "",
        message = "Details", contentType = "", encoding = "", notificationId = 3, priority = 5,
        tags = "", click = "", icon = null, actions = null, attachment = null, deleted = false,
        isRead = false, readAt = 0L, isAcknowledged = false, isArchived = false, snoozedUntil = 0L,
        event = "message"
    )

    @Test fun customNameDoesNotChangeRouting() {
        assertEquals("تنبيهات API", displayName(defaultServer, channel))
        assertEquals("https://alerts.example.org/ops_928", topicUrl(channel.baseUrl, channel.topic))
        assertEquals("alerts.example.org/ops_928", subscriptionTopicShortUrl(channel))
    }

    @Test fun clearingTheNameRestoresTheServerSpecificDefault() {
        assertNull(localDisplayName(null))
        assertNull(localDisplayName(" \t  "))
        val cleared = channel.copy(displayName = localDisplayName("  "))
        assertEquals("alerts.example.org/ops_928", displayName(defaultServer, cleared))
        assertEquals("ops_928", displayName(cleared.baseUrl, cleared))
    }

    @Test fun useTheLocalNameForMissingOrRepeatedTopicTitles() {
        for (title in listOf("", "ops_928", "تنبيهات API", "alerts.example.org/ops_928", "https://alerts.example.org/ops_928")) {
            val original = message.copy(title = title)
            assertEquals(NotificationHeading("تنبيهات API", null), notificationHeading(defaultServer, channel, original))
            assertEquals(title, original.title)
        }
    }

    @Test fun keepRealTitlesAndUnaliasedTopicTitles() {
        val event = message.copy(title = "ops_928 unavailable")
        assertEquals(NotificationHeading(event.title, "تنبيهات API"), notificationHeading(defaultServer, channel, event))
        val unaliased = notificationHeading(defaultServer, channel.copy(displayName = null), message.copy(title = channel.topic))
        assertEquals(NotificationHeading(channel.topic, null), unaliased)
    }
}
