package me.jordanfails.unify.npc.trait

import me.jordanfails.unify.npc.NPCRegistry
import me.jordanfails.unify.npc.NpcRenderer
import org.bukkit.configuration.ConfigurationSection

/**
 * Turns the NPC's head towards players within [range].
 *
 * Every viewer sees the NPC look at themselves, and the head eases there over a few ticks rather
 * than snapping. Players further away see it ease back to its configured facing. Ticked from
 * [NPCRegistry]'s shared task, only while [enabled].
 */
class LookCloseTrait : Trait("lookclose") {

    var enabled: Boolean = true
        private set

    /** How far away a player can be and still be looked at, in blocks. */
    var range: Double = DEFAULT_RANGE
        private set

    override val isTicking: Boolean
        get() = enabled

    fun setEnabled(value: Boolean) {
        enabled = value
        // Snap back to the configured facing; nothing ticks to ease it back once disabled.
        if (!value && isAttached && npc.isSpawned()) NpcRenderer.teleport(npc)
        NPCRegistry.save()
    }

    fun setRange(value: Double) {
        range = value.coerceIn(1.0, 64.0)
        NPCRegistry.save()
    }

    override fun onTick() {
        if (npc.isSpawned()) NpcRenderer.lookAtViewers(npc, range)
    }

    override fun save(section: ConfigurationSection) {
        section.set("enabled", enabled)
        section.set("range", range)
    }

    override fun load(section: ConfigurationSection) {
        enabled = if (section.contains("enabled")) section.getBoolean("enabled") else true
        range = if (section.contains("range")) section.getDouble("range") else DEFAULT_RANGE
    }

    companion object {
        private const val DEFAULT_RANGE = 10.0
    }
}
