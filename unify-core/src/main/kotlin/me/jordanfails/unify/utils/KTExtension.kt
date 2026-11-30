package me.jordanfails.unify.utils

import com.cryptomorin.xseries.XMaterial
import me.jordanfails.unify.UnifyCore
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Player

fun Player.sendMessage(text: Component) {
    UnifyCore.instance.audience!!.player(this).sendMessage(text)
}

fun String.toTitleCase(): String {
    if (this.isBlank()) return this
    return this
        .trim()
        // treat underscores, hyphens and multiple spaces as separators
        .split(Regex("[_\\-\\s]+"))
        .filter { it.isNotEmpty() }
        .joinToString(" ") { word ->
            val lower = word.lowercase()
            lower.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
}

fun String.fixPluralWithoutOriginal(): String {
    return if(this.endsWith("s")) {
        "'"
    }else {
        "'s"
    }
}

fun String.fixPlural(): String {
    return if(this.endsWith("s")) {
        "${this}'"
    }else {
        "${this}'s"
    }
}

fun XMaterial.get(): Material {
    return XSupport.resolve(this)
}

fun Location.toFastLocation(): FastLocation {
    return FastLocation(this)
}

fun FastLocation.toBukkitLocation(): Location {
    return Location(
        UnifyCore.instance.server.getWorld(worldName!!),
        x,
        y,
        z,
        yaw,
        pitch
    )
}