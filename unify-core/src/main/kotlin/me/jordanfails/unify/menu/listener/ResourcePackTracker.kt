package me.jordanfails.unify.menu.listener

import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent
import java.util.UUID

/** Who has the server's resource pack loaded. Tracked by event because 1.16 has no Player#resourcePackStatus. */
object ResourcePackTracker : Listener {
    private val loaded = mutableSetOf<UUID>()

    fun hasPack(player: Player) = player.uniqueId in loaded

    @EventHandler
    fun onStatus(event: PlayerResourcePackStatusEvent) {
        if (event.status == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED) loaded += event.player.uniqueId
        else loaded -= event.player.uniqueId
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        loaded -= event.player.uniqueId
    }
}
