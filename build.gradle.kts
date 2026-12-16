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
