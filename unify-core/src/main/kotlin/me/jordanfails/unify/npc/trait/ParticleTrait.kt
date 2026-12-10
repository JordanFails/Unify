package me.jordanfails.unify.npc.trait

import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.protocol.particle.Particle
import com.github.retrooper.packetevents.protocol.particle.data.ParticleDustData
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes
import com.github.retrooper.packetevents.util.Vector3d
import com.github.retrooper.packetevents.util.Vector3f
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerParticle
import me.jordanfails.unify.npc.NPCRegistry
import me.jordanfails.unify.npc.NpcRenderer
import me.jordanfails.unify.packet.Packets
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.entity.Player
import org.bukkit.Color
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Coloured dust drawn around the NPC. Cloud styles (orbit, aura, fireflies) pick one of [colors]
 * at random per particle so they blend; shaped styles run them as a gradient along the shape.
 */
class ParticleTrait : Trait("particles") {

    enum class Style {
        /** Two clouds circling the body at waist height. */
        ORBIT,

        /** A spinning ring above the head. */
        HALO,

        /** A loose cloud around the whole body. */
        AURA,

        /** Two strands twisting around the body from feet to head. */
        HELIX,

        /** Rings that spread out across the ground from the NPC's feet. */
        RIPPLE,

        /** A small spiked crown floating above the head. */
        CROWN,

        /** Feathered wings on the back that slowly beat. */
        WINGS,

        /** A few motes that drift lazily around the body. */
        FIREFLIES,
    }

    var style: Style = Style.ORBIT
        private set

    var colors: List<Color> = listOf(Color.fromRGB(0xAF52DE))
        private set

    /** 1.0 is normal; 2.0 twice as fast, 0.5 half. Aura gets denser instead, since it doesn't travel. */
    var speed: Double = 1.0
        private set

    // Animation time in ticks, scaled by speed, so changing speed never makes the effect jump.
    private var phase = 0.0

    private class Mote(var x: Double, var y: Double, var z: Double, val color: Color) {
        var vx = 0.0
        var vy = 0.0
        var vz = 0.0
    }

    private var motes: List<Mote> = emptyList()

    override val isTicking: Boolean
        get() = true

    fun set(style: Style, colors: List<Color>) {
        require(colors.isNotEmpty()) { "At least one colour is needed" }
        this.style = style
        this.colors = colors
        motes = emptyList()
        NPCRegistry.save()
    }

    fun setSpeed(value: Double) {
        speed = value.coerceIn(MIN_SPEED, MAX_SPEED)
        NPCRegistry.save()
    }

    override fun onTick() {
        if (!npc.isSpawned()) return
        val viewers = NpcRenderer.viewers(npc)
        val start = phase
        phase += TICK_STEP * speed
        if (viewers.isEmpty()) return
        val base = npc.location

        when (style) {
            Style.ORBIT -> {
                // Sub-steps fill the gap between the registry's 10 Hz ticks, so fast orbits stay a trail, not dots.
                val steps = ceil(TICK_STEP * speed).toInt().coerceIn(1, 6)
                for (step in 0 until steps) {
                    val t = start + (phase - start) * step / steps
                    val y = base.y + 0.9
                    for (side in 0..1) {
                        val angle = t * 0.16 + side * PI
                        repeat(3) {
                            dust(viewers, base.x + cos(angle) * 0.8 + jitter(), y + jitter(), base.z + sin(angle) * 0.8 + jitter())
                        }
                    }
                }
            }
            Style.HALO -> {
                val spin = phase * 0.05
                for (i in 0 until 14) {
                    val angle = spin + i * (2 * PI / 14)
                    dust(viewers, base.x + cos(angle) * 0.45, base.y + 2.25, base.z + sin(angle) * 0.45)
                }
            }
            Style.AURA -> repeat((6 * speed).roundToInt().coerceIn(1, 24)) {
                val angle = Random.nextDouble(2 * PI)
                val radius = Random.nextDouble(0.35, 0.75)
                dust(viewers, base.x + cos(angle) * radius, base.y + Random.nextDouble(0.1, 2.0), base.z + sin(angle) * radius)
            }
            Style.HELIX -> {
                val points = 13
                for (strand in 0..1) {
                    for (i in 0 until points) {
                        val f = i / (points - 1.0)
                        // One and a quarter turns over the body's height, so the strands read as a twist, not stripes.
                        val angle = f * 2.5 * PI + phase * 0.1 + strand * PI
                        dust(viewers, base.x + cos(angle) * 0.6, base.y + 0.1 + f * 1.9, base.z + sin(angle) * 0.6, gradient(f), FINE)
                    }
                }
            }
            Style.RIPPLE -> {
                val life = 32.0
                for (ring in 0..1) {
                    val f = ((phase + ring * life / 2) % life) / life
                    // Dropped just before it would loop, so each ring vanishes at the edge instead of snapping back.
                    if (f > 0.92) continue
                    val radius = 0.25 + f * 1.3
                    val points = (12 + radius * 14).toInt()
                    for (i in 0 until points) {
                        val angle = i * 2 * PI / points
                        dust(viewers, base.x + cos(angle) * radius, base.y + 0.08, base.z + sin(angle) * radius, gradient(f), FINE)
                    }
                }
            }
            Style.CROWN -> {
                val spin = phase * 0.025
                val y = base.y + 1.9
                val radius = 0.27
                for (i in 0 until 16) {
                    val angle = spin + i * 2 * PI / 16
                    dust(viewers, base.x + cos(angle) * radius, y, base.z + sin(angle) * radius, gradient(0.0), FINE)
                }
                for (spike in 0 until 5) {
                    val angle = spin + spike * 2 * PI / 5
                    for (step in 1..3) {
                        val f = step / 3.0
                        // Spikes lean in slightly toward their tips, like a real crown's points.
                        val r = radius - f * 0.05
                        dust(viewers, base.x + cos(angle) * r, y + f * 0.18, base.z + sin(angle) * r, gradient(f), FINE)
                    }
                }
            }
            Style.WINGS -> wings(viewers, base)
            Style.FIREFLIES -> fireflies(viewers, base)
        }
    }

    private fun wings(viewers: List<Player>, base: org.bukkit.Location) {
        val yaw = Math.toRadians(base.yaw.toDouble())
        val forwardX = -sin(yaw)
        val forwardZ = cos(yaw)
        val rightX = -cos(yaw)
        val rightZ = -sin(yaw)
        val rootX = base.x - forwardX * 0.28
        val rootZ = base.z - forwardZ * 0.28
        val rootY = base.y + 1.25
        // How far the wings sweep back from flat; the beat is a slow, shallow swing around that.
        val sweep = 0.45 + sin(phase * 0.12) * 0.22

        for (side in listOf(-1.0, 1.0)) {
            for ((out, up, along) in WING_SHAPE) {
                val across = out * cos(sweep) * side
                val back = out * sin(sweep)
                dust(
                    viewers,
                    rootX + rightX * across - forwardX * back,
                    rootY + up,
                    rootZ + rightZ * across - forwardZ * back,
                    gradient(along), FINE,
                )
            }
        }
    }

    private fun fireflies(viewers: List<Player>, base: org.bukkit.Location) {
        if (motes.isEmpty()) {
            motes = List(7) {
                val angle = Random.nextDouble(2 * PI)
                Mote(cos(angle) * 0.6, Random.nextDouble(0.3, 1.9), sin(angle) * 0.6, colors.random())
            }
        }
        val pace = 0.012 * speed
        for (mote in motes) {
            mote.vx = (mote.vx + Random.nextDouble(-pace, pace)) * 0.94
            mote.vy = (mote.vy + Random.nextDouble(-pace, pace) * 0.6) * 0.94
            mote.vz = (mote.vz + Random.nextDouble(-pace, pace)) * 0.94
            // A soft pull back inside the body's space keeps them close without hitting a hard wall.
            val distance = kotlin.math.sqrt(mote.x * mote.x + mote.z * mote.z)
            if (distance > 0.85) {
                mote.vx -= mote.x / distance * pace
                mote.vz -= mote.z / distance * pace
            }
            if (mote.y < 0.25) mote.vy += pace
            if (mote.y > 2.05) mote.vy -= pace
            mote.x += mote.vx * TICK_STEP
            mote.y += mote.vy * TICK_STEP
            mote.z += mote.vz * TICK_STEP
            dust(viewers, base.x + mote.x, base.y + mote.y, base.z + mote.z, mote.color, 0.8f)
        }
    }

    /** A point [fraction] of the way through [colors], blended between neighbours. */
    private fun gradient(fraction: Double): Color {
        if (colors.size == 1) return colors[0]
        val scaled = fraction.coerceIn(0.0, 1.0) * (colors.size - 1)
        val index = scaled.toInt().coerceAtMost(colors.size - 2)
        val mix = scaled - index
        val from = colors[index]
        val to = colors[index + 1]
        fun channel(a: Int, b: Int) = (a + (b - a) * mix).roundToInt().coerceIn(0, 255)
        return Color.fromRGB(channel(from.red, to.red), channel(from.green, to.green), channel(from.blue, to.blue))
    }

    private fun jitter() = Random.nextDouble(-0.12, 0.12)

    private fun dust(viewers: List<Player>, x: Double, y: Double, z: Double, color: Color = colors.random(), size: Float = 1f) {
        val packet = if (Packets.atLeast(ServerVersion.V_1_13)) {
            WrapperPlayServerParticle(
                Particle(ParticleTypes.DUST, ParticleDustData(size, color.red / 255f, color.green / 255f, color.blue / 255f)),
                false, Vector3d(x, y, z), Vector3f.zero(), 0f, 1,
            )
        } else {
            // Before 1.13 dust is coloured through the offset with a count of 0, and has no size. The
            // client reads a red of exactly 0 as full red, so it gets nudged above 0.
            val offset = Vector3f((color.red / 255f).coerceAtLeast(0.0001f), color.green / 255f, color.blue / 255f)
            WrapperPlayServerParticle(
                Particle(ParticleTypes.DUST, ParticleDustData(1f, 0f, 0f, 0f)),
                false, Vector3d(x, y, z), offset, 1f, 0,
            )
        }
        viewers.forEach { Packets.send(it, packet) }
    }

    override fun save(section: ConfigurationSection) {
        section.set("style", style.name.lowercase())
        section.set("colors", colors.map(ParticleColors::toHex))
        section.set("speed", speed)
    }

    override fun load(section: ConfigurationSection) {
        style = section.getString("style")?.let { runCatching { Style.valueOf(it.uppercase()) }.getOrNull() } ?: Style.ORBIT
        colors = section.getStringList("colors").mapNotNull(ParticleColors::parse).ifEmpty { colors }
        speed = section.getDouble("speed", 1.0).coerceIn(MIN_SPEED, MAX_SPEED)
    }

    private companion object {
        const val TICK_STEP = 2L // matches NPCRegistry's trait tick rate
        const val MIN_SPEED = 0.1
        const val MAX_SPEED = 5.0

        /** Smaller dust for shapes, so lines read crisp instead of blobby. */
        const val FINE = 0.7f

        /**
         * One wing seen from behind as (out from the spine, up from the shoulders, root-to-tip 0..1):
         * an arched top edge, with feathers hanging from it that shorten toward the tip.
         */
        val WING_SHAPE: List<Triple<Double, Double, Double>> = buildList {
            fun edge(u: Double) = 0.15 + u * 1.15 to 0.05 + sin(u * PI * 0.85) * 0.55 - u * u * 0.2
            for (i in 0..10) {
                val u = i / 10.0
                val (x, y) = edge(u)
                add(Triple(x, y, u))
            }
            for (u in listOf(0.3, 0.5, 0.7, 0.88)) {
                val (x, y) = edge(u)
                val length = 0.85 - 0.45 * u
                val angle = Math.toRadians(-62 - 12 * u)
                for (step in 1..4) {
                    val t = step / 4.0
                    add(Triple(x + cos(angle) * length * t * 0.55, y + sin(angle) * length * t, u))
                }
            }
        }
    }
}

/** Colour names, `&` codes and hex values accepted by `/npc particles`. */
object ParticleColors {

    private val named = mapOf(
        "red" to 0xFF3B30, "orange" to 0xFF9500, "yellow" to 0xFFCC00, "lime" to 0x7CFC00,
        "green" to 0x34C759, "mint" to 0x00C7BE, "teal" to 0x30B0C7, "cyan" to 0x32ADE6,
        "aqua" to 0x55FFFF, "blue" to 0x007AFF, "indigo" to 0x5856D6, "purple" to 0xAF52DE,
        "magenta" to 0xFF00FF, "pink" to 0xFF2D55, "brown" to 0xA2845E, "gold" to 0xFFAA00,
        "white" to 0xFFFFFF, "gray" to 0x8E8E93, "grey" to 0x8E8E93, "black" to 0x1C1C1E,
    )

    // Minecraft's chat palette, so "&5" matches the purple used in names and holograms.
    private val codes = mapOf(
        '0' to 0x000000, '1' to 0x0000AA, '2' to 0x00AA00, '3' to 0x00AAAA, '4' to 0xAA0000,
        '5' to 0xAA00AA, '6' to 0xFFAA00, '7' to 0xAAAAAA, '8' to 0x555555, '9' to 0x5555FF,
        'a' to 0x55FF55, 'b' to 0x55FFFF, 'c' to 0xFF5555, 'd' to 0xFF55FF, 'e' to 0xFFFF55, 'f' to 0xFFFFFF,
    )

    private val rainbow = listOf("red", "orange", "yellow", "green", "blue", "purple")

    val names: Set<String> get() = named.keys + "rainbow"

    /** One colour from a name, `&5`, or `#AF52DE`. Null when it isn't recognised. */
    fun parse(input: String): Color? {
        val value = input.trim().lowercase()
        named[value]?.let { return Color.fromRGB(it) }
        if (value.length == 2 && value[0] == '&') codes[value[1]]?.let { return Color.fromRGB(it) }
        val hex = value.removePrefix("#")
        if (hex.length == 6) hex.toIntOrNull(16)?.let { return Color.fromRGB(it) }
        return null
    }

    /** Every colour in a space or comma separated list. `rainbow` adds six. Returns the unknown words too. */
    fun parseAll(input: String): Pair<List<Color>, List<String>> {
        val words = input.split(' ', ',').filter(String::isNotBlank)
            .flatMap { if (it.equals("rainbow", ignoreCase = true)) rainbow else listOf(it) }
        val colors = words.mapNotNull(::parse)
        return colors to words.filter { parse(it) == null }
    }

    fun toHex(color: Color): String = "#%06X".format(color.asRGB())
}
