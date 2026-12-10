package me.jordanfails.unify.visual.entity

import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemSwingAnimation
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose
import com.github.retrooper.packetevents.protocol.entity.type.EntityType as PacketEntityType
import com.github.retrooper.packetevents.protocol.player.Equipment
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot as PacketSlot
import com.github.retrooper.packetevents.protocol.player.InteractionHand
import com.github.retrooper.packetevents.protocol.teleport.RelativeFlag
import com.github.retrooper.packetevents.util.Vector3d
import com.github.retrooper.packetevents.wrapper.PacketWrapper
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation.EntityAnimationType
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerHurtAnimation
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSwingAnimation
import io.github.retrooper.packetevents.util.SpigotConversionUtil
import me.jordanfails.unify.packet.Packets
import me.jordanfails.unify.utils.CC
import me.jordanfails.unify.utils.checkMainThread
import me.jordanfails.unify.visual.VisualScene
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.EntityType
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector
import java.util.Optional
import java.util.UUID

/** An actor sent only to its scene's viewers. All mutations run on the server thread. */
open class VisualEntity internal constructor(
    private val scene: VisualScene,
    val type: EntityType,
    private val packetType: PacketEntityType,
    location: Location,
    private val objectData: Int = 0,
) {
    val entityId: Int = Packets.nextEntityId()
    val uniqueId: UUID = UUID.randomUUID()
    private var position = location.clone()
    val location: Location get() = position.clone()
    var isSpawned: Boolean = false
        private set

    private val metadata = linkedMapOf<Int, EntityData<*>>()
    private val equipment = linkedMapOf<PacketSlot, Equipment>()
    private val living = type.entityClass?.let(LivingEntity::class.java::isAssignableFrom) == true
    private var flags = 0

    fun spawn() {
        scene.checkOpen()
        if (isSpawned) return
        isSpawned = true
        try {
            for (viewer in scene.viewers()) {
                spawnFor(viewer, metadata.values.toList())
                if (living) Packets.send(viewer, WrapperPlayServerEntityHeadLook(entityId, position.yaw))
                sendEquipment(viewer, equipment.values.toList())
            }
        } catch (error: Exception) {
            destroy()
            throw error
        } catch (error: LinkageError) {
            destroy()
            throw error
        }
    }

    internal open fun spawnFor(viewer: Player, data: List<EntityData<*>>) {
        val loc = position
        if (living && !Packets.atLeast(ServerVersion.V_1_19)) {
            Packets.spawnLiving(viewer, entityId, uniqueId, packetType, loc.x, loc.y, loc.z, loc.yaw, loc.pitch, data)
        } else {
            Packets.send(viewer, WrapperPlayServerSpawnEntity(
                entityId, Optional.of(uniqueId), packetType, vector(loc.toVector()),
                loc.pitch, loc.yaw, loc.yaw, objectData, Optional.of(Vector3d.zero()),
            ))
            if (data.isNotEmpty()) Packets.send(viewer, WrapperPlayServerEntityMetadata(entityId, data))
        }
    }

    @JvmOverloads
    fun teleport(destination: Location, velocity: Vector? = null) {
        scene.checkLocation(destination)
        position = destination.clone()
        send(WrapperPlayServerEntityTeleport(
            entityId, vector(destination.toVector()), velocity?.let(::vector) ?: Vector3d.zero(),
            destination.yaw, destination.pitch, RelativeFlag.NONE, false,
        ))
        if (living) send(WrapperPlayServerEntityHeadLook(entityId, destination.yaw))
    }

    fun lookAt(target: Location) {
        scene.checkLocation(target)
        val direction = target.toVector().subtract(position.toVector())
        if (direction.lengthSquared() != 0.0) teleport(location.setDirection(direction))
    }

    @JvmOverloads
    fun swing(mainHand: Boolean = true) {
        scene.checkOpen()
        if (Packets.atLeast(ServerVersion.V_26_3)) {
            val hand = if (mainHand) InteractionHand.MAIN_HAND else InteractionHand.OFF_HAND
            send(WrapperPlayServerSwingAnimation(entityId, hand, ItemSwingAnimation(ItemSwingAnimation.Type.WHACK, 6)))
        } else if (mainHand || Packets.atLeast(ServerVersion.V_1_9)) {
            val animation = if (mainHand) EntityAnimationType.SWING_MAIN_ARM else EntityAnimationType.SWING_OFF_HAND
            send(WrapperPlayServerEntityAnimation(entityId, animation))
        }
    }

    @JvmOverloads
    fun hurt(direction: Float = 0f) {
        scene.checkOpen()
        if (Packets.atLeast(ServerVersion.V_1_19_4)) {
            send(WrapperPlayServerHurtAnimation(entityId, direction))
        } else {
            send(WrapperPlayServerEntityAnimation(entityId, EntityAnimationType.HURT))
        }
    }

    // Newer Bukkit releases add equipment slots beyond the six this API handles.
    @Suppress("REDUNDANT_ELSE_IN_WHEN")
    fun equipment(slot: EquipmentSlot, item: ItemStack?) {
        scene.checkOpen()
        require(living) { "Only living actors can wear equipment" }
        val packetSlot = when (slot) {
            EquipmentSlot.HAND -> PacketSlot.MAIN_HAND
            EquipmentSlot.OFF_HAND -> PacketSlot.OFF_HAND
            EquipmentSlot.FEET -> PacketSlot.BOOTS
            EquipmentSlot.LEGS -> PacketSlot.LEGGINGS
            EquipmentSlot.CHEST -> PacketSlot.CHEST_PLATE
            EquipmentSlot.HEAD -> PacketSlot.HELMET
            else -> error("Unsupported equipment slot $slot")
        }
        if (packetSlot == PacketSlot.OFF_HAND && !Packets.atLeast(ServerVersion.V_1_9)) return
        val entry = Equipment(packetSlot, SpigotConversionUtil.fromBukkitItemStack(item ?: ItemStack(Material.AIR)))
        equipment[packetSlot] = entry
        if (isSpawned) scene.viewers().forEach { sendEquipment(it, listOf(entry)) }
    }

    fun wear(source: LivingEntity) {
        val gear = source.equipment ?: return
        if (Packets.atLeast(ServerVersion.V_1_9)) {
            equipment(EquipmentSlot.HAND, gear.itemInMainHand)
            equipment(EquipmentSlot.OFF_HAND, gear.itemInOffHand)
        } else {
            @Suppress("DEPRECATION")
            equipment(EquipmentSlot.HAND, gear.itemInHand)
        }
        equipment(EquipmentSlot.HEAD, gear.helmet)
        equipment(EquipmentSlot.CHEST, gear.chestplate)
        equipment(EquipmentSlot.LEGS, gear.leggings)
        equipment(EquipmentSlot.FEET, gear.boots)
    }

    @JvmOverloads
    fun glowing(enabled: Boolean = true) {
        if (Packets.atLeast(ServerVersion.V_1_9)) setFlag(0x40, enabled)
    }

    @JvmOverloads
    fun invisible(enabled: Boolean = true) = setFlag(0x20, enabled)

    @JvmOverloads
    fun onFire(enabled: Boolean = true) = setFlag(0x01, enabled)

    @JvmOverloads
    fun sneaking(enabled: Boolean = true) {
        val pose = if (enabled) EntityPose.CROUCHING else EntityPose.STANDING
        val poseData = if (Packets.atLeast(ServerVersion.V_1_14)) listOf(EntityData(6, EntityDataTypes.ENTITY_POSE, pose)) else emptyList()
        setFlag(0x02, enabled, poseData)
    }

    @JvmOverloads
    fun customName(text: String?, visible: Boolean = true) {
        val values = Packets.customName(text?.let(CC::translate))
        if (visible || text == null) updateMetadata(values)
        else updateMetadata(listOf(values.first(), Packets.nameVisibility(false)))
    }

    @JvmOverloads
    fun armorStandDisplay(small: Boolean = false) {
        require(type == EntityType.ARMOR_STAND) { "This actor must be an armor stand" }
        setFlag(0x20, true, Packets.noGravity() + Packets.armorStandMarker(small))
    }

    fun noGravity(enabled: Boolean = true) {
        updateMetadata(Packets.noGravity(enabled))
    }

    fun destroy() {
        checkMainThread()
        if (!isSpawned) return
        isSpawned = false
        scene.viewers().forEach { removeFrom(it) }
    }

    internal open fun removeFrom(viewer: Player) {
        Packets.send(viewer, WrapperPlayServerDestroyEntities(entityId))
    }

    internal fun updateMetadata(values: List<EntityData<*>>) {
        scene.checkOpen()
        if (values.isEmpty()) return
        values.forEach { metadata[it.index] = it }
        if (isSpawned) send(WrapperPlayServerEntityMetadata(entityId, values))
    }

    private fun send(packet: PacketWrapper<*>) {
        if (isSpawned) scene.viewers().forEach { Packets.send(it, packet) }
    }

    private fun setFlag(mask: Int, enabled: Boolean, extra: List<EntityData<*>> = emptyList()) {
        scene.checkOpen()
        flags = if (enabled) flags or mask else flags and mask.inv()
        updateMetadata(listOf(Packets.flags(flags)) + extra)
    }

    private fun sendEquipment(viewer: Player, values: List<Equipment>) {
        // Before 1.16 only one equipment slot fits in a packet.
        if (Packets.atLeast(ServerVersion.V_1_16)) {
            if (values.isNotEmpty()) Packets.send(viewer, WrapperPlayServerEntityEquipment(entityId, values))
        } else {
            values.forEach { Packets.send(viewer, WrapperPlayServerEntityEquipment(entityId, listOf(it))) }
        }
    }

    private fun vector(vector: Vector) = Vector3d(vector.x, vector.y, vector.z)
}
