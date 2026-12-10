package me.jordanfails.unify.network

import me.jordanfails.unify.Beta
import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.config.UnifyConfig
import me.jordanfails.unify.plugin.guarded
import me.jordanfails.unify.storage.RedisMessenger
import me.jordanfails.unify.storage.RedisPacket
import me.jordanfails.unify.storage.UnifyRedis
import org.bukkit.Bukkit
import org.bukkit.plugin.Plugin
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Consumer

/**
 * Packets between servers, shared by every plugin on Unify. The server owner sets Redis up once in Unify's
 * config.yml (`network.redis-uri`); plugins only send and handle. With no URI, a packet is handled on this
 * server only, so plugins work the same with or without a network.
 *
 * ```kotlin
 * data class StaffChatPacket(val server: String, val sender: String, val message: String) : RedisPacket
 *
 * // onEnable
 * UnifyNetwork.handle<StaffChatPacket>(this) { packet -> ... }
 *
 * // anywhere
 * UnifyNetwork.send(StaffChatPacket(UnifyNetwork.serverName, player.name, text))
 * ```
 *
 * Handlers run on the main thread, on every server, including the one that sent the packet.
 */
@Beta
object UnifyNetwork {

    private var redis: RedisMessenger? = null

    // Packet type -> plugin -> handler. Each plugin gets one handler per type, so re-registering replaces it.
    private val handlers = ConcurrentHashMap<Class<*>, ConcurrentHashMap<Plugin, (RedisPacket) -> Unit>>()

    /** This server's name from `network.server-name`, for showing staff where something happened. */
    @JvmStatic
    var serverName: String = "server"
        private set

    /** True when packets reach other servers; false when they only run here. */
    @JvmStatic
    val isConnected: Boolean get() = redis != null

    inline fun <reified T : RedisPacket> handle(plugin: Plugin, noinline handler: (T) -> Unit) =
        handle(plugin, T::class.java, Consumer(handler))

    @JvmStatic
    fun <T : RedisPacket> handle(plugin: Plugin, type: Class<T>, handler: Consumer<T>) {
        var firstForType = false
        val byPlugin = handlers.computeIfAbsent(type) { firstForType = true; ConcurrentHashMap() }
        byPlugin[plugin] = { handler.accept(type.cast(it)) }
        if (firstForType) redis?.handle(type, handler = Consumer<T> { deliver(it) })
    }

    @JvmStatic
    fun send(packet: RedisPacket) {
        val redis = redis
        when {
            redis != null -> redis.send(packet)
            Bukkit.isPrimaryThread() -> deliver(packet)
            else -> Bukkit.getScheduler().runTask(UnifyCore.instance, Runnable { deliver(packet) })
        }
    }

    /** " &8(hub)" for something that happened on another server, empty for this one. */
    @JvmStatic
    fun origin(server: String): String = if (server == serverName) "" else " &8($server)"

    private fun deliver(packet: RedisPacket) {
        handlers[packet.javaClass]?.forEach { (plugin, handler) ->
            if (plugin.isEnabled) plugin.guarded("handle ${packet.javaClass.simpleName}") { handler(packet) }
        }
    }

    internal fun enable(core: UnifyCore) {
        serverName = UnifyConfig.Network.serverName.get()
        val uri = UnifyConfig.Network.redisUri.get()
        if (uri.isBlank()) {
            core.logger.info("No network.redis-uri set, so network packets stay on this server.")
            return
        }
        redis = core.guarded("connect to Redis") { UnifyRedis.connect(core, uri) }
        if (redis != null) core.logger.info("Joined the network as $serverName.")
    }

    internal fun forgetPlugin(plugin: Plugin) {
        handlers.values.forEach { it.remove(plugin) }
    }
}
