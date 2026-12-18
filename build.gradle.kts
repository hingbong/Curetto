import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.gradle.api.provider.ProviderFactory

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room3) apply false
    alias(libs.plugins.spotless)
    alias(libs.plugins.curetto.android.application) apply false
    alias(libs.plugins.curetto.android.library) apply false
    alias(libs.plugins.curetto.android.compose) apply false
    alias(libs.plugins.curetto.android.hilt) apply false
}

val buildTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC)

fun envOrProperty(providers: ProviderFactory, name: String): String? =
    providers.environmentVariable(name).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: providers.gradleProperty(name).orNull?.trim()?.takeIf { it.isNotEmpty() }

fun gitOutput(providers: ProviderFactory, vararg args: String): String? = runCatching {
    val output = providers.exec {
        commandLine("git", *args)
        isIgnoreExitValue = true
    }
    val exitValue = output.result.get().exitValue
    output.standardOutput.asText.get().trim().takeIf { exitValue == 0 && it.isNotEmpty() }
}.getOrNull()

fun formatEpochSeconds(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
    val epochSeconds = value.toLongOrNull() ?: return null
    return buildTimeFormatter.format(Instant.ofEpochSecond(epochSeconds))
}

fun resolveCommitTime(raw: String?): String? {
    if (raw == null) return null
    return if (raw.all(Char::isDigit)) formatEpochSeconds(raw) ?: "unknown" else raw
}

val gitShortHash: String =
    envOrProperty(providers, "CURETTO_GIT_SHORT_HASH")
        ?: gitOutput(providers, "rev-parse", "--short=7", "HEAD")
        ?: "unknown"

val gitCommitTime: String =
    resolveCommitTime(envOrProperty(providers, "CURETTO_GIT_COMMIT_TIME"))
        ?: formatEpochSeconds(gitOutput(providers, "show", "-s", "--format=%ct", "HEAD"))
        ?: "unknown"

val buildTime: String =
    envOrProperty(providers, "CURETTO_BUILD_TIME")
        ?: buildTimeFormatter.format(Instant.now())

rootProject.extra["curettoGitShortHash"] = gitShortHash
rootProject.extra["curettoGitCommitTime"] = gitCommitTime
rootProject.extra["curettoBuildTime"] = buildTime

spotless {
    kotlin {
        target("**/*.kt")
        targetExclude("**/build/**", "**/.gradle/**", ".tooling/**")
        ktlint("1.7.1").editorConfigOverride(
            mapOf(
                "ktlint_code_style" to "android_studio",
                "max_line_length" to "100",
                "ij_kotlin_allow_trailing_comma" to "false",
                "ij_kotlin_allow_trailing_comma_on_call_site" to "false",
                "ktlint_function_naming_ignore_when_annotated_with" to "Composable"
            )
        )
    }
    kotlinGradle {
        target("**/*.gradle.kts")
        targetExclude("**/build/**", "**/.gradle/**", ".tooling/**")
        ktlint("1.7.1").editorConfigOverride(
            mapOf(
                "ktlint_code_style" to "android_studio",
                "max_line_length" to "100",
                "ij_kotlin_allow_trailing_comma" to "false",
                "ij_kotlin_allow_trailing_comma_on_call_site" to "false",
                "ktlint_function_naming_ignore_when_annotated_with" to "Composable"
            )
        )
    }
    format("misc") {
        target("**/*.md", "**/*.yml", "**/*.yaml", "**/*.xml", "**/*.properties", "**/*.toml")
        targetExclude("**/build/**", "**/.gradle/**", ".tooling/**")
        trimTrailingWhitespace()
        endWithNewline()
    }
}
