package me.jordanfails.unify.menu.pagination

import me.jordanfails.unify.menu.pagebuttons.ArrowPageButton
import me.jordanfails.unify.menu.pagebuttons.PaperPageButton
import me.jordanfails.unify.menu.Button
import me.jordanfails.unify.menu.Menu
import me.jordanfails.unify.menu.menus.PageButtonType
import me.jordanfails.unify.menu.style.MenuStyles
import me.jordanfails.unify.menu.pagebuttons.CarpetPageButton
import me.jordanfails.unify.menu.pagebuttons.HeadPageButton
import me.jordanfails.unify.menu.pagebuttons.MelonPageButton
import org.bukkit.ChatColor
import org.bukkit.entity.Player
import java.util.HashMap
import kotlin.collections.iterator
import kotlin.math.ceil
import kotlin.math.min

abstract class PaginatedMenu : Menu() {

    var page: Int = 1
    var verticalView: Boolean = false
    private var pageButtonTypeOverride: PageButtonType? = null

    /** Previous/next button look. Unless set here, it comes from the menu's style, then [PageButtonType.HEAD]. */
    var pageButtonType: PageButtonType
        get() = pageButtonTypeOverride ?: MenuStyles.pageButtons(this) ?: PageButtonType.HEAD
        set(value) { pageButtonTypeOverride = value }

    override fun getTitle(player: Player): String = formatPageTitle(getPrePaginatedTitle(player), getPages(player))

    /**
     * The format used when no style sets [MenuStyle.pageTitle][me.jordanfails.unify.menu.style.MenuStyle.pageTitle],
     * with `{title}`, `{page}` and `{pages}`.
     */
    protected open fun getDefaultPageTitle(): String = "{title}${ChatColor.RESET} - {page}/{pages}"

    /** Fills in the page title format; one-page menus use the style's single-page format when it has one. */
    protected fun formatPageTitle(title: String, pages: Int): String {
        val format = MenuStyles.singlePageTitle(this)?.takeIf { pages <= 1 }
            ?: MenuStyles.pageTitle(this)
            ?: getDefaultPageTitle()
        // {title} goes last so a title that happens to contain "{page}" isn't filled in.
        return format.replace("{page}", page.toString()).replace("{pages}", pages.toString()).replace("{title}", title)
    }

    fun modPage(player: Player, mod: Int) {
        page += mod
        buttons.clear()
        openMenu(player)
    }

    open fun getPages(player: Player): Int {
        val buttonAmount = getAllPagesButtons(player).size

        return if (buttonAmount == 0) {
            1
        } else {
            val capacity = getAllPagesButtonSlots().size.takeIf { it > 0 } ?: getMaxItemsPerPage(player)
            require(capacity > 0) { "A page must have at least one item slot" }
            ceil(buttonAmount / capacity.toDouble()).toInt()
        }
    }

    override fun getButtons(player: Player): MutableMap<Int, Button> {
        val buttons = HashMap<Int, Button>()
        val totalPages = getPages(player).coerceAtLeast(1)
        page = page.coerceIn(1, totalPages)

        // ── ① page navigation (always placed; buttons render gray glass when disabled)
        getPageButtonSlots()?.let { slots ->
            createPageButton(-1)?.let { buttons[slots.first] = it }
            createPageButton(1)?.let { buttons[slots.second] = it }
        }

        // insert entry buttons
        val buttonSlots = getAllPagesButtonSlots()
        if (buttonSlots.isEmpty()) {
            val minIndex = ((page - 1) * getMaxItemsPerPage(player).toDouble()).toInt()
            val maxIndex = (page * getMaxItemsPerPage(player).toDouble()).toInt()

            for (entry in getAllPagesButtons(player).entries) {
                var ind = entry.key
                if (ind in minIndex until maxIndex) {
                    ind -= (getMaxItemsPerPage(player) * (page - 1).toDouble()).toInt() - 9
                    buttons[getButtonsStartOffset() + ind] = entry.value
                }
            }
        } else {
            val maxPerPage = buttonSlots.size
            val minIndex = (page - 1) * maxPerPage
            val maxIndex = page * maxPerPage

            for ((index, entry) in getAllPagesButtons(player).entries.withIndex()) {
                if (index in minIndex until maxIndex) {
                    buttons[buttonSlots[index - minIndex]] = entry.value
                }
            }
        }

        // insert global buttons AFTER inserting entry buttons
        val global = getGlobalButtons(player)
        if (global != null) {
            for ((key, value) in global) {
                buttons[key] = value
            }
        }

        return buttons
    }

    open fun getMaxItemsPerPage(player: Player): Int {
        return 18
    }

    open fun getButtonsStartOffset(): Int {
        return 0
    }

    open fun getPageButtonSlots(): Pair<Int, Int>? {
        return Pair(0, 8)
    }

    open fun getGlobalButtons(player: Player): Map<Int, Button>? {
        return null
    }

    abstract fun getPrePaginatedTitle(player: Player): String

    abstract fun getAllPagesButtons(player: Player): Map<Int, Button>

    open fun getAllPagesButtonSlots(): List<Int> {
        return emptyList()
    }

    protected fun createPageButton(mod: Int): Button? {
        return when (pageButtonType) {
            PageButtonType.HEAD -> HeadPageButton(mod, this)
            PageButtonType.ARROW -> ArrowPageButton(mod, this)
            PageButtonType.PAPER -> PaperPageButton(mod, this)
            PageButtonType.CARPET -> CarpetPageButton(mod, this)
            PageButtonType.MELON -> MelonPageButton(mod, this)
        }
    }

}
