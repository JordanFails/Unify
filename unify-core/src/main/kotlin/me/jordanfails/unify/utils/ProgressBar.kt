package me.jordanfails.unify.utils

import org.bukkit.ChatColor

object ProgressBars {

    /**
     * A bar for [current] out of [max]. [done] and [remaining] are put in front of each half as-is, so pass
     * MiniMessage tags (`<green>`, `<#2bb743>`) or legacy codes to match how the result gets translated.
     */
    @JvmStatic
    @JvmOverloads
    fun of(
        current: Number,
        max: Number,
        totalBars: Int = 20,
        symbol: Char = '|',
        done: String = "<#2bb743>",
        remaining: String = "<#ff3d43>",
    ): String {
        val bars = totalBars.coerceAtLeast(0)
        val filled = filled(current, max, bars)
        return done + symbol.toString().repeat(filled) + remaining + symbol.toString().repeat(bars - filled)
    }

    /** Same bar with ChatColors. Both colors are required so calls without them don't match two overloads. */
    @JvmStatic
    @JvmOverloads
    fun of(
        current: Number,
        max: Number,
        totalBars: Int = 20,
        symbol: Char = '|',
        done: ChatColor,
        remaining: ChatColor,
    ): String = of(current, max, totalBars, symbol, done.toString(), remaining.toString())

    /** How many of [totalBars] are filled; a max of zero or less counts as complete. */
    private fun filled(current: Number, max: Number, bars: Int): Int {
        val maxValue = max.toDouble()
        if (maxValue <= 0.0) return bars
        val ratio = (current.toDouble() / maxValue).coerceIn(0.0, 1.0)
        return (bars * ratio).toInt()
    }

    @JvmStatic
    fun calculatePercentage(current: Int, target: Int): Int {
        if (target <= 0) return 0
        return ((current.toDouble() / target) * 100).toInt().coerceIn(0, 100)
    }

    @JvmStatic
    fun calculatePercentage(current: Double, target: Double): Int {
        if (target <= 0) return 0
        return ((current / target) * 100).toInt().coerceIn(0, 100)
    }
}
