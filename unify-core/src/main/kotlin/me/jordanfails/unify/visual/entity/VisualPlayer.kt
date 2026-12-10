package me.jordanfails.unify.visual.entity

import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes
import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.npc.NPCSkin
import me.jordanfails.unify.packet.PlayerActorPackets
import me.jordanfails.unify.visual.VisualScene
import org.bukkit.Location
import org.bukkit.entity.EntityType
import org.bukkit.entity.Player
import org.bukkit.scheduler.BukkitTask
import java.util.UUID

/** A packet-only player with an optional skin from Unify's NPC skin resolver. */
class VisualPlayer internal constructor(
    scene: VisualScene,
    name: String,
    val skin: NPCSkin?,
    location: Location,
) : VisualEntity(scene, EntityType.PLAYER, EntityTypes.PLAYER, location) {
    val name: String = name.replace(Regex("[^A-Za-z0-9_]"), "_").take(16).ifBlank { "Actor" }

    private val tabRemovals = mutableMapOf<UUID, BukkitTask>()

    internal override fun spawnFor(viewer: Player, data: List<EntityData<*>>) {
        PlayerActorPackets.addProfile(viewer, uniqueId, name, skin)
        PlayerActorPackets.spawn(viewer, entityId, uniqueId, location, data + PlayerActorPackets.skinLayers())
        if (PlayerActorPackets.needsTabRemoval) {
            val core = UnifyCore.instance
            tabRemovals[viewer.uniqueId] = core.server.scheduler.runTaskLater(core, Runnable {
                tabRemovals.remove(viewer.uniqueId)
                if (viewer.isOnline) PlayerActorPackets.removeProfile(viewer, uniqueId, name)
            }, 40L)
        }
    }

    internal override fun removeFrom(viewer: Player) {
        tabRemovals.remove(viewer.uniqueId)?.cancel()
        super.removeFrom(viewer)
        PlayerActorPackets.removeProfile(viewer, uniqueId, name)
    }
}
