package io.github.vooft.calencue.notes

/**
 * A note is stored as Markdown source. These functions sit between that source and the formatted editor, which
 * reads Markdown more eagerly than a note written as plain text expects and writes it more verbosely than a person
 * would.
 */

private val Fence = Regex("""^ {0,3}(`{3,}|~{3,})""")
private val TagStart = Regex("""<(?=[A-Za-z/!?])""")
private val LineBreakTag = Regex("""^<br\s*/?>""", RegexOption.IGNORE_CASE)
private val BracketedAddress = Regex("""^<[A-Za-z][A-Za-z0-9+.-]{1,31}:[^\s<>]*>""")
private val BracketedMail = Regex("""^<[^\s<>@]+@[^\s<>@]+>""")
private val Entity = Regex("""&(?=#[0-9]{1,7};|#[xX][0-9a-fA-F]{1,6};|[A-Za-z][A-Za-z0-9]{1,31};)""")
private val Link = Regex("""\[([^\[\]\s]+)]\(([^()\s]+)\)""")
private val Address = Regex("""^[A-Za-z][A-Za-z0-9+.-]{1,31}:[^\s<>]*$""")
private val Mail = Regex("""^[^\s<>@]+@[^\s<>@]+$""")
private const val EMPTY_LINE = "<br>"

/**
 * Makes the formatted editor show HTML tags and character references as the text they are written as, by escaping
 * them. Without this `List<String>` would lose `<String>` and `&amp;` would turn into `&` as soon as the note is
 * edited there. Addresses in angle brackets stay links, and `<br>` stays the empty line the editor writes it for.
 * Code is left alone: there Markdown reads nothing.
 */
fun protectLiteralMarkup(markdown: String): String = mapOutsideCode(markdown) { text ->
    val tagsEscaped = TagStart.replace(text) { match ->
        val rest = text.substring(match.range.first)
        val isKept = isEscaped(text, match.range.first) ||
            LineBreakTag.containsMatchIn(rest) || BracketedAddress.containsMatchIn(rest) || BracketedMail.containsMatchIn(rest)
        if (isKept) "<" else "\\<"
    }
    Entity.replace(tagsEscaped) { match -> if (isEscaped(tagsEscaped, match.range.first)) "&" else "\\&" }
}

/**
 * Shortens what the formatted editor writes: a link whose text is its own address becomes `<address>`, and empty
 * lines and spaces at the end are dropped.
 */
fun tidyEditorMarkdown(markdown: String): String {
    val shortened = mapOutsideCode(markdown) { text ->
        Link.replace(text) { match ->
            val (label, target) = match.destructured
            val isBareAddress = target == label && Address.matches(label)
            val isBareMail = target == "mailto:$label" && Mail.matches(label)
            if ((isBareAddress || isBareMail) && !isEscaped(text, match.range.first)) "<$label>" else match.value
        }
    }
    var trimmed = shortened.trimEnd()
    while (trimmed == EMPTY_LINE || trimmed.endsWith("\n" + EMPTY_LINE)) trimmed = trimmed.removeSuffix(EMPTY_LINE).trimEnd()
    return trimmed
}

/**
 * The address a link gets for what was typed as its address, or null when that cannot be one. Web and mail
 * addresses are the only kinds; a bare host name gets `https://` and a bare mail address `mailto:`.
 */
fun normalizeLinkAddress(input: String): String? {
    val address = input.trim()
    if (address.isEmpty() || address.any { it.isWhitespace() || it in "<>()[]\\\"" }) return null
    val lower = address.lowercase()
    return when {
        lower.startsWith("https://") || lower.startsWith("http://") -> address.takeIf { it.substringAfter("://").isNotEmpty() }
        lower.startsWith("mailto:") -> address.takeIf { Mail.matches(it.substring("mailto:".length)) }
        Mail.matches(address) && '/' !in address -> "mailto:$address"
        "://" in address -> null
        else -> "https://$address"
    }
}

/** Whether the character at [index] follows an odd number of backslashes. */
private fun isEscaped(text: String, index: Int): Boolean {
    var backslashes = 0
    while (index - backslashes > 0 && text[index - backslashes - 1] == '\\') backslashes++
    return backslashes % 2 == 1
}

/** Applies [transform] to everything that is not a fenced code block or a code span within one line. */
private fun mapOutsideCode(markdown: String, transform: (String) -> String): String {
    var fence: String? = null
    return markdown.split('\n').joinToString("\n") { line ->
        val marker = Fence.find(line)?.groupValues?.get(1)
        val open = fence
        when {
            open != null -> {
                if (marker != null && closesFence(line, marker, open)) fence = null
                line
            }
            marker != null -> {
                fence = marker
                line
            }
            else -> mapOutsideCodeSpans(line, transform)
        }
    }
}

/** Whether [line], which starts with [marker], ends the code block that [open] began. */
private fun closesFence(line: String, marker: String, open: String): Boolean =
    marker[0] == open[0] && marker.length >= open.length && line.trim().all { it == open[0] }

private fun mapOutsideCodeSpans(line: String, transform: (String) -> String): String {
    if ('`' !in line) return transform(line)
    val result = StringBuilder()
    var textStart = 0
    var index = 0
    while (index < line.length) {
        if (line[index] != '`' || isEscaped(line, index)) {
            index++
            continue
        }
        val runEnd = endOfBackticks(line, index)
        val close = closingBackticks(line, runEnd, runEnd - index)
        if (close < 0) {
            index = runEnd
        } else {
            result.append(transform(line.substring(textStart, index))).append(line, index, close)
            textStart = close
            index = close
        }
    }
    return result.append(transform(line.substring(textStart))).toString()
}

private fun endOfBackticks(line: String, start: Int): Int {
    var end = start
    while (end < line.length && line[end] == '`') end++
    return end
}

/** The index behind the next run of exactly [length] backticks at or after [from], or -1. */
private fun closingBackticks(line: String, from: Int, length: Int): Int {
    var index = from
    while (index < line.length) {
        if (line[index] != '`') {
            index++
            continue
        }
        val end = endOfBackticks(line, index)
        if (end - index == length) return end
        index = end
    }
    return -1
}
