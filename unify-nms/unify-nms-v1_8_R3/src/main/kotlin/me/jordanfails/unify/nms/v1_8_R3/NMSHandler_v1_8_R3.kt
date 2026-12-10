package me.jordanfails.unify.nms.v1_8_R3

import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.bossbar.UnifyBossBar
import me.jordanfails.unify.exception.InvalidOutputException
import me.jordanfails.unify.hologram.HologramLine
import me.jordanfails.unify.hologram.UnifyHologram
import me.jordanfails.unify.menu.anvil.AnvilHandle
import me.jordanfails.unify.nms.NMSHandler
import me.jordanfails.unify.nms.ServerVersion
import me.jordanfails.unify.utils.CC
import net.minecraft.server.v1_8_R3.*
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.craftbukkit.v1_8_R3.CraftWorld
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftPlayer
import org.bukkit.craftbukkit.v1_8_R3.event.CraftEventFactory
import org.bukkit.craftbukkit.v1_8_R3.inventory.CraftInventory
import org.bukkit.craftbukkit.v1_8_R3.inventory.CraftItemStack
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryType
import org.bukkit.craftbukkit.v1_8_R3.inventory.CraftContainer
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.SkullMeta
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID
import kotlin.math.sin

@Suppress("unused")
class NMSHandler_v1_8_R3 : NMSHandler {

    override fun sendTitle(player: Player, title: String, subtitle: String?, fadeIn: Int, stay: Int, fadeOut: Int) {
        val connection = (player as CraftPlayer).handle.playerConnection

        // Create NMS Title components
        val titleJSON = ChatComponentText(title)
        var subtitleJson: ChatComponentText? = null
        if(subtitle != null) {
            subtitleJson = ChatComponentText(subtitle)
        }
        connection.sendPacket(PacketPlayOutTitle(PacketPlayOutTitle.EnumTitleAction.TITLE, titleJSON))
        if(subtitleJson != null) {
            connection.sendPacket(PacketPlayOutTitle(PacketPlayOutTitle.EnumTitleAction.SUBTITLE, subtitleJson))
        }
        connection.sendPacket(PacketPlayOutTitle(fadeIn, stay, fadeOut))
    }

    override fun getServerVersion(): ServerVersion {
        return ServerVersion.v1_8_R3
    }

    override fun getPing(player: Player): Int {
        val connection = (player as CraftPlayer).handle.playerConnection
        if(connection.player.ping <= 0) {
            throw InvalidOutputException("${player.name}'s connection is unstable.")
        }else {
            return connection.player.ping
        }
    }

    override fun getTPS(): DoubleArray {
        return MinecraftServer.getServer().recentTps
    }

    override fun setItemDurability(item: ItemStack, durability: Int) {
        item.durability = durability.toShort()
    }

    override fun setItemData(item: ItemStack, data: Short) {
        // Same field in 1.8
        item.durability = data
    }

    override fun setItemUnbreakable(item: ItemStack, unbreakable: Boolean) {
        val meta = item.itemMeta ?: return
        try {
            val spigotMeta = meta.spigot()
            val method = spigotMeta::class.java.getMethod("setUnbreakable", Boolean::class.javaPrimitiveType)
            method.invoke(spigotMeta, unbreakable)
            item.itemMeta = meta
        } catch (_: Throwable) { }
    }

    override fun applySkullOwner(item: ItemStack, ownerUuid: UUID?, ownerName: String?): Boolean {
        val meta = item.itemMeta as? SkullMeta ?: return false
        val resolvedName = ownerName?.takeIf { it.isNotBlank() }
            ?: ownerUuid?.let { Bukkit.getOfflinePlayer(it).name }?.takeIf { it.isNotBlank() }
            ?: return false
        return try {
            meta.setOwner(resolvedName)
            item.itemMeta = meta
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun applySkullTexture(item: ItemStack, base64Texture: String): Boolean {
        val meta = item.itemMeta as? SkullMeta ?: return false
        return try {
            val profile = GameProfile(UUID.randomUUID(), "custom")
            profile.properties.removeAll("textures")
            profile.properties.put("textures", Property("textures", base64Texture))
            val field = meta.javaClass.getDeclaredField("profile")
            field.isAccessible = true
            field.set(meta, profile)
            item.itemMeta = meta
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun openMenuInventory(player: Player, inventory: Inventory, title: String) {
        if (inventory.type != InventoryType.CHEST) {
            player.openInventory(inventory)
            return
        }
        val craft = player as CraftPlayer
        val handle = craft.handle
        val windowId = handle.nextContainerCounter()
        val container = ContainerChest(handle.inventory, (inventory as CraftInventory).inventory, handle)
        container.windowId = windowId
        handle.activeContainer = container

        // Titles longer than 32 chars crash old clients
        val safeTitle = ChatComponentText(title.take(32))
        val packet = PacketPlayOutOpenWindow(windowId, "minecraft:container", safeTitle, inventory.size)
        handle.playerConnection.sendPacket(packet)
        handle.updateInventory(container)
    }

    override fun updateMenuTitle(player: Player, title: String) {
        val craft = player as CraftPlayer
        val handle = craft.handle
        val container = handle.activeContainer
        val top = player.openInventory.topInventory
        val windowType = if (top.type == InventoryType.DROPPER) {
            "minecraft:dropper"
        } else {
            CraftContainer.getNotchInventoryType(top.type)
        }
        val safeTitle = ChatComponentText(title.take(32))
        val packet = PacketPlayOutOpenWindow(
            container.windowId,
            windowType,
            safeTitle,
            top.size
        )
        handle.playerConnection.sendPacket(packet)
        handle.updateInventory(container)
    }

    override fun refreshMenuInventory(player: Player) {
        val craft = player as CraftPlayer
        val handle = craft.handle
        handle.updateInventory(handle.activeContainer)
    }

    override fun isCustomInventory(inventory: Inventory): Boolean {
        return try {
            val craft = inventory as? CraftInventory ?: return false
            val nmsInv: IInventory = craft.inventory
            // any inventory that is not tied to a tile entity (like TileEntityChest)
            // or a player container is "custom"
            val packageName = nmsInv.javaClass.name
            !packageName.contains("TileEntity") && !packageName.contains("PlayerInventory")
        } catch (_: Throwable) {
            false
        }
    }

    override fun openAnvil(player: Player, title: String): AnvilHandle {
        val entityPlayer = (player as CraftPlayer).handle
        CraftEventFactory.handleInventoryCloseEvent(entityPlayer)
        entityPlayer.p() // doCloseContainer

        val windowId = entityPlayer.nextContainerCounter()
        val container = AnvilContainerHandle(player, windowId)

        entityPlayer.playerConnection.sendPacket(
            PacketPlayOutOpenWindow(
                windowId,
                "minecraft:anvil",
                ChatMessage(Blocks.ANVIL.a() + ".name"),
            )
        )
        entityPlayer.activeContainer = container
        container.addSlotListener(entityPlayer)
        return container
    }

    override fun supportsAnvilTitle(): Boolean = false

    private class AnvilContainerHandle(
        private val bukkitPlayer: Player,
        private val windowIdValue: Int,
    ) : ContainerAnvil(
        (bukkitPlayer as CraftPlayer).handle.inventory,
        (bukkitPlayer as CraftPlayer).handle.world,
        BlockPosition(0, 0, 0),
        (bukkitPlayer as CraftPlayer).handle,
    ), AnvilHandle {

        init {
            windowId = windowIdValue
        }

        override val inventory: Inventory
            get() = bukkitView.topInventory

        override val containerId: Int
            get() = windowIdValue

        override fun e() {
            val output = getSlot(2)
            if (!output.hasItem()) {
                val input = getSlot(0)
                if (input.hasItem()) {
                    val stack = input.item
                    if (stack != null) {
                        output.set(stack.cloneItemStack())
                    }
                }
            }
            a = 0 // cost
            b()
        }

        override fun a(human: EntityHuman): Boolean = true

        override fun b(entityhuman: EntityHuman) {
        }

        override fun getRenameText(): String = ""

        override fun setRenameText(text: String) {
            val item = inventory.getItem(0) ?: return
            val meta = item.itemMeta ?: return
            meta.displayName = text
            item.itemMeta = meta
            inventory.setItem(0, item)
        }

        override fun close(sendClosePacket: Boolean) {
            val entityPlayer = (bukkitPlayer as CraftPlayer).handle
            if (sendClosePacket) {
                CraftEventFactory.handleInventoryCloseEvent(entityPlayer)
                entityPlayer.p()
                entityPlayer.activeContainer = entityPlayer.defaultContainer
                entityPlayer.playerConnection.sendPacket(PacketPlayOutCloseWindow(windowIdValue))
            } else if (entityPlayer.activeContainer === this) {
                entityPlayer.activeContainer = entityPlayer.defaultContainer
            }
        }

        override fun updateTitle(title: String, preserveRenameText: Boolean) {
        }
    }

    private fun getTeamName(target: Player): String {
        return "nt_${target.name.take(12)}"
    }

    override fun sendHideNametagPacket(viewer: Player, target: Player) {
        sendNametagPacket(viewer, target, "never", 0)
    }

    override fun sendShowNametagPacket(viewer: Player, target: Player) {
        sendNametagPacket(viewer, target, "always", 0)
    }

    override fun sendRemoveNametagTeamPacket(viewer: Player, target: Player) {
        sendRemoveTeamPacket(viewer, getTeamName(target))
    }

    override fun sendRemoveTeamPacket(viewer: Player, teamName: String) {
        val packet = PacketPlayOutScoreboardTeam()
        setField(packet, "a", teamName.take(16)) // team name
        setField(packet, "h", 1) // mode: 1 = remove team
        (viewer as CraftPlayer).handle.playerConnection.sendPacket(packet)
    }
    
    override fun sendNametagPacket(viewer: Player, target: Player, teamName: String, prefix: String, suffix: String) {
        val packet = PacketPlayOutScoreboardTeam()
        val safeName = teamName.take(16)
        
        setField(packet, "a", safeName) // team name
        setField(packet, "b", safeName) // display name
        setField(packet, "c", prefix.take(16)) // prefix
        setField(packet, "d", suffix.take(16)) // suffix
        setField(packet, "e", "always") // nameTagVisibility
        setField(packet, "f", 0) // color (0 = no color)
        
        @Suppress("UNCHECKED_CAST")
        val players = getField(packet, "g") as MutableCollection<String>
        players.add(target.name)
        
        setField(packet, "h", 0) // mode: 0 = create
        setField(packet, "i", 0) // friendly fire flags
        
        (viewer as CraftPlayer).handle.playerConnection.sendPacket(packet)
    }

    private fun sendNametagPacket(viewer: Player, target: Player, visibility: String, mode: Int) {
        val packet = PacketPlayOutScoreboardTeam()
        val teamName = getTeamName(target)
        
        setField(packet, "a", teamName) // team name
        setField(packet, "b", teamName) // display name
        setField(packet, "c", "") // prefix
        setField(packet, "d", "") // suffix
        setField(packet, "e", visibility) // nameTagVisibility: "always", "never", "hideForOtherTeams", "hideForOwnTeam"
        setField(packet, "f", 0) // color (0 = no color)
        
        @Suppress("UNCHECKED_CAST")
        val players = getField(packet, "g") as MutableCollection<String>
        players.add(target.name)
        
        setField(packet, "h", mode) // mode: 0 = create, 1 = remove, 2 = update, 3 = add players, 4 = remove players
        setField(packet, "i", 0) // friendly fire flags
        
        (viewer as CraftPlayer).handle.playerConnection.sendPacket(packet)
    }

    private fun setField(obj: Any, fieldName: String, value: Any) {
        try {
            val field = obj.javaClass.getDeclaredField(fieldName)
            field.isAccessible = true
            field.set(obj, value)
        } catch (_: Throwable) { }
    }

    private fun getField(obj: Any, fieldName: String): Any? {
        return try {
            val field = obj.javaClass.getDeclaredField(fieldName)
            field.isAccessible = true
            field.get(obj)
        } catch (_: Throwable) { null }
    }
    
    // 1.8 has legacy limits
    override fun getScoreboardLineLimit(): Int = 32
    override fun getTeamPrefixLimit(): Int = 16
    
    override fun sendScoreboardObjective(player: Player, name: String, title: String, mode: Int) {
        try {
            val connection = (player as CraftPlayer).handle.playerConnection
            val packet = PacketPlayOutScoreboardObjective()
            
            setField(packet, "a", name) // objective name
            setField(packet, "b", CC.translate(title)) // display name (translated)
            setField(packet, "c", IScoreboardCriteria.EnumScoreboardHealthDisplay.INTEGER) // render type
            setField(packet, "d", mode) // mode: 0=CREATE, 1=REMOVE, 2=UPDATE
            
            connection.sendPacket(packet)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun sendScoreboardDisplaySlot(player: Player, objectiveName: String, slot: Int) {
        try {
            val connection = (player as CraftPlayer).handle.playerConnection
            val packet = PacketPlayOutScoreboardDisplayObjective()
            
            setField(packet, "a", slot) // position
            setField(packet, "b", objectiveName) // objective name
            
            connection.sendPacket(packet)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun sendScoreboardScore(player: Player, objectiveName: String, entry: String, score: Int, mode: Int) {
        try {
            val connection = (player as CraftPlayer).handle.playerConnection
            val packet = PacketPlayOutScoreboardScore()
            
            setField(packet, "a", entry) // entry name
            setField(packet, "b", objectiveName) // objective name
            setField(packet, "c", score) // score value
            setField(packet, "d", if (mode == 0) PacketPlayOutScoreboardScore.EnumScoreboardAction.CHANGE else PacketPlayOutScoreboardScore.EnumScoreboardAction.REMOVE)
            
            connection.sendPacket(packet)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun sendScoreboardSidebarTeamLine(
        player: Player,
        teamName: String,
        scoreboardEntry: String,
        prefix: String,
        suffix: String,
        create: Boolean,
    ) {
        try {
            val connection = (player as CraftPlayer).handle.playerConnection
            val packet = PacketPlayOutScoreboardTeam()
            val safeTeam = teamName.take(16)
            setField(packet, "a", safeTeam)
            setField(packet, "b", "")
            setField(packet, "c", prefix.take(16))
            setField(packet, "d", suffix.take(16))
            setField(packet, "e", "always")
            setField(packet, "f", 0)
            @Suppress("UNCHECKED_CAST")
            val players = getField(packet, "g") as MutableCollection<String>
            players.clear()
            players.add(scoreboardEntry)
            setField(packet, "h", if (create) 0 else 2)
            setField(packet, "i", 0)
            connection.sendPacket(packet)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
    
    // --- BossBar Implementation for 1.8 (uses Wither entity) ---
    private val playerWitherIds = mutableMapOf<java.util.UUID, MutableMap<java.util.UUID, Int>>()
    private var entityIdCounter = 100000
    
    override fun showBossBar(player: Player, bossBar: UnifyBossBar) {
        try {
            val entityId = entityIdCounter++
            val world = (player.world as CraftWorld).handle
            val connection = (player as CraftPlayer).handle.playerConnection
            
            val wither = EntityWither(world)
            wither.d(entityId) // setId
            
            val loc = player.location.clone().add(0.0, -200.0, 0.0)
            wither.setLocation(loc.x, loc.y, loc.z, 0f, 0f)
            wither.customName = bossBar.title
            wither.health = (bossBar.progress * 300.0).toFloat().coerceIn(1f, 300f)
            wither.isInvisible = true
            
            val spawnPacket = PacketPlayOutSpawnEntityLiving(wither)
            connection.sendPacket(spawnPacket)
            
            playerWitherIds.getOrPut(player.uniqueId) { mutableMapOf() }[bossBar.uuid] = entityId
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
    
    override fun hideBossBar(player: Player, bossBar: UnifyBossBar) {
        val entityId = playerWitherIds[player.uniqueId]?.remove(bossBar.uuid) ?: return
        val destroyPacket = PacketPlayOutEntityDestroy(entityId)
        (player as CraftPlayer).handle.playerConnection.sendPacket(destroyPacket)
    }
    
    override fun updateBossBar(player: Player, bossBar: UnifyBossBar) {
        try {
            val entityId = playerWitherIds[player.uniqueId]?.get(bossBar.uuid) ?: return
            val world = (player.world as CraftWorld).handle
            val connection = (player as CraftPlayer).handle.playerConnection
            
            // Create temp wither to build metadata
            val wither = EntityWither(world)
            wither.d(entityId)
            wither.customName = bossBar.title
            wither.customNameVisible = true
            wither.health = (bossBar.progress * 300.0).toFloat().coerceIn(1f, 300f)
            
            val metaPacket = PacketPlayOutEntityMetadata(entityId, wither.dataWatcher, true)
            connection.sendPacket(metaPacket)
        } catch (e: Exception) {
            hideBossBar(player, bossBar)
            showBossBar(player, bossBar)
        }
    }
    

    
    override fun sendTabHeaderFooter(player: Player, header: String, footer: String) {
        try {
            val connection = (player as CraftPlayer).handle.playerConnection
            val headerComponent = IChatBaseComponent.ChatSerializer.a("{\"text\":\"${CC.translate(header)}\"}")
            val footerComponent = IChatBaseComponent.ChatSerializer.a("{\"text\":\"${CC.translate(footer)}\"}")
            val packet = PacketPlayOutPlayerListHeaderFooter(headerComponent)
            setField(packet, "b", footerComponent)
            connection.sendPacket(packet)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
