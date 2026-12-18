package com.looker.droidify.external

private val emoji = mapOf(
    "shipit" to "🚀", "rocket" to "🚀", "sparkles" to "✨", "bug" to "🐛", "wrench" to "🔧",
    "memo" to "📝", "warning" to "⚠️", "gear" to "⚙️", "art" to "🎨", "package" to "📦",
    "boom" to "💥", "lock" to "🔒", "zap" to "⚡", "fire" to "🔥", "tada" to "🎉",
    "recycle" to "♻️", "construction" to "🚧", "hammer" to "🔨", "hammer_and_wrench" to "🛠️",
    "white_check_mark" to "✅", "heavy_check_mark" to "✔️", "x" to "❌", "books" to "📚",
    "book" to "📖", "pencil" to "📝", "pencil2" to "✏️", "eyes" to "👀", "heart" to "❤️",
    "arrow_up" to "⬆️", "arrow_down" to "⬇️", "ambulance" to "🚑", "rotating_light" to "🚨",
    "test_tube" to "🧪", "globe_with_meridians" to "🌐", "lipstick" to "💄", "broom" to "🧹",
    "+1" to "👍", "-1" to "👎", "pray" to "🙏", "star" to "⭐", "new" to "🆕",
)

private val shortcode = Regex("""(?<![\w/]):([a-z0-9_+-]+):(?!\w)""")
private val markup = Regex("""<!--[\s\S]*?-->|<(/?)([a-zA-Z0-9]+)\b(?:[^>"']++|"[^"]*"|'[^']*')*+>""")
private val literalTags = setOf("pre", "code", "script", "style", "kbd", "samp")

// Work on rendered text so fenced, indented, inline and raw HTML code all have the same protection.
internal fun expandEmoji(html: String): String = buildString(html.length) {
    var depth = 0
    var start = 0
    fun appendText(end: Int) {
        val text = html.substring(start, end)
        append(if (depth > 0) text else shortcode.replace(text) { emoji[it.groupValues[1]] ?: it.value })
    }
    for (tag in markup.findAll(html)) {
        appendText(tag.range.first)
        append(tag.value)
        if (tag.groupValues[2].lowercase() in literalTags && !tag.value.endsWith("/>")) {
            if (tag.groupValues[1].isEmpty()) depth++ else if (depth > 0) depth--
        }
        start = tag.range.last + 1
    }
    appendText(html.length)
}

// Add discretionary breaks only to visible URL labels after translation, never to href or code.
private val urlLabel = Regex("""(<a\s[^>]*>)(https?://)([^<\s]+)(?=</a>)""", RegexOption.IGNORE_CASE)

internal fun wrapUrlLabels(html: String): String = urlLabel.replace(html) {
    val (anchor, scheme, path) = it.destructured
    anchor + scheme + path.replace("/", "/<wbr>")
}
