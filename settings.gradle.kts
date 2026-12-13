pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        // Try JitPack first for the dependencies published there.
        // Restrict JitPack to Tesseract, the document scanner and its
        // Tiny-OpenCV / permission dependencies.
        maven {
            url = uri("https://jitpack.io")
            content {
                includeGroup("cz.adaptech.tesseract4android")
                includeGroup("com.github.zynkware")
                includeGroup("com.github.fondesa")
            }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "AtiehFormOcr"
include(":app")
