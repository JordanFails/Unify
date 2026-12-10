package me.jordanfails.unify.visual

import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes
import com.github.retrooper.packetevents.util.Vector3i
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockAction
import io.github.retrooper.packetevents.util.SpigotConversionUtil
import me.jordanfails.unify.Beta
import me.jordanfails.unify.module.UnifyModule
import me.jordanfails.unify.npc.NPCSkin
import me.jordanfails.unify.packet.Packets
import me.jordanfails.unify.preview.PreviewBlock
import me.jordanfails.unify.preview.WorldPreview
import me.jordanfails.unify.preview.WorldPreviews
import me.jordanfails.unify.utils.checkMainThread
import me.jordanfails.unify.visual.animation.AnimationTimeline
import me.jordanfails.unify.visual.entity.VisualDisplay
import me.jordanfails.unify.visual.entity.VisualEntity
import me.jordanfails.unify.visual.entity.VisualPlayer
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.EntityType
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Vector
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** A client-side scene with an origin fixed to the anchor's eye position at creation. */
@Beta
class VisualScene internal constructor(
    val owner: Plugin,
    viewers: Collection<Player>,
    origin: Location,
    private val onClose: (VisualScene) -> Unit,
) : AutoCloseable {
    private val viewerIds = viewers.mapTo(linkedSetOf()) { it.uniqueId }
    private val entities = linkedSetOf<VisualEntity>()
    private val timelines = linkedSetOf<AnimationTimeline>()
    private var blocks: WorldPreview? = null
    private val eye = origin.clone()
    private val world = requireNotNull(eye.world)
    private val yaw = Math.toRadians(eye.yaw.toDouble())
    private val forward = Vector(-sin(yaw), 0.0, cos(yaw))
    private val right = forward.clone().crossProduct(Vector(0.0, 1.0, 0.0))

    var isClosed: Boolean = false
        private set

    fun origin(): Location = eye.clone()

    fun forward(): Vector = forward.clone()

    fun right(): Vector = right.clone()

    fun baseYaw(): Float = eye.yaw

    @JvmOverloads
    fun offset(
        horizontal: Double = 0.0,
        vertical: Double = 0.0,
        depth: Double = 0.0,
        distance: Double = 3.2,
        verticalBias: Double = -0.35,
    ): Location = origin()
        .add(forward().multiply(distance + depth))
        .add(0.0, vertical + verticalBias, 0.0)
        .add(right().multiply(horizontal))

    fun viewers(): List<Player> {
        checkMainThread()
        return viewerIds.mapNotNull(Bukkit::getPlayer).filter { it.isOnline && it.world == world }
    }

    /** Set [spawn] to false to configure the actor before the first packet. */
    @JvmOverloads
    fun entity(type: EntityType, location: Location, spawn: Boolean = true, objectData: Int = 0): VisualEntity {
        checkLocation(location)
        require(type != EntityType.PLAYER) { "Use player() to create a player actor" }
        val packetType = if (type.name == "FISHING_BOBBER" || type.name == "FISHING_HOOK") {
            EntityTypes.FISHING_BOBBER
        } else {
            require(type.isSpawnable) { "$type is not spawnable" }
            SpigotConversionUtil.fromBukkitEntityType(type)
        }
        requireNotNull(packetType) { "$type has no packet mapping on this server" }
        return add(VisualEntity(this, type, packetType, location, objectData), spawn)
    }

    @JvmOverloads
    fun player(name: String, location: Location, skin: NPCSkin? = null, spawn: Boolean = true): VisualPlayer {
        checkLocation(location)
        return add(VisualPlayer(this, name, skin, location), spawn)
    }

    @JvmOverloads
    fun text(location: Location, text: String, scale: Float = 1f, spawn: Boolean = true): VisualDisplay {
        checkLocation(location)
        val display = VisualDisplay(this, displayType("TEXT_DISPLAY"), EntityTypes.TEXT_DISPLAY, location)
        display.displayText(text)
        display.displayScale(scale)
        display.displayBillboard(VisualDisplay.Billboard.CENTER)
        display.styleText()
        return add(display, spawn)
    }

    @JvmOverloads
    fun item(
        location: Location,
        item: ItemStack,
        scale: Float = 1f,
        context: VisualDisplay.ItemContext = VisualDisplay.ItemContext.FIXED,
        billboard: VisualDisplay.Billboard = VisualDisplay.Billboard.FIXED,
        teleportDuration: Int = 0,
        spawn: Boolean = true,
    ): VisualDisplay {
        checkLocation(location)
        val display = VisualDisplay(this, displayType("ITEM_DISPLAY"), EntityTypes.ITEM_DISPLAY, location)
        display.displayItem(item)
        display.displayScale(scale)
        display.itemContext(context)
        display.displayBillboard(billboard)
        display.teleportDuration(teleportDuration)
        return add(display, spawn)
    }

    /** Uses the world previews module so overlapping effects restore the correct block layer. */
    @JvmOverloads
    fun block(location: Location, material: Material, legacyData: Byte = 0) {
        block(location, PreviewBlock(material, legacyData))
    }

    fun block(location: Location, block: PreviewBlock) {
        checkLocation(location)
        UnifyModule.WORLD_PREVIEWS.require()
        val preview = blocks ?: WorldPreviews.create(owner, world, blockInteractions = false).also { layer ->
            blocks = layer
            viewers().forEach(layer::addViewer)
        }
        preview.setBlock(location, block)
    }

    fun restore(location: Location) {
        checkLocation(location)
        blocks?.removeBlock(location)
    }

    /** Send a block action such as a chest lid opening to the current viewers. */
    fun blockEvent(location: Location, material: Material, action: Int, parameter: Int) {
        checkLocation(location)
        require(material.isBlock) { "A block action requires a block material" }
        val position = Vector3i(location.blockX, location.blockY, location.blockZ)
        val packet = if (Packets.atLeast(ServerVersion.V_1_13)) {
            val type = requireNotNull(StateTypes.getByName("minecraft:" + material.name.lowercase(Locale.ROOT)))
            WrapperPlayServerBlockAction(position, action, parameter, 0).apply { stateType = type }
        } else {
            @Suppress("DEPRECATION")
            WrapperPlayServerBlockAction(position, action, parameter, material.id)
        }
        viewers().forEach { Packets.send(it, packet) }
    }

    /** Plays a sound key for scene viewers. With no position, it plays at each viewer. */
    @JvmOverloads
    fun sound(key: String, volume: Float = 1f, pitch: Float = 1f, at: Location? = null) {
        checkOpen()
        at?.let(::checkLocation)
        viewers().forEach { it.playSound(at ?: it.location, key, volume, pitch) }
    }

    /**
     * Builds a timeline. Call [AnimationTimeline.play] to start it.
     * With [autoClose], completion or cancellation closes the entire scene.
     */
    @JvmOverloads
    fun timeline(autoClose: Boolean = true, build: AnimationTimeline.() -> Unit): AnimationTimeline {
        checkOpen()
        lateinit var timeline: AnimationTimeline
        timeline = AnimationTimeline(owner) {
            timelines.remove(timeline)
            if (autoClose) close()
        }
        timelines += timeline
        try {
            timeline.build()
        } catch (error: Exception) {
            timeline.cancel()
            throw error
        } catch (error: LinkageError) {
            timeline.cancel()
            throw error
        }
        return timeline
    }

    /** Removes a viewer and closes the scene when the last viewer leaves. */
    fun removeViewer(viewer: Player) {
        checkMainThread()
        if (!viewerIds.remove(viewer.uniqueId)) return
        if (viewer.isOnline) entities.filter(VisualEntity::isSpawned).forEach { it.removeFrom(viewer) }
        blocks?.takeUnless { it.isClosed }?.removeViewer(viewer)
        if (viewerIds.isEmpty()) close()
    }

    override fun close() {
        checkMainThread()
        if (isClosed) return
        isClosed = true
        onClose(this)
        timelines.toList().forEach(AnimationTimeline::cancel)
        entities.forEach(VisualEntity::destroy)
        entities.clear()
        try {
            blocks?.close()
        } finally {
            blocks = null
            viewerIds.clear()
        }
    }

    internal fun checkOpen() {
        checkMainThread()
        check(!isClosed) { "This visual scene is closed" }
    }

    internal fun checkLocation(location: Location) {
        checkOpen()
        require(location.world == world) { "The location must be in the scene's world" }
        require(location.x.isFinite() && location.y.isFinite() && location.z.isFinite() &&
            location.yaw.isFinite() && location.pitch.isFinite()) { "The location must be finite" }
    }

    private fun displayType(name: String): EntityType {
        check(VisualEffects.supportsDisplays) { "Display actors require Minecraft 1.19.4 or later" }
        return EntityType.valueOf(name)
    }

    private fun <T : VisualEntity> add(entity: T, spawn: Boolean): T {
        if (spawn) entity.spawn()
        entities += entity
        return entity
    }
}
