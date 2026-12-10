package me.jordanfails.unify.storage

import com.google.gson.Gson
import me.jordanfails.unify.Beta
import me.jordanfails.unify.UnifyCore
import org.bukkit.Bukkit
import org.bukkit.plugin.Plugin
import redis.clients.jedis.JedisPool
import redis.clients.jedis.JedisPoolConfig
import java.net.URI
import java.util.UUID

/**
 * Redis for plugins built on Unify: packets between servers plus raw access for caching. Every plugin
 * using the same URI shares one connection pool, and each plugin's messenger closes after it disables.
 *
 * ```kotlin
 * data class StaffChatPacket(val sender: String, val message: String) : RedisPacket
 *
 * val redis = UnifyRedis.connect(this, config.redisUri)
 * redis.handle<StaffChatPacket> { Bukkit.broadcast("[Staff] ${it.sender}: ${it.message}", "staff") }
 * redis.send(StaffChatPacket(player.name, text))
 * ```
 */
@Beta
object UnifyRedis {

    /** Random per boot, so a server can tell its own messages apart from everyone else's. */
    @JvmStatic
    val serverId: String = UUID.randomUUID().toString()

    private class SharedPool(val pool: JedisPool, val users: MutableSet<Plugin> = HashSet())

    private val pools = HashMap<String, SharedPool>()
    private val owned = HashMap<Plugin, MutableList<Pair<String, RedisMessenger>>>()

    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun connect(plugin: Plugin, uri: String, gson: Gson = Gson()): RedisMessenger {
        require(uri.isNotBlank()) { "Redis URI is blank" }
        val shared = pools.getOrPut(uri) {
            // Every messenger keeps one connection for its subscriptions, so leave room beyond Jedis' default of 8.
            SharedPool(JedisPool(JedisPoolConfig().apply { maxTotal = 32 }, URI.create(uri)))
        }
        shared.users += plugin
        val messenger = RedisMessenger(plugin, shared.pool, gson)
        owned.getOrPut(plugin) { ArrayList() } += uri to messenger
        return messenger
    }

    /** Released a tick after the disable so the plugin's own onDisable can still publish. */
    internal fun forgetPlugin(plugin: Plugin) {
        if (!hasConnections(plugin)) return
        Bukkit.getScheduler().runTask(UnifyCore.instance, Runnable { release(plugin) })
    }

    @Synchronized
    private fun hasConnections(plugin: Plugin) = plugin in owned

    @Synchronized
    private fun release(plugin: Plugin) {
        val mine = owned.remove(plugin) ?: return
        for ((uri, messenger) in mine) {
            messenger.close()
            val shared = pools[uri] ?: continue
            shared.users -= plugin
            if (shared.users.isEmpty()) {
                shared.pool.close()
                pools.remove(uri)
            }
        }
    }

    @Synchronized
    internal fun closeAll() {
        owned.keys.toList().forEach(::release)
    }
}
