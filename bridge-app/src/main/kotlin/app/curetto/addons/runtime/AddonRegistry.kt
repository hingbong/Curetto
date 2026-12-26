package app.curetto.addons.runtime

import app.curetto.addons.mcpbridge.McpBridgeAddonHandler

/** Registry of every add-on hosted by this package. */
object AddonRegistry {
    val handlers: List<AddonHandler> = listOf(McpBridgeAddonHandler())

    fun find(addonId: String?): AddonHandler? = handlers.firstOrNull { it.addonId == addonId }
}
