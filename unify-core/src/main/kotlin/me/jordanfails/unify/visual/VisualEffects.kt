package me.jordanfails.unify.visual

import com.github.retrooper.packetevents.manager.server.ServerVersion
import me.jordanfails.unify.Beta
import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.module.UnifyModule
import me.jordanfails.unify.packet.Packets
import me.jordanfails.unify.utils.checkMainThread
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRespawnEvent
import org.bukkit.event.server.PluginDisableEvent
import org.bukkit.plugin.Plugin

/**
 * Creates client-side animations owned by a plugin. Requires PacketEvents and `modules.visuals`.
 * Create and update scenes on the server thread.
 *
 * ```kotlin
 * if (VisualEffects.supportsDisplays) {
 *     val scene = VisualEffects.scene(plugin, player)
 *     val start = scene.offset()
 *     val title = scene.text(start, "&aReady")
 *     scene.timeline {
 *         tween(0, 20, Easing.OUT_QUAD) { progress ->
 *             title.teleport(start.clone().add(0.0, progress, 0.0))
 *         }
 *         at(30) { scene.sound("entity.player.levelup") }
 *     }.play()
 * }
 * ```
 */
@Beta
object VisualEffects : Listener {
    private val scenes = linkedSetOf<VisualScene>()

    val isEnabled: Boolean get() = UnifyModule.VISUALS.isEnabled
    val supportsDisplays: Boolean get() = isEnabled && Packets.atLeast(ServerVersion.V_1_19_4)

    internal fun enable(core: UnifyCore) {
        core.server.pluginManager.registerEvents(this, core)
    }

    internal fun disable() {
        scenes.toList().forEach(VisualScene::close)
    }

    @JvmStatic
    @JvmOverloads
    fun scene(owner: Plugin, viewers: Collection<Player>, anchor: Player? = null): VisualScene {
        checkMainThread()
        UnifyModule.VISUALS.require()
        check(owner.isEnabled) { "The owning plugin must be enabled" }
        val origin = anchor ?: viewers.firstOrNull() ?: error("A visual scene needs an anchor")
        require(viewers.isNotEmpty() && viewers.all { it.isOnline && it.world == origin.world }) {
            "A visual scene needs at least one online viewer in the anchor's world"
        }
        return VisualScene(owner, viewers, origin.eyeLocation) { scenes.remove(it) }.also { scenes += it }
    }

    fun scene(owner: Plugin, vararg viewers: Player, anchor: Player? = null): VisualScene =
        scene(owner, viewers.asList(), anchor)

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) = detach(event.player)

    @EventHandler
    fun onWorldChange(event: PlayerChangedWorldEvent) = detach(event.player)

    @EventHandler
    fun onRespawn(event: PlayerRespawnEvent) = detach(event.player)

    @EventHandler
    fun onPluginDisable(event: PluginDisableEvent) {
        scenes.filter { it.owner === event.plugin }.forEach(VisualScene::close)
    }

    private fun detach(player: Player) {
        scenes.toList().forEach { it.removeViewer(player) }
    }
}
