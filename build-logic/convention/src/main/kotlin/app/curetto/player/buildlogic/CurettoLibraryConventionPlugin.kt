package app.curetto.player.buildlogic

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.withType

/**
 * Library-module convention: shared SDK levels, Java toolchain target and a namespace
 * derived from the module path (for example :core:model -> app.curetto.player.core.model).
 */
class CurettoLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            plugins.apply("com.android.library")

            val moduleNamespace =
                "app.curetto.player." + path.removePrefix(":").replace(':', '.')

            extensions.configure<LibraryExtension> {
                namespace = moduleNamespace
                compileSdk = 37
                compileSdkMinor = 2

                defaultConfig {
                    minSdk = 37
                }

                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_21
                    targetCompatibility = JavaVersion.VERSION_21
                }

                lint {
                    lintConfig = file("$rootDir/lint.xml")
                    abortOnError = true
                }
            }

            tasks.withType<Test>().configureEach {
                testLogging {
                    exceptionFormat = TestExceptionFormat.FULL
                    showCauses = true
                    showExceptions = true
                    showStackTraces = true
                }
            }
        }
    }
}
