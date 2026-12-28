plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val repository = rootDir.resolve("../../..").canonicalFile
android {
    namespace = "ir.atieh.formocr.dateprobe"
    compileSdk = 35
    defaultConfig {
        applicationId = "ir.atieh.formocr.dateprobe"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "native-parity-only"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { animationsDisabled = true }
    sourceSets.getByName("androidTest") {
        java.srcDir(repository.resolve("tools/date-research/kotlin"))
        java.srcDir(repository.resolve("app/src/androidTest/kotlin/ir/atieh/formocr/research"))
        assets.srcDir(repository.resolve("app/src/androidTest/assets"))
    }
}
dependencies {
    implementation("org.opencv:opencv:4.10.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
