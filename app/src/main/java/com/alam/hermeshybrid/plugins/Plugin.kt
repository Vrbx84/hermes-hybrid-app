package com.alam.hermeshybrid.plugins

/**
 * Base interface for all Hermes Hybrid plugins (online & offline).
 */
interface Plugin {
    val name: String
    val description: String
    val requiresNetwork: Boolean
    suspend fun execute(input: String): String
}

class PluginRegistry {
    private val plugins = mutableMapOf<String, Plugin>()

    fun register(plugin: Plugin) {
        plugins[plugin.name.lowercase()] = plugin
    }

    fun get(name: String): Plugin? = plugins[name.lowercase()]

    fun listAvailable(isOnline: Boolean): List<Plugin> {
        return plugins.values.filter { !it.requiresNetwork || isOnline }
    }
}
