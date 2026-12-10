package me.jordanfails.unify.visual.entity

import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.protocol.entity.type.EntityType as PacketEntityType
import com.github.retrooper.packetevents.util.Quaternion4f
import com.github.retrooper.packetevents.util.Vector3f
import io.github.retrooper.packetevents.util.SpigotConversionUtil
import me.jordanfails.unify.packet.Packets
import me.jordanfails.unify.utils.CC
import me.jordanfails.unify.visual.VisualScene
import org.bukkit.Location
import org.bukkit.entity.EntityType
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector

/** Client-side text or item display, supported on Minecraft 1.19.4 and later. */
class VisualDisplay internal constructor(
    scene: VisualScene,
    type: EntityType,
    packetType: PacketEntityType,
    location: Location,
) : VisualEntity(scene, type, packetType, location) {

    enum class Billboard { FIXED, VERTICAL, HORIZONTAL, CENTER }

    enum class ItemContext {
        NONE, THIRD_PERSON_LEFT_HAND, THIRD_PERSON_RIGHT_HAND, FIRST_PERSON_LEFT_HAND,
        FIRST_PERSON_RIGHT_HAND, HEAD, GUI, GROUND, FIXED
    }

    // 1.20.2 inserted position/rotation interpolation at slot 10.
    private val hasTeleportDuration = Packets.atLeast(ServerVersion.V_1_20_2)
    private fun index(modern: Int): Int = if (hasTeleportDuration) modern else modern - 1
    private var transformDuration = 0

    @Suppress("DEPRECATION") // JSON goes across the PacketEvents API without sharing Adventure classes.
    fun displayText(text: String) {
        require(type.name == "TEXT_DISPLAY") { "This actor must be a text display" }
        updateMetadata(listOf(EntityData(index(23), EntityDataTypes.COMPONENT, Packets.json(CC.translate(text)))))
    }

    fun textOpacity(alpha: Int) {
        require(type.name == "TEXT_DISPLAY") { "This actor must be a text display" }
        updateMetadata(listOf(EntityData(index(26), EntityDataTypes.BYTE, alpha.coerceIn(0, 255).toByte())))
    }

    fun displayItem(item: ItemStack) {
        require(type.name == "ITEM_DISPLAY") { "This actor must be an item display" }
        updateMetadata(listOf(EntityData(index(23), EntityDataTypes.ITEMSTACK, SpigotConversionUtil.fromBukkitItemStack(item))))
    }

    fun displayScale(scale: Float) = displayScale(scale, scale, scale)

    fun displayScale(x: Float, y: Float, z: Float) {
        transform(EntityData(index(12), EntityDataTypes.VECTOR3F, Vector3f(x, y, z)))
    }

    fun displayRotation(x: Float, y: Float, z: Float, w: Float) {
        transform(EntityData(index(13), EntityDataTypes.QUATERNION, Quaternion4f(x, y, z, w)))
    }

    fun displayTranslation(translation: Vector) {
        val offset = Vector3f(translation.x.toFloat(), translation.y.toFloat(), translation.z.toFloat())
        transform(EntityData(index(11), EntityDataTypes.VECTOR3F, offset))
    }

    fun displayBillboard(billboard: Billboard) {
        updateMetadata(listOf(EntityData(index(15), EntityDataTypes.BYTE, billboard.ordinal.toByte())))
    }

    /** Position interpolation is available from 1.20.2. A duration of zero snaps to position. */
    fun teleportDuration(ticks: Int) {
        require(ticks in 0..59) { "Teleport duration must be between 0 and 59 ticks" }
        if (hasTeleportDuration) updateMetadata(listOf(EntityData(10, EntityDataTypes.INT, ticks)))
    }

    /** Sets the interpolation duration for subsequent translation, scale, and rotation updates. */
    fun transformDuration(ticks: Int) {
        require(ticks >= 0) { "Transform duration cannot be negative" }
        updateMetadata(listOf(EntityData(9, EntityDataTypes.INT, ticks)))
        transformDuration = ticks
    }

    internal fun styleText() {
        updateMetadata(listOf(
            EntityData(index(25), EntityDataTypes.INT, 0),
            EntityData(index(27), EntityDataTypes.BYTE, 1.toByte()), // Shadow
        ))
    }

    internal fun itemContext(context: ItemContext) {
        updateMetadata(listOf(EntityData(index(24), EntityDataTypes.BYTE, context.ordinal.toByte())))
    }

    private fun transform(value: EntityData<*>) {
        val values = if (transformDuration > 0) listOf(EntityData(8, EntityDataTypes.INT, 0), value) else listOf(value)
        updateMetadata(values)
    }
}
