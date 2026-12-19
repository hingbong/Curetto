package app.curetto.player.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/**
 * Application-module convention. AGP 9 provides Kotlin compilation itself, so the
 * legacy Kotlin Android Gradle plugin is not applied here (or anywhere else in the build).
 */
class CurettoApplicationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            plugins.apply("com.android.application")
            plugins.apply("org.jetbrains.kotlin.plugin.compose")

            extensions.configure<ApplicationExtension> {
                namespace = "app.curetto.player"
                // Compose 1.13 (BOM 2026.12.00) publishes AAR metadata that requires
                // platform 37.2; the base API level stays 37.
                compileSdk = 37
                compileSdkMinor = 2

                defaultConfig {
                    minSdk = 29
                    targetSdk = 37
                    // Package only 64-bit ARM native libraries (from AndroidX AARs) to keep
                    // release APKs smaller; no x86/x86_64 or 32-bit ARM variants.
                    ndk {
                        abiFilters += "arm64-v8a"
                    }
                }

                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_21
                    targetCompatibility = JavaVersion.VERSION_21
                }

                buildFeatures {
                    buildConfig = true
                    compose = true
                }

                packaging {
                    resources {
                        excludes += "/META-INF/{AL2.0,LGPL2.1}"
                    }
                }
            }
        }
    }
}
