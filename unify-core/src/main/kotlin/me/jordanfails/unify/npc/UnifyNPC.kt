package me.jordanfails.unify.npc

import me.jordanfails.unify.UnifyCore
import me.jordanfails.unify.npc.event.NPCDespawnEvent
import me.jordanfails.unify.npc.event.NPCLeftClickEvent
import me.jordanfails.unify.npc.event.NPCRightClickEvent
import me.jordanfails.unify.npc.event.NPCSpawnEvent
import me.jordanfails.unify.npc.trait.Trait
import me.jordanfails.unify.npc.trait.TraitRegistry
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.EntityType
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A single NPC: an identity, a place in the world, and a bag of [Trait]s that give it behaviour.
 *
 * The body is drawn with packets by [NpcRenderer], so it only exists on the clients of nearby
 * players. [uuid] and [id] are stable for the NPC's whole persisted life, while [entityUuid] is the
 * client-side body's UUID and changes on every respawn. Anything that needs to remember an NPC
 * across a restart must key on [id], never on [entityUuid].
 */
class UnifyNPC internal constructor(
    val id: String,
    val uuid: UUID,
    entityType: EntityType,
    location: Location,
) {

    /**
     * The entity type the body is built from. Changing it rebuilds the body, since no server
     * version can convert an entity in place.
     */
    var entityType: EntityType = entityType
        private set

    /** Where the body sits. Cloned on read and write so callers cannot mutate it behind our back. */
    var location: Location = location.clone()
        private set
        get() = field.clone()

    /** Players further than this many blocks away don't get the body at all. Saved with the NPC. */
    var viewDistance: Double = DEFAULT_VIEW_DISTANCE
        set(value) {
            field = value.coerceIn(8.0, 128.0)
            NPCRegistry.save()
            NpcRenderer.tick(this)
        }

    /**
     * Runtime-only rule for who can see this NPC, checked as players move around. Use it for quest
     * or rank NPCs: `npc.visibleTo = { it.hasPermission("vip") }`. Not persisted.
     */
    var visibleTo: ((Player) -> Boolean)? = null
        set(value) {
            field = value
            NpcRenderer.tick(this)
        }

    private val traits = ConcurrentHashMap<Class<out Trait>, Trait>()
    private val clickCooldowns = ConcurrentHashMap<UUID, Long>()
    private val hiddenFrom = ConcurrentHashMap.newKeySet<UUID>()

    /** UUID of the client-side body, or null while despawned. */
    @Volatile
    var entityUuid: UUID? = null
        private set

    /** Runtime-only click handler, not persisted. Set by other plugins via [NPCRegistry.registerAction]. */
    @Volatile
    internal var runtimeAction: NPCAction? = null

    /**
     * Saved data for traits whose type isn't registered right now (its plugin hasn't enabled yet, or
     * has disabled). Written back on save so the data survives until the trait is registered again.
     */
    internal val pendingTraits = ConcurrentHashMap<String, Map<String, Any?>>()

    // ── Lifecycle ───────────────────────────────────────────────────────────

    /** True while the NPC has a body. Players only see it when they're in range. */
    fun isSpawned(): Boolean = entityUuid != null

    /**
     * Creates the body, replacing any existing one, so this doubles as the rebuild path for
     * entity-type changes. Returns false when the world isn't loaded or the type can't be drawn;
     * the NPC stays registered either way, so nothing about it is lost.
     */
    fun spawn(): Boolean {
        despawn(NPCDespawnEvent.Reason.RESPAWN)

        if (location.world == null) {
            UnifyCore.instance.logger.warning("NPC '$id' has no loaded world; leaving it despawned.")
            return false
        }
        if (!NpcRenderer.supports(entityType)) {
            UnifyCore.instance.logger.warning("NPC '$id' can't be drawn as ${entityType.name}; only players and living entities can.")
            return false
        }

        entityUuid = NpcRenderer.spawn(this)

        traits.values.forEach { trait ->
            runCatching { trait.onSpawn() }
                .onFailure { logTraitFailure(trait, "onSpawn", it) }
        }

        Bukkit.getPluginManager().callEvent(NPCSpawnEvent(this))
        return true
    }

    /** Removes the body. No-op when already despawned. */
    fun despawn(reason: NPCDespawnEvent.Reason = NPCDespawnEvent.Reason.REQUESTED) {
        if (entityUuid == null) return

        Bukkit.getPluginManager().callEvent(NPCDespawnEvent(this, reason))

        traits.values.forEach { trait ->
            runCatching { trait.onDespawn() }
                .onFailure { logTraitFailure(trait, "onDespawn", it) }
        }

        NpcRenderer.despawn(this)
        entityUuid = null
        clickCooldowns.clear()
    }

    /** Moves the NPC. Viewers see it glide there; players who are now out of range stop seeing it. */
    fun teleport(destination: Location) {
        location = destination.clone()
        if (!isSpawned()) return
        NpcRenderer.teleport(this)
        traits.values.forEach { trait ->
            runCatching { trait.onMove() }.onFailure { logTraitFailure(trait, "onMove", it) }
        }
    }

    /** Hides the NPC (and its name and hologram) from [player] until [show] or a restart. */
    fun hide(player: Player) {
        hiddenFrom += player.uniqueId
        NpcRenderer.tick(this)
    }

    fun show(player: Player) {
        hiddenFrom -= player.uniqueId
        NpcRenderer.tick(this)
    }

    /** Whether [player] is allowed to see this NPC, ignoring distance. */
    fun canSee(player: Player): Boolean {
        if (player.uniqueId in hiddenFrom) return false
        val rule = visibleTo ?: return true
        return runCatching { rule(player) }
            .onFailure { UnifyCore.instance.logger.warning("NPC '$id' visibility rule failed: ${it.message}") }
            .getOrDefault(false)
    }

    /** Changes the body's entity type, rebuilding it if spawned. */
    fun setEntityType(type: EntityType) {
        if (type == entityType) return
        entityType = type
        if (isSpawned()) spawn()
    }

    // ── Traits ──────────────────────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    fun <T : Trait> getTrait(type: Class<T>): T? = traits[type] as? T

    fun hasTrait(type: Class<out Trait>): Boolean = traits.containsKey(type)

    /** All attached traits, in no particular order. */
    fun traits(): Collection<Trait> = traits.values.toList()

    /**
     * Returns the attached trait of [type], creating and attaching it if absent.
     *
     * The type must be registered with [TraitRegistry]; an unregistered type throws, because a
     * trait we cannot name is a trait we cannot persist, and silently dropping it at save time
     * would be much harder to diagnose than failing here.
     */
    fun <T : Trait> getOrAddTrait(type: Class<T>): T {
        getTrait(type)?.let { return it }
        val created = TraitRegistry.create(type)
            ?: throw IllegalArgumentException("Trait ${type.name} is not registered with TraitRegistry")
        attach(created)
        return created
    }

    /** Attaches [trait], replacing any existing trait of the same type. */
    fun addTrait(trait: Trait) {
        removeTrait(trait.javaClass)
        attach(trait)
    }

    fun removeTrait(type: Class<out Trait>) {
        val removed = traits.remove(type) ?: return
        if (isSpawned()) {
            runCatching { removed.onDespawn() }.onFailure { logTraitFailure(removed, "onDespawn", it) }
        }
        runCatching { removed.onRemove() }.onFailure { logTraitFailure(removed, "onRemove", it) }
    }

    private fun attach(trait: Trait) {
        trait.npc = this
        traits[trait.javaClass] = trait
        runCatching { trait.onAttach() }.onFailure { logTraitFailure(trait, "onAttach", it) }
        // A trait added to an already-spawned NPC still needs its spawn hook, or it would sit
        // inert until the next restart.
        if (isSpawned()) {
            runCatching { trait.onSpawn() }.onFailure { logTraitFailure(trait, "onSpawn", it) }
        }
    }

    /** Ticks every trait that asked to be ticked. Driven by [NPCRegistry]'s single shared task. */
    internal fun tick() {
        for (trait in traits.values) {
            if (!trait.isTicking) continue
            runCatching { trait.onTick() }.onFailure { logTraitFailure(trait, "onTick", it) }
        }
    }

    // ── Interaction ─────────────────────────────────────────────────────────

    internal fun handleRightClick(player: Player) {
        if (!allowClick(player.uniqueId)) return

        val event = NPCRightClickEvent(this, player)
        Bukkit.getPluginManager().callEvent(event)
        if (event.isCancelled) return

        traits.values.forEach { trait ->
            runCatching { trait.onRightClick(player) }
                .onFailure { logTraitFailure(trait, "onRightClick", it) }
        }

        runtimeAction?.let { action ->
            runCatching { action.execute(player, this) }
                .onFailure { UnifyCore.instance.logger.warning("NPC '$id' runtime action failed: ${it.message}") }
        }
    }

    internal fun handleLeftClick(player: Player) {
        if (!allowClick(player.uniqueId)) return

        val event = NPCLeftClickEvent(this, player)
        Bukkit.getPluginManager().callEvent(event)
        if (event.isCancelled) return

        traits.values.forEach { trait ->
            runCatching { trait.onLeftClick(player) }
                .onFailure { logTraitFailure(trait, "onLeftClick", it) }
        }
    }

    /** Tells traits that [player] started or stopped seeing the body. Called by [NpcRenderer]. */
    internal fun updateViewer(player: Player, canSee: Boolean) {
        traits.values.forEach { trait ->
            runCatching { trait.onViewerUpdate(player, canSee) }
                .onFailure { logTraitFailure(trait, "onViewerUpdate", it) }
        }
    }

    /**
     * Debounces clicks per player. A single right-click arrives as both an interact and an
     * interact-at packet, so without this every click would fire the NPC's action twice.
     */
    private fun allowClick(playerUuid: UUID): Boolean {
        val now = System.currentTimeMillis()
        if (now < (clickCooldowns[playerUuid] ?: 0L)) return false
        clickCooldowns[playerUuid] = now + CLICK_COOLDOWN_MS
        return true
    }

    // ── Internals ───────────────────────────────────────────────────────────

    private fun logTraitFailure(trait: Trait, hook: String, error: Throwable) {
        UnifyCore.instance.logger.warning(
            "Trait '${trait.name}' on NPC '$id' failed during $hook: ${error.message}"
        )
    }

    companion object {
        private const val CLICK_COOLDOWN_MS = 200L
        const val DEFAULT_VIEW_DISTANCE = 48.0
    }
}
