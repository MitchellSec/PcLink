// Root build file: plugin versions only. Module configuration lives in each module.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.google.services) apply false
}

// Hilt 2.61 bundles kotlin-metadata-jvm 2.4, which cannot read Kotlin 2.5 metadata. Force the matching version.
subprojects {
    configurations.configureEach {
        resolutionStrategy.force("org.jetbrains.kotlin:kotlin-metadata-jvm:${libs.versions.kotlin.get()}")
    }
}

// features/* modules have no sources yet; don't fail `testDebugUnitTest` there for having no tests to discover.
subprojects {
    if (path.startsWith(":features:")) {
        tasks.withType<Test>().configureEach { failOnNoDiscoveredTests = false }
    }
}
