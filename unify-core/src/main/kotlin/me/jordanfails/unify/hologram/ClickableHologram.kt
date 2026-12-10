package me.jordanfails.unify.hologram

import com.cryptomorin.xseries.XSound
import me.jordanfails.unify.module.UnifyModule
import me.jordanfails.unify.utils.CC
import me.jordanfails.unify.utils.checkMainThread
import org.bukkit.Bukkit
import org.bukkit.ChatColor
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.util.Vector
import java.util.UUID
import kotlin.math.abs

/**
 * A hologram with buttons. Lines with an action grow when a viewer looks at them, play a little
 * press animation and a click sound when clicked, and run their action for whoever clicked.
 *
 * Any number of players can view it, each with their own hover. It's drawn with text displays on
 * 1.20.2+ and with armor stands before that, where hovering swaps in the line's hover text instead.
 *
 * ```
 * ClickableHologram.create(plugin, location) {
 *     text("&6&lArena")
 *     button("&aJoin", hover = "&a» Join «") { player -> arena.join(player) }
 *     button("&cLeave") { player -> arena.leave(player) }
 * }.also { holo -> Bukkit.getOnlinePlayers().forEach(holo::addViewer) }
 * ```
 *
 * Lines hang down from [location], so adding lines at the bottom doesn't move the ones above.
 */
class ClickableHologram internal constructor(
    val owner: Plugin,
    location: Location,
    lines: List<Line>,
) : AutoCloseable {

    /** A line of text. With an [action] it's a button; [hoverText] replaces the text while it's looked at. */
    data class Line(val text: String, val hoverText: String? = null, val action: ((Player) -> Unit)? = null) {
        val isButton: Boolean get() = action != null
    }

    val uuid: UUID = UUID.randomUUID()

    /** The top of the hologram. */
    var location: Location = location.clone()
        private set
        get() = field.clone()

    var lines: List<Line> = lines.take(MAX_LINES)
        set(value) {
            checkOpen()
            field = value.take(MAX_LINES)
            views.values.forEach { it.update() }
        }

    /** Vertical distance between lines, in blocks. */
    var spacing: Double = DEFAULT_SPACING
        set(value) {
            checkOpen()
            require(value > 0.0) { "Spacing must be positive" }
            field = value
            views.values.forEach { it.respawn() }
        }

    /** Players further than this many blocks away don't get the hologram at all. */
    var viewDistance: Double = 48.0

    /** How far away a viewer can be and still hover and click lines. */
    var reach: Double = 8.0

    /** Whether clicking plays a soft click sound to the clicker. */
    var clickSound: Boolean = true

    var isClosed: Boolean = false
        private set

    private val viewers = LinkedHashSet<UUID>()
    private val views = HashMap<UUID, ClickableView>()

    fun addViewer(player: Player) {
        checkOpen()
        viewers += player.uniqueId
        updateRange(player)
    }

    fun removeViewer(player: Player) {
        checkMainThread()
        viewers -= player.uniqueId
        views.remove(player.uniqueId)?.remove()
    }

    fun hasViewer(player: Player): Boolean = player.uniqueId in viewers

    fun teleport(destination: Location) {
        checkOpen()
        location = destination.clone()
        views.values.forEach { it.respawn() }
    }

    override fun close() {
        checkMainThread()
        if (isClosed) return
        views.values.forEach { it.remove() }
        views.clear()
        viewers.clear()
        isClosed = true
        ClickableHolograms.forget(this)
    }

    // ── Driven by ClickableHolograms ────────────────────────────────────────

    internal fun tick() {
        for (uuid in viewers.toList()) {
            val player = Bukkit.getPlayer(uuid) ?: continue
            updateRange(player)
            views[uuid]?.hover(lineUnderCrosshair(player))
        }
    }

    /** Runs the line [player] is hovering, if any. True when something was clicked. */
    internal fun click(player: Player): Boolean {
        val view = views[player.uniqueId] ?: return false
        val index = view.hovered.takeIf { it >= 0 } ?: return false
        val line = lines.getOrNull(index)?.takeIf { it.isButton } ?: return false
        view.press(index)
        if (clickSound) XSound.UI_BUTTON_CLICK.get()?.let { player.playSound(player.location, it, 0.35f, 1.6f) }
        line.action!!.invoke(player)
        return true
    }

    internal fun owns(player: Player, entityId: Int): Boolean = views[player.uniqueId]?.owns(entityId) == true

    internal fun forget(player: Player) {
        viewers -= player.uniqueId
        views.remove(player.uniqueId)?.remove()
    }

    internal fun resetView(player: Player) {
        views.remove(player.uniqueId)?.remove()
        updateRange(player)
    }

    // ── Geometry ────────────────────────────────────────────────────────────

    /** Where line [index] sits: the bottom of its text. */
    internal fun linePosition(index: Int): Location = location.subtract(0.0, (index + 1) * spacing, 0.0)

    private fun updateRange(player: Player) {
        val here = location
        val inRange = player.world == here.world && player.location.distanceSquared(here) <= viewDistance * viewDistance
        val view = views[player.uniqueId]
        if (inRange && view == null) {
            views[player.uniqueId] = ClickableView.create(this, player).also { it.update() }
        } else if (!inRange && view != null) {
            views.remove(player.uniqueId)?.remove()
        }
    }

    /**
     * The button [player] is looking at, or -1. Each line is treated as a flat strip facing them, which
     * is exactly what a billboarded line is.
     */
    private fun lineUnderCrosshair(player: Player): Int {
        val eye = player.eyeLocation
        val top = location
        if (eye.world != top.world) return -1
        val maxDistance = reach + lines.size * spacing
        if (eye.distanceSquared(top) > maxDistance * maxDistance) return -1

        val origin = eye.toVector()
        val direction = eye.direction
        var best = -1
        var bestDistance = Double.MAX_VALUE
        lines.forEachIndexed { index, line ->
            if (!line.isButton) return@forEachIndexed
            val center = linePosition(index).toVector().add(Vector(0.0, ClickableView.textCenter, 0.0))
            val normal = origin.clone().subtract(center).setY(0)
            if (normal.lengthSquared() < 1.0E-4) return@forEachIndexed
            normal.normalize()

            val facing = direction.dot(normal)
            if (facing >= 0) return@forEachIndexed // looking away
            val distance = center.clone().subtract(origin).dot(normal) / facing
            if (distance < 0 || distance > reach || distance >= bestDistance) return@forEachIndexed

            val offset = origin.clone().add(direction.clone().multiply(distance)).subtract(center)
            val right = Vector(-normal.z, 0.0, normal.x)
            if (abs(offset.dot(right)) <= width(line) / 2 && abs(offset.y) <= spacing / 2) {
                best = index
                bestDistance = distance
            }
        }
        return best
    }

    private fun checkOpen() {
        checkMainThread()
        check(!isClosed) { "This hologram is closed" }
    }

    /** A Kotlin builder for [lines]. */
    class Builder internal constructor() {
        internal val lines = mutableListOf<Line>()

        fun text(text: String) {
            lines += Line(text)
        }

        fun button(text: String, hover: String? = null, action: (Player) -> Unit) {
            lines += Line(text, hover, action)
        }
    }

    companion object {
        internal const val MAX_LINES = 30
        private const val DEFAULT_SPACING = 0.3

        /** Creates a clickable hologram, closed automatically when [owner] disables. Add viewers to show it. */
        @JvmStatic
        fun create(owner: Plugin, location: Location, lines: List<Line>): ClickableHologram {
            UnifyModule.HOLOGRAMS.require()
            checkMainThread()
            require(owner.isEnabled) { "The owning plugin must be enabled" }
            return ClickableHologram(owner, location, lines).also(ClickableHolograms::track)
        }

        fun create(owner: Plugin, location: Location, build: Builder.() -> Unit): ClickableHologram =
            create(owner, location, Builder().apply(build).lines)

        /** About how wide a line is in blocks, from the default font's character widths. */
        internal fun width(line: Line): Double {
            val text = listOfNotNull(line.text, line.hoverText).maxByOrNull { it.length }.orEmpty()
            val translated = CC.translate(text)
            val bold = translated.contains("§l", ignoreCase = true)
            val pixels = ChatColor.stripColor(translated).orEmpty().sumOf { char ->
                when (char) {
                    'i', '!', '.', ',', ':', ';', '|', '\'' -> 2
                    'l', '`' -> 3
                    'I', 't', '[', ']', ' ' -> 4
                    'f', 'k', '<', '>', '"', '(', ')', '*', '{', '}' -> 5
                    '@', '~' -> 7
                    else -> 6
                }.toInt() + if (bold) 1 else 0
            }
            return pixels * 0.025 * ClickableView.HOVER_SCALE
        }
    }
}
