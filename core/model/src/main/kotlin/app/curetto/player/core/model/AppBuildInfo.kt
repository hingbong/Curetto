package app.curetto.player.core.model

/**
 * Build metadata shown in the settings footer.
 *
 * Values default to "unknown" so tests and previews can instantiate it without generated
 * BuildConfig fields.
 */
data class AppBuildInfo(
    val appVersion: String = "unknown",
    val gitShortHash: String = "unknown",
    val commitTime: String = "unknown",
    val buildTime: String = "unknown"
)
