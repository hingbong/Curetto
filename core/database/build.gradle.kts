plugins {
    alias(libs.plugins.curetto.android.library)
    alias(libs.plugins.curetto.android.hilt)
    alias(libs.plugins.room3)
}

dependencies {
    // DAOs, entities and mappers are public API of this module, so their Room/Paging types
    // must be available to dependent modules (scanner, stats and the Hilt graph).
    api(project(":core:model"))
    api(libs.androidx.room3.runtime)
    api(libs.androidx.room3.paging)
    api(libs.androidx.paging.common)

    implementation(libs.androidx.sqlite.framework)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    ksp(libs.androidx.room3.compiler)

    testImplementation(libs.junit)
}

room3 {
    schemaDirectory("$projectDir/schemas")
}
