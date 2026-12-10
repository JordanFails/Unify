package me.jordanfails.unify.storage

import me.jordanfails.unify.Beta

/**
 * Something one server sends to the others with [RedisMessenger.send]. A packet is a plain class; its fields
 * travel as JSON. The sending and receiving servers must both have the same class (same package and name),
 * so keep packets in a module that every plugin on the network shares.
 *
 * ```kotlin
 * data class StaffChatPacket(val sender: String, val message: String) : RedisPacket
 *
 * redis.handle<StaffChatPacket> { packet ->
 *     Bukkit.broadcast("&b[Staff] ${packet.sender}: ${packet.message}".colorize(), "staff.chat")
 * }
 * redis.send(StaffChatPacket(player.name, "hello"))
 * ```
 */
@Beta
interface RedisPacket
