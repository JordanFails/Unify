package me.jordanfails.unify.storage

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import me.jordanfails.unify.Beta
import org.bukkit.Bukkit
import org.bukkit.plugin.Plugin
import redis.clients.jedis.Jedis
import redis.clients.jedis.JedisPool
import redis.clients.jedis.JedisPubSub
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.Consumer
import java.util.logging.Level

/**
 * One plugin's connection to Redis. Get one from [UnifyRedis.connect].
 *
 * There are two ways to talk to other servers:
 * - **Packets** ([send] and [handle]): define a class per message and Unify routes it by type. Start here.
 * - **Channels** ([publish] and [subscribe]): pick a channel name yourself, for when a packet class is overkill.
 */
@Beta
class RedisMessenger internal constructor(
    private val plugin: Plugin,
    private val pool: JedisPool,
    private val gson: Gson,
) {

    private class Handler<T>(val type: Class<T>, val includeSelf: Boolean, val async: Boolean, val action: Consumer<T>)

    // Channel name -> handlers, and packet class name -> handlers.
    private val channelHandlers = ConcurrentHashMap<String, CopyOnWriteArrayList<Handler<*>>>()
    private val packetHandlers = ConcurrentHashMap<String, CopyOnWriteArrayList<Handler<*>>>()

    private val channels = ConcurrentHashMap.newKeySet<String>()
    private val lock = Object()
    private var pubSub: JedisPubSub? = null
    private val requested = HashSet<String>()
    private var subscriber: Thread? = null

    @Volatile
    private var open = true

    // ---- Packets ----

    /** Sends [packet] to every server (this one included) that [handle]s its class. */
    fun send(packet: RedisPacket) {
        val data = JsonObject().apply {
            addProperty("type", packet.javaClass.name)
            add("packet", gson.toJsonTree(packet))
        }
        publish(PACKET_CHANNEL, data)
    }

    /**
     * Runs [handler] whenever any server sends a [T]. Handlers run on the main thread unless [async] is set.
     * Set [includeSelf] to false to ignore packets this server sent.
     */
    inline fun <reified T : RedisPacket> handle(
        includeSelf: Boolean = true,
        async: Boolean = false,
        noinline handler: (T) -> Unit,
    ) = handle(T::class.java, includeSelf, async, Consumer(handler))

    @JvmOverloads
    fun <T : RedisPacket> handle(type: Class<T>, includeSelf: Boolean = true, async: Boolean = false, handler: Consumer<T>) {
        packetHandlers.computeIfAbsent(type.name) { CopyOnWriteArrayList() } += Handler(type, includeSelf, async, handler)
        listen(PACKET_CHANNEL)
    }

    // ---- Channels ----

    /** Sends [message] as JSON to every server subscribed to [channel]. Never blocks the main thread. */
    fun publish(channel: String, message: Any) {
        val envelope = JsonObject().apply {
            addProperty("from", UnifyRedis.serverId)
            add("data", gson.toJsonTree(message))
        }.toString()
        // A disabling plugin can't schedule tasks, and a shutdown message is worth the short wait.
        if (plugin.isEnabled) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, Runnable { withConnection { it.publish(channel, envelope) } })
        } else {
            withConnection { it.publish(channel, envelope) }
        }
    }

    /**
     * Runs [handler] for every [T] published on [channel] by any server. Handlers run on the main thread
     * unless [async] is set. Set [includeSelf] to false to skip messages this server published.
     */
    inline fun <reified T> subscribe(
        channel: String,
        includeSelf: Boolean = true,
        async: Boolean = false,
        noinline handler: (T) -> Unit,
    ) = subscribe(channel, T::class.java, includeSelf, async, Consumer(handler))

    @JvmOverloads
    fun <T> subscribe(channel: String, type: Class<T>, includeSelf: Boolean = true, async: Boolean = false, handler: Consumer<T>) {
        require(channel != PACKET_CHANNEL) { "$PACKET_CHANNEL is reserved for packets; use handle() instead" }
        channelHandlers.computeIfAbsent(channel) { CopyOnWriteArrayList() } += Handler(type, includeSelf, async, handler)
        listen(channel)
    }

    /** Borrows a connection for raw commands (caching, counters). Blocks, so stay off the main thread. */
    fun <R> withConnection(action: (Jedis) -> R): R = pool.resource.use(action)

    internal fun close() {
        open = false
        synchronized(lock) {
            runCatching { pubSub?.takeIf { it.isSubscribed }?.unsubscribe() }
        }
        subscriber?.interrupt()
    }

    // ---- Receiving ----

    private fun dispatch(channel: String, raw: String) {
        val envelope = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: return
        val fromSelf = envelope.get("from")?.asString == UnifyRedis.serverId
        val data = envelope.get("data") ?: return

        if (channel == PACKET_CHANNEL) {
            val packet = data as? JsonObject ?: return
            val type = packet.get("type")?.asString ?: return
            run(packetHandlers[type], packet.get("packet"), fromSelf, type)
        } else {
            run(channelHandlers[channel], data, fromSelf, channel)
        }
    }

    private fun run(handlers: List<Handler<*>>?, data: JsonElement?, fromSelf: Boolean, name: String) {
        for (handler in handlers.orEmpty()) {
            if (fromSelf && !handler.includeSelf) continue
            if (handler.async) deliver(handler, data, name)
            else if (plugin.isEnabled) Bukkit.getScheduler().runTask(plugin, Runnable { deliver(handler, data, name) })
        }
    }

    private fun <T> deliver(handler: Handler<T>, data: JsonElement?, name: String) {
        try {
            handler.action.accept(gson.fromJson(data, handler.type))
        } catch (error: Exception) {
            plugin.logger.log(Level.SEVERE, "[Unify] Redis handler for '$name' failed", error)
        }
    }

    // ---- Subscription thread ----

    private fun listen(channel: String) {
        check(open) { "This Redis messenger is closed" }
        if (!channels.add(channel)) return
        synchronized(lock) {
            if (subscriber == null) startSubscriber()
            subscribeNow(channel)
        }
    }

    // Caller holds the lock. Channels added before the connection is up are picked up in onSubscribe.
    private fun subscribeNow(channel: String) {
        val current = pubSub ?: return
        if (channel in requested || !current.isSubscribed) return
        runCatching { current.subscribe(channel) }.onSuccess { requested += channel }
    }

    private fun startSubscriber() {
        subscriber = Thread({ subscribeLoop() }, "Unify Redis (${plugin.name})").apply {
            isDaemon = true
            start()
        }
    }

    private fun subscribeLoop() {
        while (open) {
            val current = object : JedisPubSub() {
                override fun onMessage(channel: String, message: String) = dispatch(channel, message)

                override fun onSubscribe(channel: String, subscribedChannels: Int) = synchronized(lock) {
                    channels.filter { it !in requested }.forEach(::subscribeNow)
                }
            }
            val initial = synchronized(lock) {
                pubSub = current
                requested.clear()
                requested += channels
                requested.toTypedArray()
            }
            try {
                pool.resource.use { it.subscribe(current, *initial) }
            } catch (error: Exception) {
                if (!open) return
                plugin.logger.log(Level.WARNING, "[Unify] Lost Redis subscription, retrying in 3 seconds", error)
                try {
                    Thread.sleep(3000)
                } catch (interrupted: InterruptedException) {
                    return
                }
            }
        }
    }

    companion object {
        /** Every packet travels on this one channel; its class name decides which handlers run. */
        const val PACKET_CHANNEL = "unify:packets"
    }
}
