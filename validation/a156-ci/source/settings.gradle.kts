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
        // Only the existing Tesseract OCR dependency uses JitPack.
        maven {
            url = uri("https://jitpack.io")
            content {
                includeGroup("cz.adaptech.tesseract4android")
            }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "AtiehFormOcr"
include(":app")

include(":DocumentScanner")
project(":DocumentScanner").projectDir = file("document-scanner-sdk/DocumentScanner")
