package me.jordanfails.unify.npc.trait

import me.jordanfails.unify.hologram.HologramLine
import me.jordanfails.unify.hologram.UnifyHologram
import me.jordanfails.unify.npc.NpcRenderer
import me.jordanfails.unify.npc.UnifyNPC
import org.bukkit.Location
import org.bukkit.entity.Player

/**
 * A hologram that floats with an NPC: shown to exactly the players who see its body, with
 * `{player}` filled in per viewer. [lines] is read on every refresh, so callers just refresh it.
 */
internal fun npcHologram(npc: UnifyNPC, anchor: Location, lines: () -> List<String>): UnifyHologram =
    UnifyHologram(anchor).apply {
        // The body decides who sees it; this only has to not cut viewers off first.
        viewDistance = 136.0
        setContentProvider { player: Player ->
            lines().map { HologramLine.Text(it.replace("{player}", player.name, ignoreCase = true)) }
        }
        NpcRenderer.viewers(npc).forEach(::addViewer)
    }
