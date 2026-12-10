package me.jordanfails.unify.visual.animation

import kotlin.math.pow

/** Changes how tween progress speeds up or slows down without changing its duration. */
fun interface Easing {
    fun apply(progress: Double): Double

    companion object {
        @JvmField val LINEAR = Easing { it }
        @JvmField val IN_QUAD = Easing { it * it }
        @JvmField val OUT_QUAD = Easing { 1.0 - (1.0 - it) * (1.0 - it) }
        @JvmField val IN_OUT_CUBIC = Easing {
            if (it < 0.5) 4.0 * it * it * it else 1.0 - (-2.0 * it + 2.0).pow(3.0) / 2.0
        }
    }
}
