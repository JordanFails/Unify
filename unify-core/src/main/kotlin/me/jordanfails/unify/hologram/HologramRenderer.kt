package me.jordanfails.unify.hologram

import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes
import com.github.retrooper.packetevents.protocol.player.Equipment
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot
import com.github.retrooper.packetevents.util.Vector3d
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport
import io.github.retrooper.packetevents.util.SpigotConversionUtil
import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.packet.Packets
import me.jordanfails.unify.utils.CC
import org.bukkit.entity.Player
import java.util.UUID
import kotlin.math.sin

/**
 * Draws holograms with PacketEvents, the same way on every server version.
 *
 * Every line is a small, invisible marker armor stand that only exists on the viewer's client:
 * text lines use its name, item lines wear the item on its head.
 */
internal object HologramRenderer {

    private const val TEXT_SPACING = 0.25
    private const val ITEM_SPACING = 0.4
    // A small stand's head sits about this far above its feet, so item lines drop by it to line up.
    private const val ITEM_HEAD_OFFSET = 0.6

    private class Rendered(val entityId: Int, val line: HologramLine, val x: Double, val y: Double, val z: Double) {
        val animatedText: String? = (line as? HologramLine.Text)?.text?.takeIf(AnimatedText::isAnimated)
        // The text (before colour codes) the client currently shows, so frames are only sent when they change.
        var shown: String? = null
    }

    /** viewer -> hologram -> the client-side entities we spawned for it. */
    private val rendered = HashMap<UUID, HashMap<UUID, List<Rendered>>>()
    private var tick = 0L

    fun show(player: Player, hologram: UnifyHologram) {
        hide(player, hologram)
        val loc = hologram.location
        val entities = layout(hologram, hologram.getLines(player)).map { (line, y) ->
            Rendered(Packets.nextEntityId(), line, loc.x, y, loc.z).also { spawn(player, it) }
        }
        rendered.getOrPut(player.uniqueId, ::HashMap)[hologram.uuid] = entities
    }

    fun hide(player: Player, hologram: UnifyHologram) {
        val entities = rendered[player.uniqueId]?.remove(hologram.uuid) ?: return
        if (entities.isNotEmpty()) Packets.send(player, WrapperPlayServerDestroyEntities(*entities.map { it.entityId }.toIntArray()))
    }

    /** Updates lines in place so the hologram doesn't blink; respawns only when the line layout changes. */
    fun update(player: Player, hologram: UnifyHologram) {
        val current = rendered[player.uniqueId]?.get(hologram.uuid)
        val lines = hologram.getLines(player)
        if (current == null || current.size != lines.size || current.zip(lines).any { (r, l) -> r.line::class != l::class }) {
            show(player, hologram)
            return
        }
        val loc = hologram.location
        val updated = layout(hologram, lines).mapIndexed { i, (line, y) ->
            val old = current[i]
            val now = Rendered(old.entityId, line, loc.x, y, loc.z).also { it.shown = old.shown }
            if (old.line != line) sendLineData(player, now)
            if (old.x != now.x || old.y != now.y || old.z != now.z) {
                Packets.send(player, WrapperPlayServerEntityTeleport(now.entityId, Vector3d(now.x, now.y, now.z), 0f, 0f, false))
            }
            now
        }
        rendered.getOrPut(player.uniqueId, ::HashMap)[hologram.uuid] = updated
    }

    fun forget(player: Player) {
        rendered.remove(player.uniqueId)
    }

    /** Spins and bobs item lines and steps animated text. Called every tick by [HologramViews]. */
    fun animate() {
        tick++
        for ((viewerId, holograms) in rendered) {
            val player = UnifyCore.instance.server.getPlayer(viewerId) ?: continue
            for (entity in holograms.values.flatten()) {
                if (entity.animatedText != null) {
                    if (AnimatedText.frame(entity.animatedText, tick) != entity.shown) sendLineData(player, entity)
                    continue
                }
                val item = entity.line as? HologramLine.Item ?: continue
                if (!item.spin) continue
                val t = tick + (entity.entityId and 0xFF)
                val yaw = ((t * 10L) % 360L).toFloat()
                val y = entity.y + sin(t / 10.0) * 0.08
                Packets.send(player, WrapperPlayServerEntityTeleport(entity.entityId, Vector3d(entity.x, y, entity.z), yaw, 0f, false))
            }
        }
    }

    private fun layout(hologram: UnifyHologram, lines: List<HologramLine>): List<Pair<HologramLine, Double>> {
        var y = hologram.location.y
        return lines.map { line ->
            when (line) {
                is HologramLine.Text -> (line to y).also { y -= TEXT_SPACING }
                is HologramLine.Item -> (line to y - ITEM_HEAD_OFFSET).also { y -= ITEM_SPACING }
            }
        }
    }

    private fun spawn(player: Player, entity: Rendered) {
        Packets.spawnLiving(player, entity.entityId, UUID.randomUUID(), EntityTypes.ARMOR_STAND,
            entity.x, entity.y, entity.z, 0f, 0f, lineData(entity))
        sendEquipment(player, entity)
    }

    private fun sendLineData(player: Player, entity: Rendered) {
        Packets.send(player, WrapperPlayServerEntityMetadata(entity.entityId, lineData(entity)))
        sendEquipment(player, entity)
    }

    private fun sendEquipment(player: Player, entity: Rendered) {
        val item = entity.line as? HologramLine.Item ?: return
        val equipment = Equipment(EquipmentSlot.HELMET, SpigotConversionUtil.fromBukkitItemStack(item.itemStack))
        Packets.send(player, WrapperPlayServerEntityEquipment(entity.entityId, listOf(equipment)))
    }

    private fun lineData(entity: Rendered): List<EntityData<*>> {
        val text = (entity.line as? HologramLine.Text)?.text?.let { AnimatedText.frame(it, tick) }
        entity.shown = text
        return textLineData(text?.let(CC::translate))
    }

    /** An invisible small marker armor stand showing [legacyText] (already colour-translated). */
    internal fun textLineData(legacyText: String?): List<EntityData<*>> =
        listOf(Packets.flags(INVISIBLE)) +
            Packets.customName(legacyText) +
            Packets.noGravity() +
            Packets.armorStandMarker(small = true)

    private const val INVISIBLE = 0x20
}
