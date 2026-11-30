package me.jordanfails.unify.utils

import org.bukkit.Bukkit
import org.bukkit.inventory.ItemStack
import org.bukkit.util.io.BukkitObjectInputStream
import org.bukkit.util.io.BukkitObjectOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.logging.Level

object ItemSerialization {
    // Core also runs on Bukkit versions without Paper's item byte API.
    private val paperDeserializer by lazy {
        try {
            ItemStack::class.java.getMethod("deserializeBytes", ByteArray::class.java)
        } catch (_: NoSuchMethodException) {
            null
        }
    }

    @JvmStatic
    fun serialize(item: ItemStack?): String? {
        try {
            ByteArrayOutputStream().use { io ->
                BukkitObjectOutputStream(io).use { os ->
                    os.writeObject(item)
                    os.flush()

                    val serializedObject: ByteArray = io.toByteArray()
                    return Base64.getEncoder().encodeToString(serializedObject)
                }
            }
        } catch (e: IOException) {
            e.printStackTrace()
            return null
        }
    }

    @JvmStatic
    fun deserialize(serialized: String?): ItemStack? {
        if (serialized == null) return null
        return try {
            val bytes = Base64.getDecoder().decode(serialized)
            if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                val deserialize = checkNotNull(paperDeserializer) { "Paper's item byte API is unavailable" }
                deserialize.invoke(null, bytes) as ItemStack
            } else {
                ByteArrayInputStream(bytes).use { inputStream ->
                    BukkitObjectInputStream(inputStream).use { objectInputStream ->
                        objectInputStream.readObject() as ItemStack?
                    }
                }
            }
        } catch (failure: Exception) {
            Bukkit.getLogger().log(Level.WARNING, "Could not deserialize a stored item", failure)
            null
        }
    }
}
