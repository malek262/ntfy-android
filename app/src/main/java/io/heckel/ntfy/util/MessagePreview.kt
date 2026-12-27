package io.heckel.ntfy.util

/**
 * Plain-text helpers for compact message previews (Home rows, channel cards).
 *
 * Full message bodies are rendered with Markwon; previews must never leak markdown markers.
 * The same derivation is used by every list so a message looks identical wherever it appears.
 */
object MessagePreview {
    private const val MIN_TITLE_LENGTH = 3
    private const val MIN_TAG_LENGTH = 2

    private val BOLD = Regex("\\*\\*(.+?)\\*\\*", RegexOption.DOT_MATCHES_ALL)
    private val ITALIC = Regex("(?<!\\*)\\*(?!\\*)(.+?)(?<!\\*)\\*(?!\\*)")
    private val UNDERSCORE = Regex("__(.+?)__")
    private val CODE = Regex("`(.+?)`")
    private val LINK = Regex("\\[([^\\]]+)]\\([^)]+\\)")
    private val HEADING = Regex("(?m)^#{1,6}\\s*")
    private val LIST_ITEM = Regex("(?m)^\\s*[-*+]\\s+")
    private val QUOTE = Regex("(?m)^\\s*>\\s*")
    private val WHITESPACE = Regex("\\s+")

    private val FIELD = Regex("^\\*\\*([^*:：]+)(?::\\*\\*|：\\*\\*|\\*\\*[:：])\\s*(.+)$")
    private val titleFields = setOf("title", "العنوان")
    private val eventFields = setOf("status", "event", "الحالة", "الحدث")
    private val priorityFields = setOf("priority", "الأولوية", "الاولوية")
    private val technicalValue = Regex("[a-zA-Z0-9][a-zA-Z0-9_./:@+\\-]*")

    data class Presentation(val title: String?, val details: String) {
        val isFieldList: Boolean get() = details.isNotBlank() && details.lineSequence().all { it.isBlank() || FIELD.matches(it.trim()) }
        val preview: String get() = details.lineSequence().map { strip(it) }.filter { it.isNotBlank() }.joinToString("\n")

        // Isolate identifiers in Arabic metadata on screen only. Copy/share retain the sender's bytes.
        val displayDetails: String get() = details.lines().joinToString("\n") { line ->
            val match = FIELD.matchEntire(line) ?: return@joinToString line
            val value = match.groupValues[2]
            if (match.groupValues[1].any { it in '\u0600'..'\u06ff' } && technicalValue.matches(value)) {
                line.dropLast(value.length) + "\u2066$value\u2069"
            } else line
        }
        val displayPreview: String get() = displayDetails.lineSequence().map { strip(it) }
            .filter { it.isNotBlank() }.joinToString("\n")
    }

    /** Markdown markers removed, whitespace collapsed, ready for a one or two line preview. */
    fun strip(markdown: String): String = markdown
        .replace(LINK, "$1")
        .replace(BOLD, "$1")
        .replace(UNDERSCORE, "$1")
        .replace(ITALIC, "$1")
        .replace(CODE, "$1")
        .replace(HEADING, "")
        .replace(LIST_ITEM, "")
        .replace(QUOTE, "")
        .replace(WHITESPACE, " ")
        .trim()

    /** Only remove verified, redundant fields. Copy and share always use the original notification. */
    fun present(title: String, body: String, channel: String, topic: String, priority: Int): Presentation {
        fun isSource(value: String) = value.equals(channel, true) || value.equals(topic, true)
        val headline = title.trim().takeUnless { it.isBlank() || isSource(it) }
        val lines = body.lines()
        val fields = lines.map { FIELD.matchEntire(it.trim())?.groupValues }
        val structured = lines.indices.all { lines[it].isBlank() || fields[it] != null }
        if (!structured) {
            val first = lines.first().trim()
            if (headline == null && first.length in MIN_TITLE_LENGTH..120 && first == strip(first) &&
                !isSource(first) && !first.contains("://") && !first.startsWith("```") &&
                !first.startsWith("~~~") && !lines.first().startsWith("    ") && fields.first() == null
            ) return Presentation(first, lines.drop(1).joinToString("\n").trimStart('\n'))
            return Presentation(headline, body)
        }
        fun label(i: Int) = fields[i]?.get(1)?.trim()?.lowercase().orEmpty()
        fun value(i: Int) = fields[i]?.get(2)?.trim().orEmpty()
        val keep = lines.indices.filterNot { i ->
            lines[i].isBlank() || (label(i) in titleFields && (isSource(value(i)) || value(i) == headline)) ||
                (label(i) in priorityFields && value(i) == priority.toString())
        }
        val promoted = if (headline != null) null else keep.firstOrNull { i ->
            (label(i) in eventFields || label(i) in titleFields) && value(i) == strip(value(i))
        }
        val event = headline ?: promoted?.let { value(it) }
        val details = keep.filter { it != promoted }.joinToString("\n") { lines[it] }
        return Presentation(event, if (event == null && details.isBlank()) body else details)
    }

    /** Tags shorter than two characters are noise (they read as a close button). */
    fun visibleTags(tags: List<String>): List<String> =
        tags.map { it.trim() }.filter { it.length >= MIN_TAG_LENGTH }

}
