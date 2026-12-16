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
            }
        }
    }
}
