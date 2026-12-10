package me.jordanfails.unify.hologram

import com.github.retrooper.packetevents.event.PacketListenerAbstract
import com.github.retrooper.packetevents.event.PacketListenerPriority
import com.github.retrooper.packetevents.event.PacketReceiveEvent
import com.github.retrooper.packetevents.protocol.packettype.PacketType
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity
import me.jordanfails.unify.UnifyCore
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Every live [ClickableHologram]. Each tick works out which line each viewer is looking at; any
 * click (a swing, using an item, or hitting a click box) then runs that line's action.
 */
internal object ClickableHolograms : PacketListenerAbstract(PacketListenerPriority.NORMAL) {

    // One click can arrive as a swing and an interact.
    private const val CLICK_COOLDOWN_MS = 200L

    private val holograms = LinkedHashSet<ClickableHologram>()
    private val lastClick = HashMap<UUID, Long>()

    // Read from the network thread, so these are concurrent.
    private val activeViewers = ConcurrentHashMap.newKeySet<UUID>()
    private val ownedIds = ConcurrentHashMap.newKeySet<Int>()

    fun track(hologram: ClickableHologram) {
        holograms += hologram
    }

    fun forget(hologram: ClickableHologram) {
        holograms -= hologram
    }

    fun claim(entityId: Int) {
        ownedIds += entityId
    }

    fun release(entityId: Int) {
        ownedIds -= entityId
    }

    fun tick() {
        val viewers = HashSet<UUID>()
        for (hologram in holograms.toList()) {
            hologram.tick()
            Bukkit.getOnlinePlayers().filter(hologram::hasViewer).mapTo(viewers) { it.uniqueId }
        }
        activeViewers.retainAll(viewers)
        activeViewers.addAll(viewers)
    }

    override fun onPacketReceive(event: PacketReceiveEvent) {
        val type = event.packetType
        if (type != PacketType.Play.Client.INTERACT_ENTITY && type != PacketType.Play.Client.ANIMATION &&
            type != PacketType.Play.Client.USE_ITEM && type != PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT
        ) return
        val player = event.getPlayer<Any>() as? Player ?: return
        // Every swing on the server lands here; most players have no clickable hologram.
        if (player.uniqueId !in activeViewers) return

        if (type == PacketType.Play.Client.INTERACT_ENTITY) {
            val entityId = WrapperPlayClientInteractEntity(event).entityId
            if (entityId !in ownedIds) return
            event.isCancelled = true // the server has never heard of this entity
        }
        Bukkit.getScheduler().runTask(UnifyCore.instance, Runnable { click(player) })
    }

    private fun click(player: Player) {
        val now = System.currentTimeMillis()
        if (now - (lastClick[player.uniqueId] ?: 0L) < CLICK_COOLDOWN_MS) return
        for (hologram in holograms.toList()) {
            val clicked = runCatching { hologram.click(player) }
                .onFailure { UnifyCore.instance.logger.warning("Clickable hologram action from ${hologram.owner.name} failed: ${it.message}") }
                .getOrDefault(true)
            if (clicked) {
                lastClick[player.uniqueId] = now
                return
            }
        }
    }

    fun resetView(player: Player) = holograms.forEach { if (it.hasViewer(player)) it.resetView(player) }

    fun forget(player: Player) {
        lastClick -= player.uniqueId
        activeViewers -= player.uniqueId
        holograms.forEach { it.forget(player) }
    }

    fun closeOwnedBy(plugin: Plugin) = holograms.filter { it.owner === plugin }.forEach { it.close() }

    fun closeAll() = holograms.toList().forEach { it.close() }
}
