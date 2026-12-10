package me.jordanfails.unify.menu

import me.jordanfails.unify.utils.UnifyTags
import me.jordanfails.unify.plugin.owningPlugin
import me.jordanfails.unify.plugin.callingPlugin
import me.jordanfails.unify.menu.style.MenuStyle
import me.jordanfails.unify.menu.style.MenuStyles
import me.jordanfails.unify.menu.buttons.InteractiveSlotButton
import me.jordanfails.unify.menu.history.MenuHistory
import org.bukkit.plugin.Plugin
import me.jordanfails.unify.module.UnifyModule
import com.cryptomorin.xseries.XMaterial
import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.menu.anvil.AnvilSession
import me.jordanfails.unify.nms.LegacyColorDataType
import me.jordanfails.unify.nms.LegacyItemColor
import me.jordanfails.unify.nms.NMSHandlerFactory
import me.jordanfails.unify.nms.ServerVersion
import me.jordanfails.unify.utils.XSupport
import org.bukkit.Bukkit
import org.bukkit.ChatColor
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.scheduler.BukkitTask
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil

abstract class Menu {

    var buttons: ConcurrentHashMap<Int, Button> = ConcurrentHashMap()
    var autoUpdate: Boolean = false
    var autoUpdateInterval: Long = 10L
    @Deprecated("autoUpdate now refreshes the whole menu from getButtons, so this does nothing.")
    var updateAllButtons: Boolean = false
    var animated: Boolean = false
    var updateAfterClick: Boolean = false
    var keepBottomMechanics: Boolean = true
    var placeholder: Boolean = false
    var nonCancelling: Boolean = false
    var async: Boolean = false
    var manualClose: Boolean = true
    var closed: Boolean = false
    private var staticTitle: String
    private val autoUpdateTasks = mutableMapOf<UUID, BukkitTask>()
    private val inventories = mutableMapOf<UUID, Inventory>()
    private val closing = mutableSetOf<UUID>()

    fun ownsInventory(inventory: Inventory): Boolean = inventories.containsValue(inventory)

    internal fun beginClose(player: Player): Boolean {
        if (!closing.add(player.uniqueId)) return false
        closingPlayers.add(player.uniqueId)
        return true
    }

    internal fun finishClose(player: Player) {
        stopAutoUpdate(player.uniqueId)
        inventories.remove(player.uniqueId)
        if (closing.remove(player.uniqueId)) closingPlayers.remove(player.uniqueId)
        closed = inventories.isEmpty()
    }
    var fillBackground: Boolean = false

    private var filledMaterialOverride: Material? = null

    /** Background filler material. Unless set here, it comes from the menu's style, then gray glass. */
    var filledMaterial: Material
        get() = filledMaterialOverride ?: MenuStyles.fillMaterial(this)?.let(XSupport::resolve) ?: XSupport.resolve(DEFAULT_FILL)
        set(value) { filledMaterialOverride = value }

    /**
     * The plugin this menu belongs to, whose [me.jordanfails.unify.menu.style.UnifyMenus.style] it uses.
     * Menu classes from Unify itself (DSL menus, confirm menus, …) belong to the plugin that created them.
     */
    internal val ownerPlugin: Plugin? = owningPlugin(this)
        .let { if (it is UnifyCore) callingPlugin() ?: it else it }

    /** This menu's own style; anything set here beats the plugin's style. See [MenuStyle]. */
    val menuStyle: MenuStyle = MenuStyle()

    /** Edits [menuStyle] and returns this menu, e.g. `MyMenu().style { titleFont = MenuFont.NONE }`. */
    @JvmSynthetic
    fun style(block: MenuStyle.() -> Unit): Menu = apply { menuStyle.block() }

    /** Java-friendly form of [style]. */
    fun style(block: java.util.function.Consumer<MenuStyle>): Menu = apply { block.accept(menuStyle) }

    /** The background filler button, keeping the right legacy color for style-provided materials. */
    protected fun backgroundFiller(): Button {
        filledMaterialOverride?.let { material ->
            return Button.placeholder(
                material,
                NMSHandlerFactory.getHandler()?.getLegacyColorData(LegacyItemColor.GRAY, LegacyColorDataType.BLOCK)
                    ?: LegacyItemColor.GRAY.blockData,
                " "
            )
        }
        return MenuFiller.button(MenuStyles.fillMaterial(this) ?: DEFAULT_FILL)
    }

    /** [getTitle] with the menu's title font and colors applied, cut to 32 characters on 1.8. */
    internal fun renderTitle(raw: String): String {
        var title = ChatColor.translateAlternateColorCodes('&', MenuStyles.titleFont(this).apply(raw))
        // 1.8 can't handle titles longer than 32 characters
        if (title.length > 32 && NMSHandlerFactory.getHandler()?.getServerVersion()?.isBelow(ServerVersion.v1_9_R2) != false) {
            title = title.take(32)
        }
        return title
    }

    /**
     * [button]'s item with the menu's name and lore fonts applied. Moveable and removable buttons hold real
     * items, so they're never changed; [Button.preserveName] opts a single button out.
     */
    internal fun renderItem(player: Player, button: Button): ItemStack {
        val item = button.getButtonItem(player)
        if (button is InteractiveSlotButton || button.isMoveable() || button.isRemovable() || !item.hasItemMeta()) return item
        if (button.preserveName) return UnifyTags.render(item)
        val meta = item.itemMeta ?: return item
        var changed = false
        if (meta.hasDisplayName()) {
            val name = MenuStyles.buttonNameFont(this).apply(meta.displayName)
            if (name != meta.displayName) { meta.setDisplayName(name); changed = true }
        }
        val lore = meta.lore
        if (!lore.isNullOrEmpty()) {
            val font = MenuStyles.loreFont(this)
            val styled = lore.map(font::apply)
            if (styled != lore) { meta.lore = styled; changed = true }
        }
        // The button may hand out the same ItemStack every time, so the original is never modified.
        return UnifyTags.render(if (changed) item.clone().apply { itemMeta = meta } else item)
    }


    // Animation manager for this menu
//    val animationManager: MenuAnimationManager by lazy { MenuAnimationManager(this) }

    constructor() {
        staticTitle = "&7Default Menu Title"
    }

    constructor(title: String) {
        staticTitle = title
    }

    abstract fun getButtons(player: Player): Map<Int, Button>

    open fun getTitle(player: Player): String {
        return staticTitle
    }

    open fun onOpen(player: Player) {}

    /**
     * Called when a player clicks on a background/filler slot (not a registered button).
     * Override this to handle clicks on empty spaces in the menu.
     * @return true if the click was handled and should be cancelled, false otherwise
     */
    open fun onBackgroundClick(player: Player, slot: Int, clickType: ClickType): Boolean = false

    open fun onClose(player: Player, manualClose: Boolean) {
        stopAutoUpdate(player.uniqueId)
//        animationManager.stopAllAnimations()
    }

    internal fun createInventory(player: Player): Inventory {
        val title = renderTitle(getTitle(player))

        val invButtons = getButtons(player).toMap()
        buttons.clear()
        val type = getInventoryType()
        val inv = if (type == InventoryType.CHEST) {
            // While open, never shrink: a refresh (e.g. a short last page) must fit the inventory already shown.
            val shown = player.openInventory.topInventory
                .takeIf { currentlyOpenedMenus[player.uniqueId] === this && ownsInventory(it) }?.size ?: 0
            val size = maxOf(size(invButtons), getMinSize(), shown)
            MenuSizes.requireValid(size) { "${javaClass.simpleName}'s size ($size)" }
            Bukkit.createInventory(null, size, title)
        } else {
            Bukkit.createInventory(null, type, title)
        }
        val rendered = IdentityHashMap<Button, ItemStack>()
        for ((slot, button) in layout(invButtons, inv.size)) {
            buttons[slot] = button
            inv.setItem(slot, rendered.getOrPut(button) { renderItem(player, button) })
        }

        return inv
    }

    /** What goes in each slot: the background, then the menu's buttons, then placeholders in the gaps. */
    private fun layout(invButtons: Map<Int, Button>, size: Int): Map<Int, Button> {
        val layout = mutableMapOf<Int, Button>()
        if (fillBackground) {
            val filler = backgroundFiller()
            for (slot in 0 until size) layout[slot] = filler
        }
        for ((slot, button) in invButtons) {
            if (slot in 0 until size) layout[slot] = button
        }
        if (placeholder) {
            val filler = backgroundFiller()
            for (slot in 0 until size) {
                if (invButtons[slot] == null) layout[slot] = filler
            }
        }
        return layout
    }

    fun updateTitle(player: Player, newTitle: String) {
        val openMenu = currentlyOpenedMenus[player.uniqueId] ?: return
        if (openMenu != this) return
        val title = renderTitle(newTitle)
        val view = player.openInventory
        if (view.title == title) return
        try {
            InventoryView::class.java.getMethod("setTitle", String::class.java).invoke(view, title)
        } catch (_: NoSuchMethodException) {
            val nms = NMSHandlerFactory.getHandler()
            if (nms?.getServerVersion()?.isBelow(ServerVersion.v1_16_R3) == true) {
                nms.updateMenuTitle(player, title)
            }
        }
    }


    fun openMenu(player: Player) {
        UnifyModule.MENUS.require()
        if (ownerGone()) return
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(UnifyCore.instance, Runnable { openMenu(player) })
            return
        }
        if (!player.isOnline) return
        val request = openSequence.incrementAndGet()
        pendingOpens[player.uniqueId] = request
        val expectedInventory = player.openInventory.topInventory
        fun complete(success: Boolean) {
            val action = Runnable {
                if (pendingOpens[player.uniqueId] != request || !player.isOnline || ownerGone()) return@Runnable
                pendingOpens.remove(player.uniqueId, request)
                if (async && player.openInventory.topInventory != expectedInventory) return@Runnable
                if (!success) {
                    player.sendMessage("${ChatColor.RED}Couldn't load menu...")
                    return@Runnable
                }
                try {
                    openCustomInventory(player, createInventory(player))
                } catch (error: Exception) {
                    UnifyCore.instance.logger.log(java.util.logging.Level.SEVERE, "Could not open menu", error)
                    player.sendMessage("${ChatColor.RED}Couldn't open menu...")
                }
            }
            if (Bukkit.isPrimaryThread()) action.run()
            else Bukkit.getScheduler().runTask(UnifyCore.instance, action)
        }
        if (async) {
            Bukkit.getScheduler().runTaskAsynchronously(UnifyCore.instance, Runnable {
                try {
                    asyncLoadResources(player, ::complete)
                } catch (error: Exception) {
                    UnifyCore.instance.logger.log(java.util.logging.Level.SEVERE, "Could not load menu resources", error)
                    complete(false)
                }
            })
        } else if (player.uniqueId in closingPlayers) {
            // Opening during InventoryCloseEvent gets undone once the close finishes, so wait a tick.
            // This covers any menu, e.g. a sub-menu's onClose opening its parent.
            Bukkit.getScheduler().runTask(UnifyCore.instance, Runnable { complete(true) })
        } else complete(true)
    }

    fun open(player: Player) {
        openMenu(player)
    }

    // A late async open or a "back" press must not bring up a menu whose plugin is shutting down.
    private fun ownerGone(): Boolean = owningPlugin(this)?.isEnabled == false

    fun update(player: Player) {
        // set open menu reference to this menu
        currentlyOpenedMenus[player.uniqueId] = this

        // call abstract onOpen
        closed = false
        manualClose = true
        inventories[player.uniqueId] = player.openInventory.topInventory
        try {
            onOpen(player)
        } catch (error: Exception) {
            player.closeInventory()
            finishClose(player)
            currentlyOpenedMenus.remove(player.uniqueId, this)
            throw error
        }

        // Start auto-update for animated buttons
        if (autoUpdate && player.uniqueId !in autoUpdateTasks) {
            startAutoUpdate(player)
        }
    }

    private fun startAutoUpdate(player: Player) {
        autoUpdateTasks[player.uniqueId] = Bukkit.getScheduler().runTaskTimer(
            UnifyCore.instance,
            Runnable {
                if (!player.isOnline || currentlyOpenedMenus[player.uniqueId] !== this || !ownsInventory(player.openInventory.topInventory)) {
                    stopAutoUpdate(player.uniqueId)
                    return@Runnable
                }

                // Call preAutoUpdate hook
                preAutoUpdate()
                if (currentlyOpenedMenus[player.uniqueId] !== this || closed) return@Runnable

                val inv = player.openInventory.topInventory
                val fresh = layout(getButtons(player).toMap(), inv.size)

                val now = System.currentTimeMillis()
                for (slot in 0 until inv.size) {
                    val old = buttons[slot]
                    // Slots players put items in are theirs; a refresh must never overwrite them.
                    if (old != null && old.holdsPlayerItems()) continue

                    var button = fresh[slot]
                    if (button == null) {
                        if (old != null) {
                            buttons.remove(slot)
                            inv.setItem(slot, null)
                        }
                        continue
                    }
                    if (button.holdsPlayerItems()) continue

                    // A rebuilt animated button would restart its animation, so the running one stays.
                    if (old != null && old.isAnimated() && old.javaClass == button.javaClass) button = old
                    buttons[slot] = button

                    if (button.isAnimated() && now - button.lastAnimation >= button.getAnimationInterval() * 50L) {
                        button.preAnimationUpdate()
                        button.lastAnimation = now
                    }
                    val item = renderItem(player, button)
                    if (inv.getItem(slot) != item) inv.setItem(slot, item)
                }

            },
            0L,
            getAutoUpdateTicks().coerceAtLeast(1L)
        )
    }

    private fun Button.holdsPlayerItems(): Boolean = this is InteractiveSlotButton || isMoveable() || isRemovable()

    private fun stopAutoUpdate(uuid: UUID) {
        autoUpdateTasks.remove(uuid)?.cancel()
    }

    /**
     * Manually refresh all buttons in the inventory without reopening the menu.
     * Call this when you need to update button displays on-demand.
     */
    fun refreshButtons(player: Player) {
        val inv = player.openInventory?.topInventory ?: return
        if (currentlyOpenedMenus[player.uniqueId] !== this || !ownsInventory(inv)) return

        buttons.forEach { (slot, button) ->
            if (slot in 0 until inv.size) {
                val item = renderItem(player, button)
                if (inv.getItem(slot) != item) inv.setItem(slot, item)
            }
        }
    }

    /**
     * Calculates the inventory size from the highest button slot.
     *
     * **For bordered menus** ([BorderedMenu], [PaginatedBorderedMenu]) do
     * NOT override this to control the menu size — override [getMinSize] or
     * [BorderedMenu.getMenuSize]/[PaginatedBorderedMenu.getMenuSize] instead.
     * The border calculation reads those methods directly and is unaffected
     * by this one.
     */
    open fun size(buttons: Map<Int, Button>): Int {
        var highest = 0
        for (buttonValue in buttons.keys) {
            if (buttonValue > highest) {
                highest = buttonValue
            }
        }
        return (ceil((highest + 1) / 9.0) * 9.0).toInt()
    }

    /** Non-chest types use their fixed inventory size instead of [size] and [getMinSize]. */
    open fun getInventoryType(): InventoryType = InventoryType.CHEST

    /**
     * Minimum inventory size. Return -1 for no minimum. Defaults to the class's [MenuSize]; overriding
     * this takes precedence over the annotation.
     *
     * Override this (not [size]) to enforce a minimum menu size in bordered
     * menus — [BorderedMenu.getMenuSize] and [PaginatedBorderedMenu.getMenuSize]
     * both consult this method.
     */
    open fun getMinSize(): Int {
        return MenuSizes.of(javaClass)
    }

    fun getSlot(x: Int, y: Int): Int {
        return 9 * y + x
    }

    open fun asyncLoadResources(player: Player, callback: (Boolean) -> Unit) {}

    open fun acceptsInsertedItem(player: Player, itemStack: ItemStack, slot: Int): Boolean {
        return false
    }

    open fun acceptsShiftClickedItem(player: Player, itemStack: ItemStack): Boolean {
        return false
    }

    open fun acceptsDraggedItems(player: Player, items: Map<Int, ItemStack>): Boolean {
        return false
    }

    open fun getAutoUpdateTicks(): Long {
        return autoUpdateInterval
    }

    // Add this method to check if a slot contains a moveable item
    fun isSlotMoveable(slot: Int): Boolean {
        return buttons[slot]?.isMoveable() ?: false
    }

    // Add this method to check if a slot contains a removable item
    fun isSlotRemovable(slot: Int): Boolean {
        return buttons[slot]?.isRemovable() ?: false
    }


    open fun preAutoUpdate() {}

    private fun openCustomInventory(player: Player, inv: Inventory) {
        val current = currentlyOpenedMenus[player.uniqueId]
        if (current === this && ownsInventory(player.openInventory.topInventory)) {
            check(inv.size == player.openInventory.topInventory.size && inv.type == player.openInventory.topInventory.type) {
                "Close this menu before changing its size or inventory type"
            }
            player.openInventory.topInventory.contents = inv.contents
            updateTitle(player, getTitle(player))
            return
        }
        AnvilSession.closeIfOpen(player, sendClosePacket = true)
        val title = renderTitle(getTitle(player))
        NMSHandlerFactory.getHandler()?.openMenuInventory(player, inv, title) ?: player.openInventory(inv)
        // InventoryOpenEvent can reject or redirect an open.
        if (player.openInventory.topInventory != inv) return
        update(player)
    }

    companion object {
        private val DEFAULT_FILL = XMaterial.GRAY_STAINED_GLASS_PANE
        private val openSequence = AtomicLong()
        private val pendingOpens = ConcurrentHashMap<UUID, Long>()
        /** Players whose menu is currently running its close handling, whichever menu it is. */
        private val closingPlayers: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

        internal fun cancelPendingOpen(uuid: UUID) { pendingOpens.remove(uuid) }

        @JvmStatic
        var currentlyOpenedMenus: MutableMap<UUID, Menu> = ConcurrentHashMap()

        /** Closes [plugin]'s menus and drops them from history so nothing keeps calling into it. */
        internal fun forgetPlugin(plugin: Plugin) {
            MenuHistory.removeIf { owningPlugin(it) === plugin }
            for ((uuid, menu) in currentlyOpenedMenus.entries.toList()) {
                if (owningPlugin(menu) === plugin) Bukkit.getPlayer(uuid)?.closeInventory()
            }
        }
    }

}
