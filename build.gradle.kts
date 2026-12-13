// Top-level build file for the Atieh Persian Work-Form OCR application.
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("com.android.library") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    id("com.google.devtools.ksp") version "2.0.21-1.0.28" apply false
}

allprojects {
    configurations.all {
        resolutionStrategy {
            // Cache lifetimes for dynamic/changing dependencies, not download retries.
            cacheDynamicVersionsFor(10, "minutes")
            cacheChangingModulesFor(10, "minutes")
        }
    }
}
