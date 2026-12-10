package me.jordanfails.unify.npc.trait

import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.hologram.UnifyHologram
import me.jordanfails.unify.module.UnifyModule
import me.jordanfails.unify.npc.NPCRegistry
import me.jordanfails.unify.npc.NpcRenderer
import me.jordanfails.unify.utils.CC
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.entity.EntityType
import org.bukkit.entity.Player

/**
 * Renders a single line of text where the NPC's nametag goes. `{player}` becomes each viewer's name.
 *
 * Mobs use their own custom name. Player bodies always hide theirs (it would show the random
 * profile name), so for them the name is a one-line hologram at nametag height. Use
 * [HologramTrait] for several lines.
 */
class NameTrait : Trait("name") {

    /** Raw text, with `&` colour codes. Null means no nameplate. */
    var displayName: String? = null
        private set

    /** Whether the nameplate renders. Kept separate from [displayName] so text survives hiding it. */
    var visible: Boolean = true
        private set

    /** [displayName] with colour codes translated. */
    val formattedName: String?
        get() = displayName?.let { CC.translate(it) }

    private var hologram: UnifyHologram? = null

    fun setDisplayName(name: String?) {
        displayName = name?.trim()?.takeIf { it.isNotEmpty() }
        apply()
        NPCRegistry.save()
    }

    fun setVisible(value: Boolean) {
        visible = value
        apply()
        NPCRegistry.save()
    }

    override fun onSpawn() = apply()

    override fun onMove() = apply()

    override fun onDespawn() = removeHologram()

    override fun onRemove() = removeHologram()

    override fun onViewerUpdate(player: Player, canSee: Boolean) {
        val current = hologram ?: return
        if (canSee) current.addViewer(player) else current.removeViewer(player)
    }

    private fun apply() {
        if (!isAttached || !npc.isSpawned()) return
        if (npc.entityType != EntityType.PLAYER) {
            removeHologram()
            NpcRenderer.updateMetadata(npc)
            return
        }

        if (displayName == null || !visible || !UnifyCore.instance.modules.isEnabled(UnifyModule.HOLOGRAMS)) {
            removeHologram()
            return
        }

        val anchor = npc.location.add(0.0, NAME_HEIGHT, 0.0)
        val existing = hologram ?: npcHologram(npc, anchor) { listOfNotNull(displayName) }.also { hologram = it }
        existing.teleport(anchor)
        existing.refresh()
    }

    private fun removeHologram() {
        hologram?.close()
        hologram = null
    }

    override fun save(section: ConfigurationSection) {
        section.set("display-name", displayName)
        section.set("visible", visible)
    }

    override fun load(section: ConfigurationSection) {
        displayName = section.getString("display-name")
        visible = if (section.contains("visible")) section.getBoolean("visible") else true
    }

    companion object {
        /** Where a player's own nametag would sit. [HologramTrait] stacks above this. */
        private const val NAME_HEIGHT = 2.1
    }
}
