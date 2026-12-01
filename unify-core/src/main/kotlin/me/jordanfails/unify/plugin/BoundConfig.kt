package me.jordanfails.unify.plugin

import me.jordanfails.unify.Beta
import org.bukkit.configuration.InvalidConfigurationException
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.Plugin
import java.io.File
import java.io.IOException
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/**
 * Keeps a [ConfigFile] object's `var` properties in sync with its YAML file. Besides plain values,
 * properties can be enums, lists/sets/maps and Kotlin data classes; see [ConfigCodec].
 */
@Beta
internal class BoundConfig(private val plugin: Plugin, cls: Class<*>) {
    private val file = File(plugin.dataFolder, cls.getAnnotation(ConfigFile::class.java).name)

    // Kotlin stores an object's properties as static fields; `val`s are final and can't be loaded.
    private val fields: List<Field>

    // Captured once so a key deleted from the file gets its original default back, not the last loaded value.
    private val defaults: Map<Field, Any?>

    private val codec = ConfigCodec { plugin.logger.warning("[Unify] ${file.name}: $it") }

    init {
        PluginScanner.instanceOf(cls) // runs the object's initializer so defaults are set
        val properties = cls.declaredFields.filter {
            Modifier.isStatic(it.modifiers) && !it.isSynthetic && it.name != "INSTANCE" && '$' !in it.name
        }
        properties.filter { Modifier.isFinal(it.modifiers) }.forEach {
            plugin.logger.warning("[Unify] ${cls.simpleName}.${it.name} is a val; make it a var so it loads from ${file.name}")
        }
        fields = properties.filterNot { Modifier.isFinal(it.modifiers) }.onEach { it.isAccessible = true }
        defaults = fields.associateWith { it.get(null) }
    }

    /** Never writes over a file it couldn't parse, so an operator's typo can't wipe their settings. */
    fun load() {
        val yaml = YamlConfiguration()
        if (file.exists()) {
            try {
                yaml.load(file)
            } catch (error: InvalidConfigurationException) {
                plugin.logger.severe("[Unify] ${file.name} has invalid YAML, keeping current values: ${error.message}")
                return
            } catch (error: IOException) {
                plugin.logger.severe("[Unify] Could not read ${file.name}, keeping current values: ${error.message}")
                return
            }
        }

        var addedDefaults = !file.exists()
        for (field in fields) {
            val key = with(ConfigCodec) { field.name.toKebabCase() }
            val default = defaults[field]
            if (!yaml.contains(key)) {
                yaml.set(key, codec.write(default))
                field.set(null, default)
                addedDefaults = true
                continue
            }
            val value = codec.read(yaml.get(key), field.genericType, key)
            if (value == null) {
                plugin.logger.warning("[Unify] Keeping the current '$key' in ${file.name}")
                continue
            }
            field.set(null, value)
        }

        if (addedDefaults) {
            file.parentFile.mkdirs()
            yaml.save(file)
        }
    }

}
