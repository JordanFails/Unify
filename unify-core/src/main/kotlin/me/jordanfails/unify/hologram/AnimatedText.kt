package me.jordanfails.unify.hologram

/**
 * `{anim:a|b|c}` in a text line cycles through its frames, every 10 ticks by default.
 * `{anim:5:a|b|c}` sets the speed in ticks. A line can hold several, each with its own speed.
 */
internal object AnimatedText {
    private val TOKEN = Regex("""\{anim:(?:(\d+):)?([^}]*)}""")
    private const val DEFAULT_TICKS = 10L

    fun isAnimated(text: String): Boolean = TOKEN.containsMatchIn(text)

    /** [text] as it looks on server tick [tick]. Every viewer sees the same frame. */
    fun frame(text: String, tick: Long): String = TOKEN.replace(text) { match ->
        val frames = match.groupValues[2].split('|')
        val ticks = match.groupValues[1].toLongOrNull()?.coerceAtLeast(1L) ?: DEFAULT_TICKS
        frames[((tick / ticks) % frames.size).toInt()]
    }
}
