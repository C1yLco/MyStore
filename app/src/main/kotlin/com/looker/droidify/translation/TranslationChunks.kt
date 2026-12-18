package com.looker.droidify.translation

internal const val MAX_TRANSLATE_CHUNK = 1500

/** Keep separators with their paragraph so trimming for the engine can be reversed exactly. */
internal fun translationChunks(text: String): List<String> = buildList {
    var start = 0
    while (text.length - start > MAX_TRANSLATE_CHUNK) {
        val limit = start + MAX_TRANSLATE_CHUNK
        val paragraph = (limit - 1 downTo start).firstOrNull { text[it] == '\n' }
        val space = (limit - 1 downTo start).firstOrNull { text[it].isWhitespace() }
        val end = when {
            paragraph != null -> paragraph + 1
            space != null -> space + 1
            text[limit - 1].isHighSurrogate() -> limit - 1
            else -> limit
        }
        add(text.substring(start, end))
        start = end
    }
    add(text.substring(start))
}
