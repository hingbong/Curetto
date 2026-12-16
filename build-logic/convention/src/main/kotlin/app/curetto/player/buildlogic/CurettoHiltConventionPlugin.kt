package app.curetto.player.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies

/**
 * Applies Hilt + KSP and the core Hilt artifacts. Modules only add feature-specific
 * processors (for example androidx.hilt:hilt-compiler for @HiltWorker).
 */
class CurettoHiltConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            plugins.apply("com.google.devtools.ksp")
            plugins.apply("com.google.dagger.hilt.android")

            dependencies {
                add("implementation", "com.google.dagger:hilt-android:2.61")
                add("ksp", "com.google.dagger:hilt-compiler:2.61")
                // Hilt 2.61's processor bundles an older kotlin-metadata-jvm that
                // only understands up to Kotlin 2.4 metadata. Keep it aligned with
                // the Kotlin compiler so Hilt can read Kotlin 2.5 class files.
                add("ksp", "org.jetbrains.kotlin:kotlin-metadata-jvm:2.5.0")
            }
        }
    }
}
