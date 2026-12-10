package me.jordanfails.unify.npc

/**
 * Body poses an NPC can hold.
 *
 * Not every pose exists on every server version: [NpcRenderer.supportsPose] reports what this one
 * can draw. Sleeping and swimming need 1.14+, and sitting isn't drawn yet.
 */
enum class NPCPose {
    STANDING,
    SNEAKING,
    SITTING,
    SLEEPING,
    SWIMMING,
}

/** Equipment slots addressable on an NPC body, independent of Bukkit's version-split slot enums. */
enum class NPCEquipmentSlot {
    HAND,
    OFF_HAND,
    HELMET,
    CHESTPLATE,
    LEGGINGS,
    BOOTS,
}
