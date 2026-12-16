plugins {
    `kotlin-dsl`
}

group = "app.curetto.player.buildlogic"
version = "1.0.0"

dependencies {
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.kotlin.gradlePlugin)
    compileOnly(libs.compose.gradlePlugin)
    compileOnly(libs.ksp.gradlePlugin)
    compileOnly(libs.hilt.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("curettoApplication") {
            id = "curetto.android.application"
            implementationClass = "app.curetto.player.buildlogic.CurettoApplicationConventionPlugin"
        }
        register("curettoLibrary") {
            id = "curetto.android.library"
            implementationClass = "app.curetto.player.buildlogic.CurettoLibraryConventionPlugin"
        }
        register("curettoCompose") {
            id = "curetto.android.compose"
            implementationClass = "app.curetto.player.buildlogic.CurettoComposeConventionPlugin"
        }
        register("curettoHilt") {
            id = "curetto.android.hilt"
            implementationClass = "app.curetto.player.buildlogic.CurettoHiltConventionPlugin"
        }
    }
}
