package me.jordanfails.unify.npc.trait

import me.jordanfails.unify.npc.NPCRegistry
import org.bukkit.configuration.ConfigurationSection

/**
 * Kept so NPCs saved with it still load. Bodies are drawn client-side now, so they can't be
 * harmed or pushed whatever this says; left clicks still reach [Trait.onLeftClick].
 */
class ProtectedTrait : Trait("protected") {

    var isProtected: Boolean = true
        private set

    fun setProtected(value: Boolean) {
        isProtected = value
        NPCRegistry.save()
    }

    override fun save(section: ConfigurationSection) {
        section.set("protected", isProtected)
    }

    override fun load(section: ConfigurationSection) {
        isProtected = if (section.contains("protected")) section.getBoolean("protected") else true
    }
}
