package me.jordanfails.unify.npc

import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose
import com.github.retrooper.packetevents.protocol.player.Equipment
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot
import com.github.retrooper.packetevents.protocol.world.Location as PacketLocation
import com.github.retrooper.packetevents.util.Vector3d
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams
import io.github.retrooper.packetevents.util.SpigotConversionUtil
import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.npc.trait.EquipmentTrait
import me.jordanfails.unify.npc.trait.NameTrait
import me.jordanfails.unify.npc.trait.PoseTrait
import me.jordanfails.unify.npc.trait.SkinTrait
import me.jordanfails.unify.packet.Packets
import me.jordanfails.unify.packet.PlayerActorPackets
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.EntityType
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Draws NPC bodies with PacketEvents. A body only exists on the clients of players within the NPC's
 * [UnifyNPC.viewDistance] who are allowed to see it, so there's no server entity to pin, protect,
 * or lose to a chunk unload. Traits hear about every viewer that comes and goes.
 *
 * Everything about how the body looks is read from the NPC's traits when it's sent, so traits only
 * have to say what changed (see the `update*` functions).
 */
internal object NpcRenderer {

    private const val TAB_REMOVE_DELAY = 40L
    private const val LOOK_SMOOTHING = 0.45f

    private class Body(val npc: UnifyNPC, val entityId: Int, val uuid: UUID) {
        val viewers = HashSet<UUID>()
        /** viewer -> the yaw/pitch that viewer currently sees, for smooth look-at. */
        val looks = HashMap<UUID, FloatArray>()
        val profileName = "npc" + uuid.toString().replace("-", "").take(13)
        val teamName = "unpc" + Integer.toHexString(entityId)
    }

    private val bodies = HashMap<String, Body>()
    private val byEntityId = HashMap<Int, Body>()

    fun supports(type: EntityType): Boolean =
        type == EntityType.PLAYER || type.entityClass?.let { LivingEntity::class.java.isAssignableFrom(it) } == true

    fun supportsPose(pose: NPCPose): Boolean = when (pose) {
        NPCPose.STANDING, NPCPose.SNEAKING -> true
        NPCPose.SWIMMING, NPCPose.SLEEPING -> Packets.atLeast(ServerVersion.V_1_14)
        NPCPose.SITTING -> false
    }

    fun byEntityId(entityId: Int): UnifyNPC? = byEntityId[entityId]?.npc

    /** Players who can currently see [npc]'s body. */
    fun viewers(npc: UnifyNPC): List<Player> = bodies[npc.id]?.viewers?.mapNotNull(Bukkit::getPlayer).orEmpty()

    /** Creates the body and returns its UUID. Players in range see it on the next [tick]. */
    fun spawn(npc: UnifyNPC): UUID {
        despawn(npc)
        val body = Body(npc, Packets.nextEntityId(), UUID.randomUUID())
        bodies[npc.id] = body
        byEntityId[body.entityId] = body
        tick(npc)
        return body.uuid
    }

    fun despawn(npc: UnifyNPC) {
        val body = bodies.remove(npc.id) ?: return
        byEntityId.remove(body.entityId)
        body.viewers.mapNotNull(Bukkit::getPlayer).forEach { hide(it, body, notify = false) }
    }

    fun teleport(npc: UnifyNPC) {
        val body = bodies[npc.id] ?: return
        val loc = npc.location
        for (viewer in body.viewers.mapNotNull(Bukkit::getPlayer)) {
            if (viewer.world != loc.world) continue
            Packets.send(viewer, WrapperPlayServerEntityTeleport(body.entityId, PacketLocation(Vector3d(loc.x, loc.y, loc.z), loc.yaw, loc.pitch), false))
            Packets.send(viewer, WrapperPlayServerEntityHeadLook(body.entityId, loc.yaw))
            body.looks.remove(viewer.uniqueId)
        }
        tick(npc)
    }

    /** Re-sends the whole body, for changes a client can't apply in place (a new skin). */
    fun respawn(npc: UnifyNPC) {
        val body = bodies[npc.id] ?: return
        for (viewer in body.viewers.toList().mapNotNull(Bukkit::getPlayer)) {
            hide(viewer, body, notify = false)
            show(viewer, body, notify = false)
        }
    }

    fun updateMetadata(npc: UnifyNPC) = forViewers(npc) { viewer, body ->
        Packets.send(viewer, WrapperPlayServerEntityMetadata(body.entityId, metadata(npc, viewer)))
    }

    fun updateEquipment(npc: UnifyNPC) = forViewers(npc) { viewer, body -> sendEquipment(viewer, body) }

    /** Shows and hides bodies as players move in and out of range, or in and out of [UnifyNPC.canSee]. */
    fun tick() {
        bodies.values.toList().forEach { tick(it.npc) }
    }

    fun tick(npc: UnifyNPC) {
        val body = bodies[npc.id] ?: return
        val loc = npc.location
        val range = npc.viewDistance
        for (viewer in Bukkit.getOnlinePlayers()) {
            val visible = viewer.world == loc.world && viewer.location.distanceSquared(loc) <= range * range && npc.canSee(viewer)
            val shown = viewer.uniqueId in body.viewers
            if (visible && !shown) show(viewer, body) else if (!visible && shown) hide(viewer, body)
        }
    }

    /**
     * Turns the head towards each viewer within [range], each seeing it look at themselves, easing
     * there over a few ticks. Viewers out of range see it ease back to its own facing.
     */
    fun lookAtViewers(npc: UnifyNPC, range: Double) {
        val body = bodies[npc.id] ?: return
        val loc = npc.location
        val eye = loc.clone().add(0.0, eyeHeight(npc), 0.0)
        for (viewer in body.viewers.mapNotNull(Bukkit::getPlayer)) {
            var yaw = loc.yaw
            var pitch = loc.pitch
            if (range > 0 && viewer.location.distanceSquared(loc) <= range * range) {
                val to = viewer.eyeLocation
                val dx = to.x - eye.x
                val dy = to.y - eye.y
                val dz = to.z - eye.z
                yaw = Math.toDegrees(atan2(-dx, dz)).toFloat()
                pitch = Math.toDegrees(-atan2(dy, sqrt(dx * dx + dz * dz))).toFloat()
            }
            val current = body.looks.getOrPut(viewer.uniqueId) { floatArrayOf(loc.yaw, loc.pitch) }
            val nextYaw = current[0] + angleDelta(current[0], yaw) * LOOK_SMOOTHING
            val nextPitch = current[1] + angleDelta(current[1], pitch) * LOOK_SMOOTHING
            if (abs(angleDelta(current[0], nextYaw)) < 0.5f && abs(angleDelta(current[1], nextPitch)) < 0.5f) continue
            current[0] = nextYaw
            current[1] = nextPitch
            Packets.send(viewer, WrapperPlayServerEntityRotation(body.entityId, nextYaw, nextPitch, true))
            Packets.send(viewer, WrapperPlayServerEntityHeadLook(body.entityId, nextYaw))
        }
    }

    /** The viewer's client dropped every entity (world change, respawn); re-send what's in range. */
    fun resetViewer(player: Player) {
        forget(player)
        tick()
    }

    fun forget(player: Player) {
        for (body in bodies.values) {
            body.looks.remove(player.uniqueId)
            if (body.viewers.remove(player.uniqueId)) body.npc.updateViewer(player, false)
        }
    }

    fun clear() {
        bodies.values.toList().forEach { despawn(it.npc) }
    }

    // ── Sending ─────────────────────────────────────────────────────────────

    private fun show(viewer: Player, body: Body, notify: Boolean = true) {
        val npc = body.npc
        val loc = npc.location
        if (npc.entityType == EntityType.PLAYER) {
            PlayerActorPackets.addProfile(viewer, body.uuid, body.profileName, npc.getTrait(SkinTrait::class.java)?.skin)
            hideNametag(viewer, body)
            PlayerActorPackets.spawn(viewer, body.entityId, body.uuid, loc, metadata(npc, viewer))
            if (PlayerActorPackets.needsTabRemoval) {
                Bukkit.getScheduler().runTaskLater(UnifyCore.instance, Runnable {
                    if (viewer.isOnline) PlayerActorPackets.removeProfile(viewer, body.uuid, body.profileName)
                }, TAB_REMOVE_DELAY)
            }
        } else {
            val type = SpigotConversionUtil.fromBukkitEntityType(npc.entityType)
            Packets.spawnLiving(viewer, body.entityId, body.uuid, type, loc.x, loc.y, loc.z, loc.yaw, loc.pitch, metadata(npc, viewer))
        }
        Packets.send(viewer, WrapperPlayServerEntityHeadLook(body.entityId, loc.yaw))
        sendEquipment(viewer, body)
        body.viewers.add(viewer.uniqueId)
        if (notify) npc.updateViewer(viewer, true)
    }

    private fun hide(viewer: Player, body: Body, notify: Boolean = true) {
        body.viewers.remove(viewer.uniqueId)
        body.looks.remove(viewer.uniqueId)
        Packets.send(viewer, WrapperPlayServerDestroyEntities(body.entityId))
        if (body.npc.entityType == EntityType.PLAYER) {
            Packets.send(viewer, WrapperPlayServerTeams(body.teamName, WrapperPlayServerTeams.TeamMode.REMOVE, null as WrapperPlayServerTeams.ScoreBoardTeamInfo?, emptyList<String>()))
            PlayerActorPackets.removeProfile(viewer, body.uuid, body.profileName)
        }
        if (notify) body.npc.updateViewer(viewer, false)
    }

    private fun forViewers(npc: UnifyNPC, action: (Player, Body) -> Unit) {
        val body = bodies[npc.id] ?: return
        body.viewers.mapNotNull(Bukkit::getPlayer).forEach { action(it, body) }
    }

    /** Player bodies would show their profile name; a team hides it. [NameTrait] draws the real name. */
    private fun hideNametag(viewer: Player, body: Body) {
        val info = AdventureBridge.hiddenTeamInfo() ?: return
        Packets.send(viewer, WrapperPlayServerTeams(body.teamName, WrapperPlayServerTeams.TeamMode.CREATE, info, listOf(body.profileName)))
    }

    private fun metadata(npc: UnifyNPC, viewer: Player): List<EntityData<*>> {
        val pose = npc.getTrait(PoseTrait::class.java)?.pose ?: NPCPose.STANDING
        val data = mutableListOf(Packets.flags(if (pose == NPCPose.SNEAKING) 0x02 else 0))
        if (Packets.atLeast(ServerVersion.V_1_14)) {
            val entityPose = when (pose) {
                NPCPose.SNEAKING -> EntityPose.CROUCHING
                NPCPose.SWIMMING -> EntityPose.SWIMMING
                NPCPose.SLEEPING -> EntityPose.SLEEPING
                else -> EntityPose.STANDING
            }
            data += EntityData(6, EntityDataTypes.ENTITY_POSE, entityPose)
        }
        if (npc.entityType == EntityType.PLAYER) {
            data += PlayerActorPackets.skinLayers()
        } else {
            val name = npc.getTrait(NameTrait::class.java)?.takeIf { it.visible }?.formattedName
                ?.replace("{player}", viewer.name, ignoreCase = true)
            data += Packets.customName(name)
        }
        return data
    }

    private fun sendEquipment(viewer: Player, body: Body) {
        val trait = body.npc.getTrait(EquipmentTrait::class.java)
        for (slot in NPCEquipmentSlot.values()) {
            if (slot == NPCEquipmentSlot.OFF_HAND && !Packets.atLeast(ServerVersion.V_1_9)) continue
            val item = trait?.get(slot) ?: ItemStack(Material.AIR)
            // One slot per packet: older clients only read the first entry.
            Packets.send(viewer, WrapperPlayServerEntityEquipment(body.entityId, listOf(Equipment(slot.packetSlot(), SpigotConversionUtil.fromBukkitItemStack(item)))))
        }
    }

    private fun NPCEquipmentSlot.packetSlot(): EquipmentSlot = when (this) {
        NPCEquipmentSlot.HAND -> EquipmentSlot.MAIN_HAND
        NPCEquipmentSlot.OFF_HAND -> EquipmentSlot.OFF_HAND
        NPCEquipmentSlot.HELMET -> EquipmentSlot.HELMET
        NPCEquipmentSlot.CHESTPLATE -> EquipmentSlot.CHEST_PLATE
        NPCEquipmentSlot.LEGGINGS -> EquipmentSlot.LEGGINGS
        NPCEquipmentSlot.BOOTS -> EquipmentSlot.BOOTS
    }

    private fun eyeHeight(npc: UnifyNPC): Double = when (npc.getTrait(PoseTrait::class.java)?.pose) {
        NPCPose.SNEAKING -> 1.27
        NPCPose.SLEEPING, NPCPose.SWIMMING -> 0.4
        else -> 1.62
    }

    private fun angleDelta(from: Float, to: Float): Float {
        var delta = (to - from) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        return delta
    }

    /** Builds Adventure values from PacketEvents' own classloader on servers without Paper's Adventure. */
    private object AdventureBridge {
        private val teamInfo by lazy {
            runCatching {
                val loader = WrapperPlayServerTeams::class.java.classLoader
                val component = Class.forName("net.kyori.adventure.text.Component", true, loader)
                val empty = component.getMethod("empty").invoke(null)
                val white = Class.forName("net.kyori.adventure.text.format.NamedTextColor", true, loader).getField("WHITE").get(null)
                WrapperPlayServerTeams.ScoreBoardTeamInfo::class.java.constructors
                    .first { it.parameterCount == 7 && it.parameterTypes[0] == component }
                    .newInstance(
                        empty, empty, empty,
                        WrapperPlayServerTeams.NameTagVisibility.NEVER,
                        WrapperPlayServerTeams.CollisionRule.NEVER,
                        white,
                        WrapperPlayServerTeams.OptionData.NONE,
                    ) as WrapperPlayServerTeams.ScoreBoardTeamInfo
            }.onFailure {
                UnifyCore.instance.logger.warning("Could not build the NPC nametag team; player NPCs will show their profile name: ${it.message}")
            }.getOrNull()
        }

        fun hiddenTeamInfo(): WrapperPlayServerTeams.ScoreBoardTeamInfo? = teamInfo
    }
}
