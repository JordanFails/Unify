package me.jordanfails.unify.visual.animation

import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.utils.checkMainThread
import org.bukkit.plugin.Plugin
import org.bukkit.scheduler.BukkitTask
import java.util.logging.Level

/** A single playback of tick-based cues and tweens. Tick zero runs on the next server tick. */
class AnimationTimeline internal constructor(
    private val owner: Plugin,
    private val onFinished: () -> Unit,
) {
    private val frames = mutableMapOf<Long, MutableList<() -> Unit>>()
    private val tweens = mutableListOf<Tween>()
    private var task: BukkitTask? = null
    private var finished = false
    private var tick = 0L
    private var lastTick = 0L

    val isPlaying: Boolean get() = task != null

    fun at(tick: Long, action: () -> Unit): AnimationTimeline = apply {
        checkEditable()
        require(tick >= 0) { "Timeline ticks cannot be negative" }
        frames.getOrPut(tick) { mutableListOf() }.add(action)
        lastTick = maxOf(lastTick, tick)
    }

    @JvmOverloads
    fun tween(
        startTick: Long,
        duration: Long,
        easing: Easing = Easing.LINEAR,
        action: (Double) -> Unit,
    ): AnimationTimeline = apply {
        checkEditable()
        require(startTick >= 0 && duration > 0 && duration <= Long.MAX_VALUE - startTick) { "Invalid tween range" }
        val end = startTick + duration
        tweens += Tween(startTick, end, easing, action)
        lastTick = maxOf(lastTick, end)
    }

    fun play(): AnimationTimeline = apply {
        checkEditable()
        val core = UnifyCore.instance
        task = core.server.scheduler.runTaskTimer(core, Runnable(::advance), 1L, 1L)
    }

    fun cancel() {
        checkMainThread()
        if (finished) return
        finished = true
        task?.cancel()
        task = null
        frames.clear()
        tweens.clear()
        onFinished()
    }

    private fun checkEditable() {
        checkMainThread()
        check(!finished && !isPlaying) { "This timeline has already started or closed" }
    }

    private fun advance() {
        // A cue may cancel the timeline or close its scene.
        for (action in frames.remove(tick).orEmpty()) {
            runCue(action)
            if (finished) return
        }
        for (tween in tweens) {
            if (tick !in tween.start..tween.end) continue
            runCue {
                val progress = (tick - tween.start).toDouble() / (tween.end - tween.start)
                tween.action(tween.easing.apply(progress))
            }
            if (finished) return
        }
        if (tick == lastTick) cancel() else tick++
    }

    private fun runCue(action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            owner.logger.log(Level.WARNING, "Visual animation cue failed at tick $tick", error)
        } catch (error: LinkageError) {
            owner.logger.log(Level.WARNING, "Visual animation cue failed at tick $tick", error)
        }
    }

    private data class Tween(val start: Long, val end: Long, val easing: Easing, val action: (Double) -> Unit)
}
