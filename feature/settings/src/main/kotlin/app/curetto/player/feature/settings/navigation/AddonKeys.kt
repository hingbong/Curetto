package app.curetto.player.feature.settings.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** Navigation key for the installed add-ons list screen. */
@Serializable
data object AddonsKey : NavKey

/** Navigation key for the schema-driven detail screen of one add-on. */
@Serializable
data class AddonDetailKey(val packageName: String, val addonId: String) : NavKey
