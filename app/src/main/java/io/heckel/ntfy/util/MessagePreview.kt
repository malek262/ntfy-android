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

    /** A line shaped like `**Label:** value`; group 1 is the label, group 2 the value. */
    private val LABEL_VALUE = Regex("^\\s*\\*\\*(.+?)\\*\\*\\s*[:：]?\\s*(.*)$")

    private data class Preview(val title: String?, val body: String)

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

    /**
     * Row title: the message title, unless it only repeats the channel name. In that case the
     * first meaningful body value is used. Returns null when there is nothing worth a title line.
     */
    fun titleFor(title: String, body: String, channelName: String): String? =
        compute(title, body, channelName).title

    /** Row preview: markers stripped, the title line and channel echoes removed. */
    fun bodyFor(title: String, body: String, channelName: String): String =
        compute(title, body, channelName).body

    /** Tags shorter than two characters are noise (they read as a close button). */
    fun visibleTags(tags: List<String>): List<String> =
        tags.map { it.trim() }.filter { it.length >= MIN_TAG_LENGTH }

    private fun compute(title: String, body: String, channelName: String): Preview {
        val name = channelName.trim()
        val ownTitle = title.trim()
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val withoutEchoes = lines.filterNot { isChannelEcho(it, name) }

        if (ownTitle.isNotEmpty() && !ownTitle.equals(name, ignoreCase = true)) {
            return Preview(strip(ownTitle), strip(withoutEchoes.joinToString(" ")))
        }

        val index = lines.indexOfFirst { !isChannelEcho(it, name) }
        if (index >= 0) {
            val candidate = valueOf(lines[index])
            if (candidate.length >= MIN_TITLE_LENGTH && !candidate.equals(name, ignoreCase = true)) {
                val rest = lines.filterIndexed { i, _ -> i != index }.filterNot { isChannelEcho(it, name) }
                return Preview(candidate, strip(rest.joinToString(" ")))
            }
        }
        return Preview(null, strip(withoutEchoes.joinToString(" ")))
    }

    private fun valueOf(line: String): String {
        val match = LABEL_VALUE.matchEntire(line) ?: return strip(line)
        val value = match.groupValues[2].trim()
        return if (value.isEmpty()) strip(match.groupValues[1]) else strip(value)
    }

    private fun isChannelEcho(line: String, channelName: String): Boolean {
        if (channelName.isEmpty()) return false
        return valueOf(line).equals(channelName, ignoreCase = true)
    }
}
