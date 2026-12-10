package me.jordanfails.unify.utils

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextReplacementConfig
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.ItemMeta
import java.lang.reflect.Method
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MiniMessage tags a plugin adds to everything Unify renders, for things a legacy string can't hold
 * (player heads, sprites, ...). Register once on enable and the tag works in [CC.translate] text shown
 * in Unify menus and in [CC.translateComponent].
 *
 * ```kotlin
 * UnifyTags.register(TagResolver.resolver("social_media") { args, _ -> ... })
 * ItemBuilder(Material.PAPER).lore(CC.translate("&fPost on <social_media:youtube>")).build()
 * ```
 *
 * Expanding needs Paper's Component item API, so on Spigot and legacy servers the tags are left as text.
 */
object UnifyTags {

    private val resolvers = CopyOnWriteArrayList<TagResolver>()
    private val TAG = Regex("<([a-z0-9_-]+)(:[^<>]*)?>", RegexOption.IGNORE_CASE)

    // Paper only, looked up once. Null on servers without them.
    private val setName: Method? by lazy { paperMethod("displayName", Component::class.java) }
    private val setLore: Method? by lazy { paperMethod("lore", List::class.java) }

    @JvmStatic
    fun register(resolver: TagResolver) {
        resolvers += resolver
    }

    /** True when [text] uses a registered tag. */
    @JvmStatic
    fun hasTags(text: String?): Boolean {
        if (text.isNullOrEmpty() || resolvers.isEmpty() || '<' !in text) return false
        val all = TagResolver.resolver(resolvers)
        return TAG.findAll(text).any { all.has(it.groupValues[1].lowercase()) }
    }

    /** Legacy text, as [CC.translate] makes it, with every registered tag swapped for what it renders. */
    @JvmStatic
    fun component(legacy: String): Component {
        val base = CC.legacySerializer.deserialize(legacy)
        if (!hasTags(legacy)) return base
        val all = TagResolver.resolver(resolvers)
        return base.replaceText(
            TextReplacementConfig.builder()
                .match(TAG.toPattern())
                .replacement { match, _ ->
                    if (all.has(match.group(1).lowercase())) MiniMessage.miniMessage().deserialize(match.group(), all)
                    else Component.text(match.group())
                }
                .build()
        )
    }

    /** A copy of [item] with tags in its name and lore expanded, or [item] itself when there are none. */
    @JvmStatic
    fun render(item: ItemStack): ItemStack {
        val meta = item.itemMeta ?: return item
        val name = meta.displayName.takeIf { meta.hasDisplayName() && hasTags(it) }
        val lore = meta.lore?.takeIf { lines -> lines.any(::hasTags) }
        if (name == null && lore == null) return item
        val nameSetter = setName ?: return item
        val loreSetter = setLore ?: return item

        if (name != null) nameSetter.invoke(meta, line(name))
        if (lore != null) loreSetter.invoke(meta, lore.map(::line))
        return item.clone().apply { itemMeta = meta }
    }

    // item text is italic unless told otherwise, legacy lore never was
    private fun line(legacy: String) = component(legacy).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)

    private fun paperMethod(name: String, parameter: Class<*>): Method? =
        runCatching { ItemMeta::class.java.getMethod(name, parameter) }.getOrNull()
}
