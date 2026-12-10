package me.jordanfails.unify.hologram

import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes
import com.github.retrooper.packetevents.util.Vector3f
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.packet.Packets
import me.jordanfails.unify.utils.CC
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.util.UUID

/** What one viewer sees of a [ClickableHologram]: its client-side entities and which line they hover. */
internal abstract class ClickableView(protected val hologram: ClickableHologram, protected val viewer: Player) {

    /** The line under the viewer's crosshair, or -1. */
    var hovered = -1
        private set

    protected val ids = mutableListOf<Int>()
    private var rendered: List<ClickableHologram.Line> = emptyList()

    /** Sends only what changed: new lines, changed text, and lines that are gone. */
    fun update() {
        val lines = hologram.lines
        if (hovered >= lines.size || hovered >= 0 && !lines[hovered].isButton) hovered = -1
        lines.forEachIndexed { index, line ->
            if (index >= ids.size) {
                ids += Packets.nextEntityId().also(ClickableHolograms::claim)
                spawnLine(index, line)
            } else if (rendered[index] != line) {
                sendText(index, line)
            }
        }
        if (ids.size > lines.size) destroy(ids.subList(lines.size, ids.size).toList())
        rendered = lines
        updateClickBox()
    }

    fun hover(index: Int) {
        if (index == hovered) return
        val previous = hovered
        hovered = index
        if (previous in ids.indices) setHovered(previous, false)
        if (index in ids.indices) setHovered(index, true)
    }

    /** A quick dip in size when a line is clicked, so the click feels like it landed. */
    open fun press(index: Int) {}

    fun respawn() {
        remove()
        rendered = emptyList()
        hovered = -1
        update()
    }

    open fun remove() {
        destroy(ids.toList())
    }

    open fun owns(entityId: Int): Boolean = entityId in ids

    protected open fun updateClickBox() {}

    protected abstract fun spawnLine(index: Int, line: ClickableHologram.Line)

    protected abstract fun sendText(index: Int, line: ClickableHologram.Line)

    protected abstract fun setHovered(index: Int, hovered: Boolean)

    protected fun destroy(entityIds: List<Int>) {
        if (entityIds.isEmpty()) return
        Packets.send(viewer, WrapperPlayServerDestroyEntities(*entityIds.toIntArray()))
        entityIds.forEach(ClickableHolograms::release)
        ids.removeAll(entityIds)
    }

    protected fun isHovered(index: Int): Boolean = index == hovered

    protected fun displayText(index: Int, line: ClickableHologram.Line): String =
        CC.translate(if (isHovered(index) && line.hoverText != null) line.hoverText else line.text)

    companion object {
        const val HOVER_SCALE = 1.2f

        private val displays by lazy { Packets.atLeast(ServerVersion.V_1_20_2) }

        /** Height of a line's middle above its position, used for hover detection. */
        val textCenter: Double get() = if (displays) DisplayView.LINE_HEIGHT / 2 else ArmorStandView.NAME_CENTER

        fun create(hologram: ClickableHologram, viewer: Player): ClickableView =
            if (displays) DisplayView(hologram, viewer) else ArmorStandView(hologram, viewer)
    }
}

/** 1.20.2+: billboarded text displays that grow smoothly on hover, plus a click box for empty-hand clicks. */
private class DisplayView(hologram: ClickableHologram, viewer: Player) : ClickableView(hologram, viewer) {

    private var boxId = -1
    private var boxSize = 0f to 0f

    override fun spawnLine(index: Int, line: ClickableHologram.Line) {
        val at = hologram.linePosition(index)
        Packets.spawnLiving(viewer, ids[index], UUID.randomUUID(), EntityTypes.TEXT_DISPLAY, at.x, at.y, at.z, 0f, 0f, listOf(
            EntityData(9, EntityDataTypes.INT, TRANSITION_TICKS),
            EntityData(15, EntityDataTypes.BYTE, 3.toByte()), // billboard: always faces the viewer
            EntityData(16, EntityDataTypes.INT, 15 shl 4 or (15 shl 20)), // full bright, even at night
            EntityData(24, EntityDataTypes.INT, 1000), // don't wrap
            EntityData(25, EntityDataTypes.INT, 0), // no background
            EntityData(27, EntityDataTypes.BYTE, 0x01.toByte()), // text shadow
            text(index, line),
        ) + scale(if (isHovered(index)) HOVER_SCALE else 1f))
    }

    override fun sendText(index: Int, line: ClickableHologram.Line) {
        Packets.send(viewer, WrapperPlayServerEntityMetadata(ids[index], listOf(text(index, line))))
    }

    override fun setHovered(index: Int, hovered: Boolean) {
        val line = hologram.lines.getOrNull(index) ?: return
        Packets.send(viewer, WrapperPlayServerEntityMetadata(ids[index], scale(if (hovered) HOVER_SCALE else 1f) + text(index, line)))
    }

    override fun press(index: Int) {
        val id = ids.getOrNull(index) ?: return
        Packets.send(viewer, WrapperPlayServerEntityMetadata(id, scale(PRESS_SCALE, ticks = 1)))
        Bukkit.getScheduler().runTaskLater(UnifyCore.instance, Runnable {
            if (id in ids && viewer.isOnline) {
                Packets.send(viewer, WrapperPlayServerEntityMetadata(id, scale(if (isHovered(index)) HOVER_SCALE else 1f)))
            }
        }, 2L)
    }

    override fun remove() {
        super.remove()
        removeBox()
    }

    override fun owns(entityId: Int): Boolean = entityId == boxId || super.owns(entityId)

    /**
     * One invisible interaction box over the buttons. Without it a right click with an empty hand
     * sends nothing, since the client only reports those when aiming at an entity.
     */
    override fun updateClickBox() {
        val lines = hologram.lines
        val width = lines.filter { it.isButton }.maxOfOrNull { ClickableHologram.width(it) }?.toFloat() ?: 0f
        val height = (lines.size * hologram.spacing).toFloat()
        if (boxSize == width to height) return
        removeBox()
        boxSize = width to height
        if (width <= 0f) return

        // It grows up from its feet, so it sits at the bottom line.
        val at = hologram.linePosition(lines.size - 1)
        boxId = Packets.nextEntityId().also(ClickableHolograms::claim)
        Packets.spawnLiving(viewer, boxId, UUID.randomUUID(), EntityTypes.INTERACTION, at.x, at.y, at.z, 0f, 0f, listOf(
            EntityData(8, EntityDataTypes.FLOAT, width),
            EntityData(9, EntityDataTypes.FLOAT, height),
            EntityData(10, EntityDataTypes.BOOLEAN, true), // swing the arm like a real click
        ))
    }

    private fun removeBox() {
        if (boxId < 0) return
        Packets.send(viewer, WrapperPlayServerDestroyEntities(boxId))
        ClickableHolograms.release(boxId)
        boxId = -1
        boxSize = 0f to 0f
    }

    @Suppress("DEPRECATION") // the JSON form keeps Adventure types out of the call
    private fun text(index: Int, line: ClickableHologram.Line): EntityData<*> =
        EntityData(23, EntityDataTypes.COMPONENT, Packets.json(displayText(index, line)))

    /** Grows from the middle of the line, so it doesn't climb into the line above. */
    private fun scale(scale: Float, ticks: Int = TRANSITION_TICKS): List<EntityData<*>> = listOf(
        EntityData(8, EntityDataTypes.INT, 0), // start the transition now
        EntityData(9, EntityDataTypes.INT, ticks),
        EntityData(11, EntityDataTypes.VECTOR3F, Vector3f(0f, (-(scale - 1) * LINE_HEIGHT / 2).toFloat(), 0f)),
        EntityData(12, EntityDataTypes.VECTOR3F, Vector3f(scale, scale, scale)),
    )

    companion object {
        const val LINE_HEIGHT = 0.25 // ten of a text display's pixels
        private const val TRANSITION_TICKS = 3
        private const val PRESS_SCALE = 1.05f
    }
}

/** Before 1.20.2: armor stand names. Hovering swaps in the hover text, or wraps the line in arrows. */
private class ArmorStandView(hologram: ClickableHologram, viewer: Player) : ClickableView(hologram, viewer) {

    override fun spawnLine(index: Int, line: ClickableHologram.Line) {
        val at = hologram.linePosition(index)
        Packets.spawnLiving(viewer, ids[index], UUID.randomUUID(), EntityTypes.ARMOR_STAND, at.x, at.y, at.z, 0f, 0f,
            HologramRenderer.textLineData(text(index, line)))
    }

    override fun sendText(index: Int, line: ClickableHologram.Line) {
        Packets.send(viewer, WrapperPlayServerEntityMetadata(ids[index], Packets.customName(text(index, line))))
    }

    override fun setHovered(index: Int, hovered: Boolean) {
        hologram.lines.getOrNull(index)?.let { sendText(index, it) }
    }

    private fun text(index: Int, line: ClickableHologram.Line): String =
        if (isHovered(index) && line.hoverText == null) "§7» §r${CC.translate(line.text)}§7 «" else displayText(index, line)

    companion object {
        const val NAME_CENTER = 0.1
    }
}
