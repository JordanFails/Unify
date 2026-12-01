package me.jordanfails.unify.plugin

import me.jordanfails.unify.utils.CC
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.Keyed
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.enchantments.Enchantment
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.Vector
import java.lang.reflect.Modifier
import java.util.Locale
import java.util.UUID

/**
 * The Bukkit types [ConfigCodec] understands, in short hand-written forms as well as Bukkit's own
 * serialized ones:
 *
 * | Type | YAML |
 * |---|---|
 * | `World` | `world_nether` (must be loaded; Unify reads configs after worlds load) |
 * | `Location` | `world, 10, 64, -20` or `world, 10, 64, -20, 90, 0`, or `{world, x, y, z, yaw, pitch}` |
 * | `Vector` | `0, 1.5, 0` or `{x, y, z}` |
 * | `Color` | `#ff5500`, `255, 85, 0` or `{red, green, blue}` |
 * | `ItemStack` | `DIAMOND`, `DIAMOND:16`, or `{material, amount, name, lore, enchantments, unbreakable, custom-model-data}` |
 * | `PotionEffect` | `SPEED:1:200` (type, amplifier, ticks) or `{type, amplifier, duration, ambient, particles}` |
 * | `NamespacedKey` | `minecraft:stone` or `myplugin:thing` |
 * | `UUID` | the usual string form |
 * | `Sound`, `Enchantment`, `PotionEffectType`, any other `Keyed` | `BLOCK_NOTE_BLOCK_PLING`, `block.note_block.pling` or `minecraft:block.note_block.pling` |
 *
 * Enums (Material, EntityType, Particle...) are handled by [ConfigCodec] and accept the same
 * namespaced forms. Writing uses the short forms where there is one.
 */
internal class BukkitValues(private val codec: ConfigCodec, private val warn: (String) -> Unit) {

    /** [NOT_HANDLED] when [type] isn't a Bukkit type this knows, null when the value is wrong. */
    fun read(raw: Any?, type: Class<*>, path: String): Any? {
        if (raw != null && type.isInstance(raw)) return raw // already deserialized by Bukkit's YAML
        return when {
            type == World::class.java -> world(raw?.toString(), path)
            type == Location::class.java -> location(raw, path)
            type == Vector::class.java -> vector(raw, path)
            type == Color::class.java -> color(raw, path)
            type == ItemStack::class.java -> item(raw, path)
            type == PotionEffect::class.java -> potionEffect(raw, path)
            type == NamespacedKey::class.java -> key(raw?.toString()) ?: fail(raw, "a namespaced key", path)
            type == UUID::class.java -> runCatching { UUID.fromString(raw.toString().trim()) }.getOrNull() ?: fail(raw, "a UUID", path)
            // PotionEffectType only became Keyed in 1.18
            type == PotionEffectType::class.java || (!type.isEnum && Keyed::class.java.isAssignableFrom(type)) -> keyed(raw, type, path)
            else -> NOT_HANDLED
        }
    }

    /** [NOT_HANDLED] when [value] isn't a Bukkit type with a short form. */
    fun write(value: Any): Any = when (value) {
        is World -> value.name
        is Location -> linkedMapOf(
            "world" to value.world?.name, "x" to value.x, "y" to value.y, "z" to value.z,
            "yaw" to value.yaw.toDouble(), "pitch" to value.pitch.toDouble(),
        )
        is Vector -> "${value.x}, ${value.y}, ${value.z}"
        is Color -> String.format("#%06x", value.asRGB())
        is PotionEffect -> linkedMapOf(
            "type" to (constants(PotionEffectType::class.java).entries.firstOrNull { it.value === value.type }?.key ?: value.type.name), "amplifier" to value.amplifier, "duration" to value.duration,
            "ambient" to value.isAmbient, "particles" to value.hasParticles(),
        )
        is NamespacedKey -> value.toString()
        is UUID -> value.toString()
        is Keyed -> if (value is Enum<*>) NOT_HANDLED else constantName(value)
        else -> NOT_HANDLED // ItemStack and the rest are written by Bukkit's own serialization
    }

    private fun world(name: String?, path: String): World? {
        if (name.isNullOrBlank()) return fail(name, "a world name", path)
        return Bukkit.getWorld(name.trim()) ?: fail(name, "a loaded world", path)
    }

    private fun location(raw: Any?, path: String): Location? {
        val map = section(raw)
        if (map != null) {
            val world = world(map["world"]?.toString(), "$path.world") ?: return null
            val x = number(map["x"], "$path.x") ?: return null
            val y = number(map["y"], "$path.y") ?: return null
            val z = number(map["z"], "$path.z") ?: return null
            return Location(world, x, y, z, (number(map["yaw"], null) ?: 0.0).toFloat(), (number(map["pitch"], null) ?: 0.0).toFloat())
        }
        val parts = raw?.toString()?.split(',')?.map { it.trim() }
        if (parts == null || (parts.size != 4 && parts.size != 6)) return fail(raw, "'world, x, y, z' or 'world, x, y, z, yaw, pitch'", path)
        val world = world(parts[0], path) ?: return null
        val numbers = parts.drop(1).map { it.toDoubleOrNull() ?: return fail(raw, "numbers after the world name", path) }
        return Location(world, numbers[0], numbers[1], numbers[2], numbers.getOrElse(3) { 0.0 }.toFloat(), numbers.getOrElse(4) { 0.0 }.toFloat())
    }

    private fun vector(raw: Any?, path: String): Vector? {
        val map = section(raw)
        val numbers = if (map != null) listOf(map["x"], map["y"], map["z"]).map { number(it, null) }
        else raw?.toString()?.split(',')?.map { it.trim().toDoubleOrNull() }
        if (numbers == null || numbers.size != 3 || numbers.any { it == null }) return fail(raw, "'x, y, z'", path)
        return Vector(numbers[0]!!, numbers[1]!!, numbers[2]!!)
    }

    private fun color(raw: Any?, path: String): Color? {
        val map = section(raw)
        val channels = when {
            map != null -> listOf(map["red"], map["green"], map["blue"]).map { (it as? Number)?.toInt() }
            raw is String && raw.trim().removePrefix("#").matches(Regex("[0-9a-fA-F]{6}")) ->
                return Color.fromRGB(raw.trim().removePrefix("#").toInt(16))
            else -> raw?.toString()?.split(',')?.map { it.trim().toIntOrNull() }
        }
        if (channels == null || channels.size != 3 || channels.any { it == null || it !in 0..255 }) return fail(raw, "'#rrggbb' or 'r, g, b'", path)
        return Color.fromRGB(channels[0]!!, channels[1]!!, channels[2]!!)
    }

    @Suppress("UNCHECKED_CAST")
    private fun item(raw: Any?, path: String): ItemStack? {
        val map = section(raw)
        if (map == null) {
            // DIAMOND or DIAMOND:16
            val text = raw?.toString()?.trim() ?: return fail(raw, "an item", path)
            val material = material(text.substringBefore(':'), path) ?: return null
            val amount = if (':' in text) text.substringAfter(':').trim().toIntOrNull() ?: return fail(raw, "'MATERIAL:amount'", path) else 1
            return ItemStack(material, amount)
        }
        // Bukkit's own serialized form, written by an older save
        if ("material" !in map && "type" in map) {
            return runCatching { ItemStack.deserialize(map.mapKeys { it.key.toString() } as Map<String, Any>) }.getOrNull()
                ?: fail(raw, "an item", path)
        }
        val material = material(map["material"]?.toString(), "$path.material") ?: return null
        val item = ItemStack(material, (map["amount"] as? Number)?.toInt() ?: 1)
        val meta = item.itemMeta ?: return item
        map["name"]?.let { meta.setDisplayName(CC.translate(it.toString())) }
        (map["lore"] as? List<*>)?.let { lore -> meta.lore = lore.map { CC.translate(it.toString()) } }
        section(map["enchantments"])?.forEach { (name, level) ->
            val enchantment = keyed(name, Enchantment::class.java, "$path.enchantments.$name") as? Enchantment ?: return@forEach
            meta.addEnchant(enchantment, (level as? Number)?.toInt() ?: 1, true)
        }
        (map["unbreakable"] as? Boolean)?.let { meta.isUnbreakable = it }
        (map["custom-model-data"] as? Number)?.let { meta.setCustomModelData(it.toInt()) }
        item.itemMeta = meta
        return item
    }

    private fun potionEffect(raw: Any?, path: String): PotionEffect? {
        val map = section(raw)
        if (map == null) {
            // SPEED:1:200
            val parts = raw?.toString()?.split(':')?.map { it.trim() } ?: return fail(raw, "'TYPE:amplifier:ticks'", path)
            val type = keyed(parts[0], PotionEffectType::class.java, path) as? PotionEffectType ?: return null
            val amplifier = parts.getOrNull(1)?.toIntOrNull() ?: 0
            val duration = parts.getOrNull(2)?.toIntOrNull() ?: 200
            return PotionEffect(type, duration, amplifier)
        }
        val type = keyed(map["type"], PotionEffectType::class.java, "$path.type") as? PotionEffectType ?: return null
        return PotionEffect(
            type,
            (map["duration"] as? Number)?.toInt() ?: 200,
            (map["amplifier"] as? Number)?.toInt() ?: 0,
            map["ambient"] as? Boolean ?: false,
            map["particles"] as? Boolean ?: true,
        )
    }

    private fun material(name: String?, path: String): Material? {
        val material = name?.let { codec.read(it, Material::class.java, path) as? Material } ?: return null
        return if (material.isItem) material else fail(name, "a material that's an item", path)
    }

    /**
     * Registry types that stopped being enums (Sound, Enchantment, PotionEffectType...). Tries the
     * constant (Sound.BLOCK_NOTE_BLOCK_PLING), then the registry by key on servers that have one,
     * then the old static getByKey.
     */
    private fun keyed(raw: Any?, type: Class<*>, path: String): Any? {
        val text = raw?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return fail(raw, "a ${type.simpleName}", path)
        constants(type)[constantKey(text)]?.let { return it }
        val key = key(text) ?: return fail(raw, "a ${type.simpleName}", path)
        registryLookup(type, key)?.let { return it }
        runCatching { type.getMethod("getByKey", NamespacedKey::class.java).invoke(null, key) }.getOrNull()?.let { return it }
        runCatching { type.getMethod("getByName", String::class.java).invoke(null, text) }.getOrNull()?.let { return it }
        return fail(raw, "a ${type.simpleName}", path)
    }

    private fun registryLookup(type: Class<*>, key: NamespacedKey): Any? = runCatching {
        // Bukkit.getRegistry(Class) is 1.20+, Unify still builds against older API
        val registry = Bukkit::class.java.getMethod("getRegistry", Class::class.java).invoke(null, type) ?: return null
        registry.javaClass.getMethod("get", NamespacedKey::class.java).invoke(registry, key)
    }.getOrNull()

    /** The public static constants of a type, by upper-case name. */
    private fun constants(type: Class<*>): Map<String, Any> = constantCache.getOrPut(type) {
        type.fields.filter { Modifier.isStatic(it.modifiers) && type.isAssignableFrom(it.type) }
            .mapNotNull { field -> runCatching { field.name.uppercase(Locale.ROOT) to field.get(null) }.getOrNull() }
            .filter { it.second != null }
            .associate { it.first to it.second!! }
    }

    /** The constant's name when it has one, so the file reads like code; otherwise its key. */
    private fun constantName(value: Keyed): String =
        constants(declaredType(value)).entries.firstOrNull { it.value === value }?.key ?: value.key.toString()

    // the public API type (Sound, Enchantment...) behind a server implementation class
    private fun declaredType(value: Keyed): Class<*> =
        generateSequence<Class<*>>(value.javaClass) { it.superclass }
            .flatMap { sequenceOf(it) + it.interfaces.asSequence() }
            .firstOrNull { it.name.startsWith("org.bukkit.") && Keyed::class.java.isAssignableFrom(it) && it != Keyed::class.java }
            ?: value.javaClass

    private fun section(raw: Any?): Map<*, *>? = when (raw) {
        is ConfigurationSection -> raw.getValues(false)
        is Map<*, *> -> raw
        else -> null
    }

    private fun number(raw: Any?, path: String?): Double? =
        (raw as? Number)?.toDouble() ?: raw?.toString()?.trim()?.toDoubleOrNull() ?: path?.let { fail(raw, "a number", it) }

    private fun <T> fail(raw: Any?, expected: String, path: String): T? {
        warn("'$path' should be $expected, got ${raw ?: "nothing"}")
        return null
    }

    companion object {
        val NOT_HANDLED = Any()

        private val constantCache = HashMap<Class<*>, Map<String, Any>>()

        /** `minecraft:block.note_block.pling` / `block.note_block.pling` -> `BLOCK_NOTE_BLOCK_PLING`. */
        fun constantKey(text: String): String =
            text.trim().substringAfter(':').replace('.', '_').replace('/', '_').replace('-', '_').replace(' ', '_').uppercase(Locale.ROOT)

        @Suppress("DEPRECATION")
        fun key(text: String?): NamespacedKey? {
            val value = text?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
            val namespace = if (':' in value) value.substringBefore(':') else NamespacedKey.MINECRAFT
            val key = value.substringAfter(':')
            if (!namespace.matches(Regex("[a-z0-9._-]+")) || !key.matches(Regex("[a-z0-9/._-]+"))) return null
            return NamespacedKey(namespace, key)
        }
    }
}
