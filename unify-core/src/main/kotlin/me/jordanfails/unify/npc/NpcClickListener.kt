package me.jordanfails.unify.npc

import com.github.retrooper.packetevents.event.PacketListenerAbstract
import com.github.retrooper.packetevents.event.PacketListenerPriority
import com.github.retrooper.packetevents.event.PacketReceiveEvent
import com.github.retrooper.packetevents.protocol.packettype.PacketType
import com.github.retrooper.packetevents.protocol.player.InteractionHand
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity
import me.jordanfails.unify.UnifyCore
import org.bukkit.Bukkit
import org.bukkit.entity.Player

/**
 * NPC bodies only exist on clients, so clicks on them never become Bukkit events. This reads the
 * interact packets instead and hands them to the NPC on the main thread.
 */
internal object NpcClickListener : PacketListenerAbstract(PacketListenerPriority.NORMAL) {

    override fun onPacketReceive(event: PacketReceiveEvent) {
        if (event.packetType != PacketType.Play.Client.INTERACT_ENTITY) return
        val player = event.getPlayer<Any>() as? Player ?: return
        val packet = WrapperPlayClientInteractEntity(event)
        val entityId = packet.entityId
        val attack = packet.action == WrapperPlayClientInteractEntity.InteractAction.ATTACK
        // Right clicks arrive once per hand; only the main hand counts.
        if (!attack && packet.hand != InteractionHand.MAIN_HAND) return

        Bukkit.getScheduler().runTask(UnifyCore.instance, Runnable {
            val npc = NpcRenderer.byEntityId(entityId) ?: return@Runnable
            if (attack) npc.handleLeftClick(player) else npc.handleRightClick(player)
        })
    }
}
