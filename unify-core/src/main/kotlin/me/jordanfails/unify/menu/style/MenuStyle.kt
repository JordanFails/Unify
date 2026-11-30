package me.jordanfails.unify.menu.style

import com.cryptomorin.xseries.XMaterial
import me.jordanfails.unify.Beta
import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.config.ConfigValue
import me.jordanfails.unify.config.UnifyConfig
import me.jordanfails.unify.menu.Menu
import me.jordanfails.unify.menu.menus.PageButtonType
import me.jordanfails.unify.utils.FontUtils
import org.bukkit.Bukkit
import org.bukkit.plugin.Plugin
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Consumer

/** How menu text is drawn. [INHERIT] means "use the next level's setting" and only matters in [MenuFonts]. */
@Beta
enum class MenuFont {
    INHERIT,
    /** Text is shown as written. */
    NONE,
    /** "Hello" → "ʜᴇʟʟᴏ". Colors, placeholders and `<nofont>…</nofont>` sections are left alone. */
    SMALL_CAPS;

    /** Applies this font to [text]; `<nofont>` markers are always removed, even when nothing is converted. */
    fun apply(text: String): String =
        if (this == SMALL_CAPS && MenuStyles.smallCapsSupported()) FontUtils.translate(text)
        else FontUtils.stripMarkers(text)
}

/**
 * Look settings for menus. Every field starts unset (null), which means "use the next level":
 * the menu's own [Menu.menuStyle] → its class's [MenuFonts] → the plugin's [UnifyMenus.style] →
 * the `menus:` section of Unify's config.yml → Unify's built-in look.
 *
 * Properties set directly on a menu (e.g. `borderMaterial = …`) always win over every style.
 */
@Beta
class MenuStyle {
    /** Font of the inventory title. */
    var titleFont: MenuFont? = null
    /** Font of button display names. */
    var buttonNameFont: MenuFont? = null
    /** Font of button lore lines. */
    var loreFont: MenuFont? = null
    /** Background filler: [Menu.fillBackground], placeholders, and the inner fill of bordered menus. */
    var fillMaterial: XMaterial? = null
    /** Frame of bordered menus. */
    var borderMaterial: XMaterial? = null
    /** Previous/next buttons of paginated menus. */
    var pageButtons: PageButtonType? = null
    /**
     * Title of paginated menus, with `{title}`, `{page}` and `{pages}`, e.g. `"{title} &7({page}/{pages})"`.
     * Unset keeps each menu type's own format.
     */
    var pageTitle: String? = null
    /** Like [pageTitle] but used when there's only one page, e.g. `"{title} &7Page {page}"` or just `"{title}"`. */
    var singlePageTitle: String? = null

    /** Shorthand for setting the title, button name and lore fonts at once. */
    fun font(font: MenuFont) {
        titleFont = font
        buttonNameFont = font
        loreFont = font
    }

    override fun toString(): String =
        "MenuStyle(titleFont=$titleFont, buttonNameFont=$buttonNameFont, loreFont=$loreFont, " +
            "fillMaterial=$fillMaterial, borderMaterial=$borderMaterial, pageButtons=$pageButtons, " +
            "pageTitle=$pageTitle, singlePageTitle=$singlePageTitle)"
}

/**
 * Per-class font overrides for a menu, e.g. `@MenuFonts(title = MenuFont.NONE)` to keep one menu's
 * title readable while the rest of the plugin uses small caps. Subclasses inherit it.
 */
@Beta
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@java.lang.annotation.Inherited
@MustBeDocumented
annotation class MenuFonts(
    val title: MenuFont = MenuFont.INHERIT,
    val buttonNames: MenuFont = MenuFont.INHERIT,
    val lore: MenuFont = MenuFont.INHERIT,
)

/**
 * Sets the default look of every menu a plugin opens, including Unify's built-in menus
 * (confirm menus, DSL menus, …) when that plugin creates them.
 *
 * ```kotlin
 * override fun onEnable() {
 *     UnifyMenus.style(this) {
 *         font(MenuFont.SMALL_CAPS)
 *         loreFont = MenuFont.NONE
 *         borderMaterial = XMaterial.BLACK_STAINED_GLASS_PANE
 *         pageButtons = PageButtonType.ARROW
 *     }
 * }
 * ```
 * The style is dropped automatically when the plugin disables.
 */
@Beta
object UnifyMenus {
    private val styles = ConcurrentHashMap<Plugin, MenuStyle>()

    /** Edits [plugin]'s menu style; calling it again changes only the fields the block sets. */
    // Hidden from Java, where it would make one-line lambdas ambiguous; Java uses the Consumer form.
    @JvmSynthetic
    fun style(plugin: Plugin, block: MenuStyle.() -> Unit): MenuStyle =
        styles.computeIfAbsent(plugin) { MenuStyle() }.apply(block)

    /** Java-friendly form of [style]. */
    @JvmStatic
    fun style(plugin: Plugin, block: Consumer<MenuStyle>): MenuStyle =
        style(plugin) { block.accept(this) }

    /** [plugin]'s current style, or null when it never set one. */
    @JvmStatic
    fun styleOf(plugin: Plugin): MenuStyle? = styles[plugin]

    @JvmStatic
    fun resetStyle(plugin: Plugin) {
        styles.remove(plugin)
    }

    internal fun forgetPlugin(plugin: Plugin) = resetStyle(plugin)
}

/** Resolves a style field through every level for one menu. */
internal object MenuStyles {

    private val classFonts = object : ClassValue<MenuFonts?>() {
        override fun computeValue(type: Class<*>): MenuFonts? = type.getAnnotation(MenuFonts::class.java)
    }

    fun titleFont(menu: Menu): MenuFont = font(menu, { it.titleFont }, { it.title }, UnifyConfig.Menus.titleFont)
    fun buttonNameFont(menu: Menu): MenuFont = font(menu, { it.buttonNameFont }, { it.buttonNames }, UnifyConfig.Menus.buttonNameFont)
    fun loreFont(menu: Menu): MenuFont = font(menu, { it.loreFont }, { it.lore }, UnifyConfig.Menus.loreFont)

    fun fillMaterial(menu: Menu): XMaterial? = value(menu) { it.fillMaterial }
    fun borderMaterial(menu: Menu): XMaterial? = value(menu) { it.borderMaterial }
    fun pageButtons(menu: Menu): PageButtonType? = value(menu) { it.pageButtons }
    fun pageTitle(menu: Menu): String? = value(menu) { it.pageTitle }
    fun singlePageTitle(menu: Menu): String? = value(menu) { it.singlePageTitle }

    private inline fun <T : Any> value(menu: Menu, field: (MenuStyle) -> T?): T? =
        field(menu.menuStyle) ?: menu.ownerPlugin?.let(UnifyMenus::styleOf)?.let(field)

    private inline fun font(
        menu: Menu,
        field: (MenuStyle) -> MenuFont?,
        annotation: (MenuFonts) -> MenuFont,
        configValue: ConfigValue<String>,
    ): MenuFont {
        field(menu.menuStyle)?.takeIf { it != MenuFont.INHERIT }?.let { return it }
        classFonts.get(menu.javaClass)?.let(annotation)?.takeIf { it != MenuFont.INHERIT }?.let { return it }
        menu.ownerPlugin?.let(UnifyMenus::styleOf)?.let(field)?.takeIf { it != MenuFont.INHERIT }?.let { return it }
        return parseFont(configValue.get()) ?: MenuFont.NONE
    }

    private fun parseFont(raw: String): MenuFont? {
        if (raw.isBlank()) return null
        return MenuFont.entries.firstOrNull { it.name.equals(raw.trim().replace('-', '_'), ignoreCase = true) }
            ?.takeIf { it != MenuFont.INHERIT }
    }

    // Older clients draw these characters with the oversized unicode font, so small caps are skipped there.
    // Cached per configured value so the version strings are parsed once, not on every render.
    @Volatile
    private var supportCache: Pair<String, Boolean>? = null

    fun smallCapsSupported(): Boolean {
        val minimum = if (UnifyCore.isReady) UnifyConfig.Menus.smallCapsMinVersion.get() else DEFAULT_MIN_VERSION
        supportCache?.takeIf { it.first == minimum }?.let { return it.second }
        val server = Bukkit.getBukkitVersion().substringBefore('-')
        return (compareVersions(server, minimum) >= 0).also { supportCache = minimum to it }
    }

    const val DEFAULT_MIN_VERSION = "1.16"

    private fun compareVersions(a: String, b: String): Int {
        val left = a.split('.').map { it.toIntOrNull() ?: 0 }
        val right = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(left.size, right.size)) {
            val diff = left.getOrElse(i) { 0 } - right.getOrElse(i) { 0 }
            if (diff != 0) return diff
        }
        return 0
    }
}
