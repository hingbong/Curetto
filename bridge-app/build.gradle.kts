plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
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
    namespace = "app.curetto.mcpbridge"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "app.curetto.mcpbridge"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
        buildConfigField("String", "GIT_SHORT_HASH", stringLiteral(gitShortHash))
        buildConfigField("String", "GIT_COMMIT_TIME", stringLiteral(gitCommitTime))
        buildConfigField("String", "BUILD_TIME", stringLiteral(buildTime))
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    @Suppress("UnstableApiUsage")
    androidResources {
        generateLocaleConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    signingConfigs {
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
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                // Personal sideload builds fall back to the shared debug keystore so the
                // signature-protected provider keeps working between both APKs.
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
}

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("Curetto-Bridge-${variant.name}.apk")
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
}

tasks.register("spotlessCheck") {
    group = "verification"
    description = "Runs the root Spotless check, which also scans :bridge-app sources."
    dependsOn(rootProject.tasks.named("spotlessCheck"))
}
