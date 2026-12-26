package me.jordanfails.unify.config

import me.jordanfails.unify.UnifyCore

object UnifyConfig {
    private val config = Config(UnifyCore.instance, "config")

    object Scoreboard {
        val updateInterval = ConfigValue("scoreboard.update-interval-ticks", 20, config)
    }

    object Tab {
        val enabled        = ConfigValue("tab.enabled", false, config)
        val updateInterval = ConfigValue("tab.update-interval-ticks", 40, config)
        val header         = ConfigValue("tab.header", emptyList<String>(), config)
        val footer         = ConfigValue("tab.footer", emptyList<String>(), config)
    }

    object BossBar {
        val enabled        = ConfigValue("bossbar.enabled", false, config)
        val updateInterval = ConfigValue("bossbar.update-interval-ticks", 20, config)
        val tickInterval   = ConfigValue("bossbar.tick-interval-ticks", 4, config)
        val indent         = ConfigValue("bossbar.indent", "  ", config)
        val lines          = ConfigValue("bossbar.lines", emptyList<String>(), config)
    }

    /** Server-wide fallbacks; a plugin's own UnifyMenus.style always wins. Empty means "not set". */
    object Menus {
        val titleFont           = ConfigValue("menus.title-font", "", config)
        val buttonNameFont      = ConfigValue("menus.button-name-font", "", config)
        val loreFont            = ConfigValue("menus.lore-font", "", config)
        val smallCapsMinVersion = ConfigValue("menus.small-caps-min-version", "1.16", config)
        val packArrowLeft       = ConfigValue("menus.page-arrows.pack-left", "", config)
        val packArrowRight      = ConfigValue("menus.page-arrows.pack-right", "", config)
    }

    /** Read once at startup; changing these needs a restart. */
    object Network {
        val serverName = ConfigValue("network.server-name", "server", config)
        val redisUri   = ConfigValue("network.redis-uri", "", config)
    }

    fun reload() = config.reload()
}