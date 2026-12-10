package me.jordanfails.unify.packet

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes
import com.github.retrooper.packetevents.protocol.player.GameMode
import com.github.retrooper.packetevents.protocol.player.TextureProperty
import com.github.retrooper.packetevents.protocol.player.UserProfile
import com.github.retrooper.packetevents.util.Vector3d
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfo
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnPlayer
import me.jordanfails.unify.npc.NPCSkin
import org.bukkit.Location
import org.bukkit.entity.Player
import java.util.EnumSet
import java.util.UUID

internal object PlayerActorPackets {
    private val skinPartsIndex by lazy {
        when {
            Packets.version.protocolVersion >= 773 -> 16 // 1.21.9
            Packets.atLeast(ServerVersion.V_1_17) -> 17
            Packets.atLeast(ServerVersion.V_1_15) -> 16
            Packets.atLeast(ServerVersion.V_1_14) -> 15
            Packets.atLeast(ServerVersion.V_1_10) -> 13
            Packets.atLeast(ServerVersion.V_1_9) -> 12
            else -> 10
        }
    }

    val needsTabRemoval: Boolean get() = !Packets.atLeast(ServerVersion.V_1_19_3)

    fun skinLayers(): EntityData<*> = EntityData(skinPartsIndex, EntityDataTypes.BYTE, 0x7F.toByte())

    fun addProfile(viewer: Player, uuid: UUID, name: String, skin: NPCSkin?) {
        val profile = UserProfile(uuid, name)
        val texture = when (skin?.sourceType) {
            null -> null
            NPCSkin.SourceType.VIEWER -> PacketEvents.getAPI().playerManager.getUser(viewer)
                ?.profile?.textureProperties?.firstOrNull { it.name.equals("textures", ignoreCase = true) }
            else -> TextureProperty("textures", skin.value, skin.signature)
        }
        texture?.let { profile.textureProperties = listOf(it) }
        if (needsTabRemoval) {
            legacyInfo(viewer, WrapperPlayServerPlayerInfo.Action.ADD_PLAYER, profile, GameMode.SURVIVAL)
        } else {
            val actions = EnumSet.of(WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER, WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LISTED)
            val info = WrapperPlayServerPlayerInfoUpdate.PlayerInfo(profile).apply { isListed = false }
            Packets.send(viewer, WrapperPlayServerPlayerInfoUpdate(actions, info))
        }
    }

    fun spawn(viewer: Player, id: Int, uuid: UUID, location: Location, metadata: List<EntityData<*>>) {
        if (Packets.atLeast(ServerVersion.V_1_20_2)) {
            Packets.spawnLiving(viewer, id, uuid, EntityTypes.PLAYER,
                location.x, location.y, location.z, location.yaw, location.pitch, metadata)
        } else {
            val position = Vector3d(location.x, location.y, location.z)
            Packets.send(viewer, WrapperPlayServerSpawnPlayer(id, uuid, position, location.yaw, location.pitch, metadata))
            if (metadata.isNotEmpty() && Packets.atLeast(ServerVersion.V_1_15)) {
                Packets.send(viewer, WrapperPlayServerEntityMetadata(id, metadata))
            }
        }
    }

    fun removeProfile(viewer: Player, uuid: UUID, name: String) {
        if (needsTabRemoval) {
            legacyInfo(viewer, WrapperPlayServerPlayerInfo.Action.REMOVE_PLAYER, UserProfile(uuid, name), null)
        } else {
            Packets.send(viewer, WrapperPlayServerPlayerInfoRemove(uuid))
        }
    }

    // Built reflectively because legacy Spigot can load separate Adventure copies for each plugin.
    private val legacyDataConstructor by lazy {
        WrapperPlayServerPlayerInfo.PlayerData::class.java.constructors.first { it.parameterCount == 4 }
    }

    private fun legacyInfo(viewer: Player, action: WrapperPlayServerPlayerInfo.Action, profile: UserProfile, gameMode: GameMode?) {
        val data = legacyDataConstructor.newInstance(null, profile, gameMode, 0) as WrapperPlayServerPlayerInfo.PlayerData
        Packets.send(viewer, WrapperPlayServerPlayerInfo(action, listOf(data)))
    }
}
