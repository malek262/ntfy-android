package io.heckel.ntfy.util

import org.junit.Assert.assertEquals
import org.junit.Test

class MessagePreviewTest {
    @Test fun prefersEventToRepeatedMetadataAndPreservesContext() {
        val body = "**العنوان:** prod\n**الأولوية:** 5\n**المدة:** 7 د\n**الحالة:** توقفت الخدمة\n**الفرع:** feat/login"
        val message = MessagePreview.present("prod", body, "Production", "prod", 5)
        assertEquals("توقفت الخدمة", message.title)
        assertEquals("المدة: 7 د\nالفرع: feat/login", message.preview)
        assertEquals("المدة: 7 د\nالفرع: \u2066feat/login\u2069", message.displayPreview)
        assertEquals("**المدة:** 7 د\n**الفرع:** feat/login", message.details)
    }

    @Test fun preservesMismatchedPriorityAndUnknownFields() {
        val message = MessagePreview.present("Incident", "**Priority:** 2\n**Owner:** prod", "prod", "prod", 5)
        assertEquals("Incident", message.title)
        assertEquals("Priority: 2\nOwner: prod", message.preview)
    }

    @Test fun metadataAloneDoesNotInventAnEventOrDropTheLabel() {
        val message = MessagePreview.present("prod", "**الأولوية:** 5\n**المدة:** 7 د", "prod", "prod", 5)
        assertEquals(null, message.title)
        assertEquals("المدة: 7 د", message.preview)
    }

    @Test fun leavesLinksAndMultilineMarkdownIntact() {
        val body = "[Dashboard](https://example.org)\n\n**Logs**\n```\nserver:8080\n```"
        assertEquals(body, MessagePreview.present("", body, "prod", "prod", 3).details)
    }

    @Test fun plainTextPromotedOnlyOnce() {
        val message = MessagePreview.present("", "Service restored\nVersion 2.1", "prod", "prod", 4)
        assertEquals("Service restored", message.title)
        assertEquals("Version 2.1", message.details)
    }

    @Test fun neverHidesTheOnlyMessage() {
        assertEquals("prod", MessagePreview.present("prod", "prod", "prod", "prod", 4).details)
    }
}
