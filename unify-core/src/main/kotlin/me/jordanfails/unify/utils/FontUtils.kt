package me.jordanfails.unify.utils

/**
 * Converts text to small caps ("Hello" → "ʜᴇʟʟᴏ") without touching anything that isn't plain text:
 * - legacy color codes (`&a`, `§l`) and hex colors (`&#FF00AA`, `§x§F§F§0§0§A§A`)
 * - MiniMessage tags (`<red>`, `<gradient:#fff:#000>`, `</bold>`)
 * - Unify placeholders (`{player}`) and PlaceholderAPI placeholders (`%player_name%`)
 * - anything wrapped in `<nofont>…</nofont>`, e.g. player names; the markers themselves are removed
 *
 * Translating already-converted text changes nothing, so it's safe to run twice.
 */
object FontUtils {

    const val NO_FONT_START = "<nofont>"
    const val NO_FONT_END = "</nofont>"

    private val mapper: Map<Char, Char> = mapOf(
        'a' to 'ᴀ', 'b' to 'ʙ', 'c' to 'ᴄ', 'd' to 'ᴅ', 'e' to 'ᴇ',
        'f' to 'ꜰ', 'g' to 'ɢ', 'h' to 'ʜ', 'i' to 'ɪ', 'j' to 'ᴊ',
        'k' to 'ᴋ', 'l' to 'ʟ', 'm' to 'ᴍ', 'n' to 'ɴ', 'o' to 'ᴏ',
        'p' to 'ᴘ', 'q' to 'ǫ', 'r' to 'ʀ', 's' to 'ѕ', 't' to 'ᴛ',
        'u' to 'ᴜ', 'v' to 'ᴠ', 'w' to 'ᴡ', 'x' to 'х', 'y' to 'ʏ',
        'z' to 'ᴢ',
    ).let { lower -> lower + lower.mapKeys { it.key.uppercaseChar() } }

    private const val LEGACY_CODES = "0123456789abcdefklmnorxABCDEFKLMNORX"
    private const val HEX = "0123456789abcdefABCDEF"

    // Only real MiniMessage tag names count, so text like "<Click to buy>" still gets converted.
    private val miniMessageTags = setOf(
        "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray", "grey",
        "dark_gray", "dark_grey", "blue", "green", "aqua", "red", "light_purple", "yellow", "white",
        "color", "colour", "c", "bold", "b", "italic", "i", "em", "underlined", "u", "strikethrough", "st",
        "obfuscated", "obf", "reset", "gradient", "rainbow", "transition", "hover", "click", "key", "lang",
        "tr", "translate", "lang_or", "tr_or", "translate_or", "insertion", "font", "newline", "br",
        "selector", "sel", "score", "nbt", "data", "pride", "shadow", "sprite", "head",
    )

    fun translate(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val skip = protectedLength(s, i)
            if (skip > 0) {
                sb.append(s, i, i + skip)
                i += skip
                continue
            }
            if (s.startsWith(NO_FONT_START, i)) {
                val end = s.indexOf(NO_FONT_END, i + NO_FONT_START.length)
                    .takeIf { it >= 0 } ?: s.length
                sb.append(s, i + NO_FONT_START.length, end)
                i = minOf(s.length, end + NO_FONT_END.length)
                continue
            }
            if (s.startsWith(NO_FONT_END, i)) { // stray closing marker
                i += NO_FONT_END.length
                continue
            }
            val char = s[i]
            sb.append(mapper[char] ?: char)
            i++
        }
        return sb.toString()
    }

    fun translate(s: List<String>): List<String> = s.map(::translate)

    /** Removes `<nofont>` markers without converting anything, for text that isn't getting a font. */
    fun stripMarkers(s: String): String =
        if (!s.contains(NO_FONT_START) && !s.contains(NO_FONT_END)) s
        else s.replace(NO_FONT_START, "").replace(NO_FONT_END, "")

    /** How many characters starting at [i] must be copied as-is, or 0 if [i] starts plain text. */
    private fun protectedLength(s: String, i: Int): Int {
        val char = s[i]
        val next = s.getOrNull(i + 1)
        return when {
            (char == '&' || char == '§') && next == '#' && isHex(s, i + 2, 6) -> 8
            (char == '&' || char == '§') && next != null && next in LEGACY_CODES -> 2
            char == '<' -> miniMessageTagLength(s, i)
            char == '{' -> placeholderLength(s, i, '}', requireUnderscore = false)
            char == '%' -> placeholderLength(s, i, '%', requireUnderscore = true)
            else -> 0
        }
    }

    private fun isHex(s: String, from: Int, count: Int): Boolean =
        from + count <= s.length && (from until from + count).all { s[it] in HEX }

    private fun miniMessageTagLength(s: String, i: Int): Int {
        val close = s.indexOf('>', i + 1)
        if (close < 0 || close - i > 256) return 0
        val inner = s.substring(i + 1, close)
        if ('<' in inner || '\n' in inner) return 0
        val name = inner.removePrefix("/").removePrefix("!").substringBefore(':').lowercase()
        val isTag = name in miniMessageTags || (name.startsWith("#") && name.length == 7 && isHex(name, 1, 6))
        return if (isTag) close - i + 1 else 0
    }

    // `{player}` or `%player_name%`. PlaceholderAPI identifiers always contain an underscore, which
    // keeps text like "50% off, 20% more" from being treated as a placeholder.
    private fun placeholderLength(s: String, i: Int, end: Char, requireUnderscore: Boolean): Int {
        var j = i + 1
        while (j < s.length && (s[j].isLetterOrDigit() || s[j] in "_.:-")) j++
        if (j == i + 1 || j >= s.length || s[j] != end) return 0
        if (requireUnderscore && '_' !in s.substring(i + 1, j)) return 0
        return j - i + 1
    }
}
