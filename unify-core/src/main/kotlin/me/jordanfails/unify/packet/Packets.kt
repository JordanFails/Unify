package me.jordanfails.unify.packet

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.protocol.entity.type.EntityType
import com.github.retrooper.packetevents.util.Vector3d
import com.github.retrooper.packetevents.wrapper.PacketWrapper
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnLivingEntity
import io.github.retrooper.packetevents.util.SpigotReflectionUtil
import me.jordanfails.unify.UnifyCore
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.entity.Player
import java.util.Optional
import java.util.UUID

/**
 * Shared plumbing for Unify's client-side entities (holograms and NPCs): sending, entity ids, and
 * the metadata that moved between versions.
 */
internal object Packets {

    val version: ServerVersion by lazy { PacketEvents.getAPI().serverManager.version }

    fun atLeast(target: ServerVersion): Boolean = version.isNewerThanOrEquals(target)

    /** An id from the server's own counter, so it can never collide with a real entity. */
    fun nextEntityId(): Int = SpigotReflectionUtil.generateEntityId()

    fun send(player: Player, packet: PacketWrapper<*>) {
        runCatching { PacketEvents.getAPI().playerManager.sendPacketSilently(player, packet) }
            .onFailure { UnifyCore.instance.logger.warning("Packet to ${player.name} failed: ${it.message}") }
    }

    /** Spawns a living entity using the dedicated spawn packet before 1.19. */
    fun spawnLiving(
        player: Player, entityId: Int, uuid: UUID, type: EntityType,
        x: Double, y: Double, z: Double, yaw: Float, pitch: Float, data: List<EntityData<*>>,
    ) {
        val position = Vector3d(x, y, z)
        if (atLeast(ServerVersion.V_1_19)) {
            send(player, WrapperPlayServerSpawnEntity(entityId, Optional.of(uuid), type, position, pitch, yaw, yaw, 0, Optional.empty()))
        } else {
            send(player, WrapperPlayServerSpawnLivingEntity(entityId, uuid, type, position, yaw, pitch, yaw, Vector3d.zero(), data))
        }
        if (data.isNotEmpty() && atLeast(ServerVersion.V_1_15)) {
            send(player, WrapperPlayServerEntityMetadata(entityId, data))
        }
    }

    /** Entity flags (index 0): 0x02 sneaking, 0x20 invisible. */
    fun flags(value: Int): EntityData<*> = EntityData(0, EntityDataTypes.BYTE, value.toByte())

    /** The custom name entries (indices 2 and 3). [legacyText] is already colour-translated; null hides the name. */
    fun customName(legacyText: String?): List<EntityData<*>> {
        val show = !legacyText.isNullOrEmpty()
        val name: EntityData<*> = when {
            // The JSON form keeps Adventure types out of the call; Unify and PacketEvents may each bundle their own.
            @Suppress("DEPRECATION")
            atLeast(ServerVersion.V_1_13) -> EntityData(
                2, EntityDataTypes.OPTIONAL_COMPONENT,
                if (show) Optional.of(json.serialize(legacy.deserialize(legacyText!!))) else Optional.empty(),
            )
            else -> EntityData(2, EntityDataTypes.STRING, legacyText.orEmpty())
        }
        return listOf(name, nameVisibility(show))
    }

    fun nameVisibility(visible: Boolean): EntityData<*> =
        if (atLeast(ServerVersion.V_1_9)) EntityData(3, EntityDataTypes.BOOLEAN, visible)
        else EntityData(3, EntityDataTypes.BYTE, (if (visible) 1 else 0).toByte())

    /** No gravity (index 5) exists from 1.10. */
    fun noGravity(enabled: Boolean = true): List<EntityData<*>> =
        if (atLeast(ServerVersion.V_1_10)) listOf(EntityData(5, EntityDataTypes.BOOLEAN, enabled)) else emptyList()

    fun armorStandMarker(small: Boolean): EntityData<*> =
        EntityData(armorStandFlagsIndex, EntityDataTypes.BYTE, (if (small) 0x11 else 0x10).toByte())

    private val armorStandFlagsIndex by lazy {
        when {
            atLeast(ServerVersion.V_1_17) -> 15
            atLeast(ServerVersion.V_1_15) -> 14
            atLeast(ServerVersion.V_1_14) -> 13
            atLeast(ServerVersion.V_1_10) -> 11
            else -> 10
        }
    }

    /** [legacyText] (already colour-translated) as chat JSON, for metadata that takes a component. */
    fun json(legacyText: String): String = json.serialize(legacy.deserialize(legacyText))

    private val legacy = LegacyComponentSerializer.legacySection()
    private val json by lazy {
        if (atLeast(ServerVersion.V_1_16)) GsonComponentSerializer.gson() else GsonComponentSerializer.colorDownsamplingGson()
    }
}
