package me.jordanfails.unify.plugin

import org.bukkit.configuration.ConfigurationSection
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.WildcardType
import kotlin.reflect.KParameter
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.javaType

/**
 * Turns YAML values into a [ConfigFile] field's declared type and back. Beyond plain values it
 * handles enums (by name, any case), `List`/`Set`/`Map` of anything it handles, and Kotlin data
 * classes, whose properties map to kebab-case keys (`minRadius` -> `min-radius`). Data class
 * parameters with defaults can be left out of the file.
 *
 * [read] returns null when a value can't become the type, after reporting why through [warn].
 */
internal class ConfigCodec(private val warn: (String) -> Unit) {

    // Bukkit types that need Keyed/NamespacedKey (1.12+); on older servers they're simply not supported.
    private var bukkit: BukkitValues? = try {
        BukkitValues(this, warn)
    } catch (error: LinkageError) {
        null
    }

    fun read(raw: Any?, type: Type, path: String): Any? = when (type) {
        is ParameterizedType -> readGeneric(raw, type, path)
        is WildcardType -> read(raw, type.upperBounds.firstOrNull() ?: Any::class.java, path)
        is Class<*> -> readClass(raw, type, path)
        else -> raw
    }

    /** The YAML form of a value: data classes become maps, enums their names, Bukkit types their short forms. */
    fun write(value: Any?): Any? {
        if (value == null || value is String || value is Number || value is Boolean) return value
        if (value is Enum<*>) return value.name
        val bukkitForm = bukkit { it.write(value) }
        return if (bukkitForm !== BukkitValues.NOT_HANDLED) bukkitForm else writeOther(value)
    }

    private fun writeOther(value: Any): Any? = when {
        value is Map<*, *> -> value.entries.associateTo(LinkedHashMap()) { (key, inner) -> key.toString() to write(inner) }
        value is Collection<*> -> value.map(::write)
        value::class.isData -> {
            val properties = value::class.memberProperties.associateBy { it.name }
            val constructor = value::class.primaryConstructor!!
            constructor.parameters.associateTo(LinkedHashMap()) { parameter ->
                parameter.name!!.toKebabCase() to write(properties[parameter.name]?.getter?.call(value))
            }
        }
        else -> value
    }

    private fun readGeneric(raw: Any?, type: ParameterizedType, path: String): Any? {
        val rawClass = type.rawType as Class<*>
        val arguments = type.actualTypeArguments
        return when {
            Collection::class.java.isAssignableFrom(rawClass) -> {
                val list = raw as? List<*> ?: return mismatch(raw, "a list", path)
                val items = list.mapIndexedNotNull { index, item -> read(item, arguments[0], "$path[$index]") }
                if (Set::class.java.isAssignableFrom(rawClass)) LinkedHashSet(items) else items
            }
            Map::class.java.isAssignableFrom(rawClass) -> {
                val map = asMap(raw) ?: return mismatch(raw, "a section", path)
                val result = LinkedHashMap<Any, Any>()
                for ((key, value) in map) {
                    val readKey = read(key, arguments[0], "$path.$key") ?: continue
                    val readValue = read(value, arguments[1], "$path.$key") ?: continue
                    result[readKey] = readValue
                }
                result
            }
            else -> readClass(raw, rawClass, path)
        }
    }

    private fun readClass(raw: Any?, type: Class<*>, path: String): Any? = when {
        // YAML hands back Integer, Long or BigInteger depending on size; anything that doesn't fit is rejected.
        type == Int::class.javaPrimitiveType || type == Int::class.javaObjectType -> raw as? Int ?: mismatch(raw, "a whole number", path)
        type == Long::class.javaPrimitiveType || type == Long::class.javaObjectType ->
            (raw as? Int)?.toLong() ?: raw as? Long ?: mismatch(raw, "a whole number", path)
        type == Double::class.javaPrimitiveType || type == Double::class.javaObjectType -> (raw as? Number)?.toDouble() ?: mismatch(raw, "a number", path)
        type == Float::class.javaPrimitiveType || type == Float::class.javaObjectType -> (raw as? Number)?.toFloat() ?: mismatch(raw, "a number", path)
        type == Boolean::class.javaPrimitiveType || type == Boolean::class.javaObjectType -> raw as? Boolean ?: mismatch(raw, "true or false", path)
        type == String::class.java -> raw?.takeIf { it is String || it is Number || it is Boolean }?.toString() ?: mismatch(raw, "text", path)
        type.isEnum -> readEnum(raw, type, path)
        else -> {
            val value = bukkit { it.read(raw, type, path) }
            if (value !== BukkitValues.NOT_HANDLED) value else readOther(raw, type, path)
        }
    }

    private fun readOther(raw: Any?, type: Class<*>, path: String): Any? = when {
        type.kotlin.isData -> readData(raw, type, path)
        raw != null && type.isInstance(raw) -> raw
        else -> mismatch(raw, "a ${type.simpleName}", path)
    }

    // Accepts DIAMOND_SWORD, diamond_sword, minecraft:diamond_sword
    private fun readEnum(raw: Any?, type: Class<*>, path: String): Any? {
        val name = raw?.toString()?.let { text ->
            text.trim().substringAfter(':').replace('.', '_').replace('/', '_').replace('-', '_').replace(' ', '_')
        } ?: return mismatch(raw, "a ${type.simpleName}", path)
        return type.enumConstants.firstOrNull { (it as Enum<*>).name.equals(name, ignoreCase = true) }
            ?: mismatch(raw, "a ${type.simpleName}", path)
    }

    private fun readData(raw: Any?, type: Class<*>, path: String): Any? {
        val values = asMap(raw) ?: return mismatch(raw, "a section", path)
        val constructor = type.kotlin.primaryConstructor ?: return mismatch(raw, "a ${type.simpleName}", path)
        val arguments = HashMap<KParameter, Any?>()
        for (parameter in constructor.parameters) {
            val name = parameter.name ?: continue
            val key = name.toKebabCase()
            val present = values.containsKey(key) || values.containsKey(name)
            if (!present) {
                when {
                    parameter.isOptional -> continue
                    parameter.type.isMarkedNullable -> arguments[parameter] = null
                    else -> {
                        warn("'$path' is missing '$key', skipping it")
                        return null
                    }
                }
                continue
            }
            val value = read(values[key] ?: values[name], parameter.type.javaType, "$path.$key")
            when {
                value != null -> arguments[parameter] = value
                parameter.isOptional -> continue
                parameter.type.isMarkedNullable -> arguments[parameter] = null
                else -> return null
            }
        }
        return try {
            constructor.callBy(arguments)
        } catch (error: Exception) {
            // an init { require(...) } block rejecting the values
            warn("'$path' isn't valid: ${(error.cause ?: error).message}")
            null
        }
    }

    /** Runs a Bukkit-type step, turning it off for good if this server's API is too old for it. */
    private fun bukkit(step: (BukkitValues) -> Any?): Any? {
        val values = bukkit ?: return BukkitValues.NOT_HANDLED
        return try {
            step(values)
        } catch (error: LinkageError) {
            bukkit = null
            BukkitValues.NOT_HANDLED
        }
    }

    private fun asMap(raw: Any?): Map<*, *>? = when (raw) {
        is ConfigurationSection -> raw.getValues(false)
        is Map<*, *> -> raw
        else -> null
    }

    private fun mismatch(raw: Any?, expected: String, path: String): Any? {
        warn("'$path' should be $expected, got ${raw ?: "nothing"}")
        return null
    }

    companion object {
        fun String.toKebabCase() = replace(Regex("([a-z0-9])([A-Z])"), "$1-$2").lowercase()
    }
}
