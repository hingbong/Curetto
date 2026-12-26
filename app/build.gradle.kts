plugins {
    alias(libs.plugins.curetto.android.application)
    alias(libs.plugins.curetto.android.compose)
    alias(libs.plugins.curetto.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

fun readEnv(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

fun stringLiteral(value: String): String = buildString {
    append('"')
    value.forEach { char ->
        when (char) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (char < ' ') append("\\u%04x".format(char.code)) else append(char)
        }
    }
    append('"')
}

val gitShortHash = rootProject.extra["curettoGitShortHash"] as String
val gitCommitTime = rootProject.extra["curettoGitCommitTime"] as String
val buildTime = rootProject.extra["curettoBuildTime"] as String

val releaseKeystoreFile = (readEnv("CURETTO_KEYSTORE_PATH") ?: readEnv("APK_SIGN_KEYSTORE_PATH"))
    ?.let { file(it) }
val releaseKeystorePassword =
    readEnv("CURETTO_KEYSTORE_PASSWORD") ?: readEnv("APK_SIGN_KEYSTORE_PASSWORD")
val releaseKeyAlias =
    readEnv("CURETTO_KEYSTORE_KEY_ALIAS") ?: readEnv("CURETTO_KEYSTORE_ALIAS")
        ?: readEnv("CURETTO_KEY_ALIAS") ?: readEnv("APK_SIGN_KEY_ALIAS")
val releaseKeyPassword = readEnv("CURETTO_KEYSTORE_KEY_PASSWORD")
    ?: readEnv("CURETTO_KEY_PASSWORD")
    ?: readEnv("APK_SIGN_KEY_PASSWORD")
val hasReleaseSigning = releaseKeystoreFile?.isFile == true &&
    !releaseKeystorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {
    defaultConfig {
        applicationId = "app.curetto.player"
        versionCode = 1
        versionName = "1.0.0"
        buildConfigField("String", "GIT_SHORT_HASH", stringLiteral(gitShortHash))
        buildConfigField("String", "GIT_COMMIT_TIME", stringLiteral(gitCommitTime))
        buildConfigField("String", "BUILD_TIME", stringLiteral(buildTime))
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("$rootDir/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                // Personal sideload builds share the debug keystore with :bridge-app so the
                // signature-protected sort-key provider stays accessible.
                signingConfigs.getByName("debugConfig")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    @Suppress("UnstableApiUsage")
    androidResources {
        generateLocaleConfig = true
    }
}

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("Curetto-${variant.name}.apk")
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:addon-api"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":core:scanner"))
    implementation(project(":core:playback"))
    implementation(project(":core:stats"))
    implementation(project(":core:designsystem"))
    implementation(project(":feature:library"))
    implementation(project(":feature:player"))
    implementation(project(":feature:stats"))
    implementation(project(":feature:settings"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.navigation.suite)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.layout)
    implementation(libs.androidx.compose.material3.adaptive.navigation3)
    implementation(libs.androidx.compose.ui.tooling.preview)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    ksp(libs.androidx.hilt.compiler)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}
