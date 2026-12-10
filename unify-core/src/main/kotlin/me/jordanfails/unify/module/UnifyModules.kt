package me.jordanfails.unify.module

import org.bukkit.Bukkit
import org.bukkit.configuration.ConfigurationSection

/** Module choices are fixed at startup; changing them requires a server restart. */
class UnifyModules(config: ConfigurationSection) {
    private val configured = UnifyModule.entries.filter { config.getBoolean("modules.${it.key}", true) }

    /** Modules turned on in config that can't run because PacketEvents isn't installed. */
    val missingPacketEvents: List<UnifyModule> = configured.filter { it.needsPacketEvents && !packetEventsInstalled }

    private val enabled = (configured - missingPacketEvents.toSet()).toCollection(linkedSetOf())

    fun isEnabled(module: UnifyModule): Boolean = module in enabled

    internal fun ifEnabled(module: UnifyModule, action: () -> Unit) {
        if (isEnabled(module)) action()
    }

    companion object {
        val packetEventsInstalled: Boolean get() = Bukkit.getPluginManager().isPluginEnabled("packetevents")
    }
}
