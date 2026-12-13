plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "ir.atieh.formocr"
    compileSdk = 35

    defaultConfig {
        applicationId = "ir.atieh.formocr"
        minSdk = 26
        targetSdk = 35
        versionCode = 37
        versionName = "1.16.14"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            // arm64-v8a only.
            //
            // Two native OCR runtimes are packaged here and both dominate the
            // APK: ONNX Runtime is ~15 MB per ABI and Tesseract is ~8 MB, so
            // every architecture added doubles the download.  The first version
            // of this app shipped arm64 *and* x86_64 for emulator convenience
            // and paid 25 MB of the user's data for it.
            //
            // Every phone this app targets is a 64-bit ARM Android device
            // (Android 8+, i.e. arm64), and the release that was tested is
            // arm64.  x86_64 is only needed to run on an emulator; builds for
            // that are produced by flipping this line, not by shipping it to
            // phones.
            abiFilters += listOf("arm64-v8a")
        }
        resourceConfigurations += listOf("fa", "en")
    }

    signingConfigs {
        create("release") {
            // Populated from environment variables by CI when signing secrets exist.
            //
            // When no release keystore is available the build signs with the
            // *debug* key instead of staying unsigned.  Android refuses to
            // install an unsigned package, so "unsigned release" is not a
            // useful artifact — it is a file that can never run, and the
            // previous behaviour turned CI's own apksigner check into a
            // silent pass-with-warning.  A debug-signed release installs and
            // keeps the release application id; CI prints the certificate
            // either way so the two cases are never confused.  A proper
            // distribution key still requires the RELEASE_* secrets.
            // A missing GitHub secret arrives as an *empty* environment
            // variable, not an absent one.  Reading it directly therefore
            // produced an empty alias and an empty password, and the build
            // failed with "keystore password was incorrect" while the bundled
            // key sat right there.  Blank means absent.
            fun envOrNull(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

            val storePath = envOrNull("RELEASE_KEYSTORE_PATH")
            // The bundled key exists for one reason: an update must install over
            // the previous version, and Android only allows that when both APKs
            // carry the *same* signature.  The previous fallback signed every CI
            // run with a freshly generated debug key, so every release had a new
            // certificate and every update needed an uninstall.  A keystore that
            // is regenerated is not a keystore; this one is fixed, committed, and
            // its certificate is pinned in CI (see .github/workflows/android.yml).
            val bundled = rootProject.file("keystore/formocr-release.p12")
            if (storePath != null && file(storePath).exists()) {
                storeFile = file(storePath)
                storePassword = envOrNull("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = envOrNull("RELEASE_KEY_ALIAS")
                keyPassword = envOrNull("RELEASE_KEY_PASSWORD")
            } else if (bundled.exists()) {
                storeFile = bundled
                storeType = "pkcs12"
                val secretPassword = envOrNull("RELEASE_KEYSTORE_PASSWORD")
                if (secretPassword == null) {
                    // The bundled key keeps update compatibility (same certificate),
                    // but its password is in this file, which means anyone with the
                    // repository can sign an APK that installs over a user's.  That
                    // is a known, recorded risk (docs/AUDIT-1.16.0.md, SEC-1) with a
                    // one-step fix that only a repository owner can make: add the
                    // RELEASE_KEYSTORE_PASSWORD secret.  Saying so out loud in the CI
                    // log beats leaving it to be discovered.
                    println(
                        "::warning::release APK uses the bundled keystore with its built-in " +
                            "password; set RELEASE_KEYSTORE_PASSWORD (and RELEASE_KEY_ALIAS) " +
                            "to take the password out of the repository"
                    )
                }
                storePassword = secretPassword ?: "formocr2026"
                keyAlias = envOrNull("RELEASE_KEY_ALIAS") ?: "formocr"
                keyPassword = envOrNull("RELEASE_KEY_PASSWORD") ?: "formocr2026"
            } else {
                storeFile = file(System.getProperty("user.home") + "/.android/debug.keystore")
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Always signed: the config above falls back to the debug key
            // when no release keystore is configured, so Android can install
            // the APK either way.  See the `create("release")` comment.
            signingConfig = signingConfigs.getByName("release")
        }
        // A single build type: the signed, minified release.  No separate
        // sideload variant is produced — the release variant *is* the install
        // artifact, signed via the config above (debug-key fallback when no
        // distribution keystore is configured).  The debug variant exists only
        // for local development and is never built or shipped by CI.
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-opt-in=kotlin.RequiresOptIn")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
        }
    }
    // A failing test in CI must say *what* failed.  Without this, the log shows
    // only "AssertionError at File.kt:58" and the message — the numbers, the
    // Persian explanation — is lost with the HTML report.
    testOptions {
        unitTests.all {
            it.testLogging {
                events("failed", "skipped")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                showStandardStreams = true
            }
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    sourceSets {
        getByName("main") {
            java.srcDirs("src/main/kotlin")
            assets.srcDirs("src/main/assets")
        }
        getByName("test") { java.srcDirs("src/test/kotlin") }
        getByName("androidTest") { java.srcDirs("src/androidTest/kotlin") }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.3")

    // Camera
    implementation("androidx.camera:camera-core:1.4.0")
    implementation("androidx.camera:camera-camera2:1.4.0")
    implementation("androidx.camera:camera-lifecycle:1.4.0")
    implementation("androidx.camera:camera-view:1.4.0")

    // Room
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Document scanning (Google ML Kit Document Scanner).
    //
    // This is the *camera* stage only: edge detection, cropping, perspective
    // correction and the scanner's own enhancement, returned as JPEG (and PDF)
    // pages.  Recognition stays with the app's own engines — PaddleOCR for
    // Persian text, the CRNN for digits, Tesseract as the fallback — because the
    // whole point of this app is that the forms never leave the phone and the
    // reading is measurable.  ML Kit text recognition is deliberately NOT used.
    //
    // The scanner UI lives in Google Play Services, so it can be missing on a
    // device without up-to-date GMS; the launcher checks and says so instead of
    // crashing.  See ui/MlKitScanner.kt.
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")

    // Document file access + export
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    // On-device OCR (Persian text: مبداء / مقصد).
    //
    // This was a JNA binding against a *platform* libtesseract, on the
    // assumption that Android ships one.  It does not: no Android version
    // includes libtesseract, so every text cell failed with
    //   dlopen failed: library "libtesseract.so" not found
    // and the place columns were unreadable on every device.  The engine has to
    // be shipped with the app.
    //
    // Tesseract4Android is the maintained fork of tess-two: Tesseract 5.5.1 and
    // Leptonica 1.85.0 compiled per ABI, Apache-2.0, and it builds its own
    // libtesseract.so into the APK.  The "openmp" variant is deliberately not
    // used: recognition here is one short single-line cell at a time, so
    // multi-threading a single instance buys nothing and the standard build is
    // smaller and single-threaded by contract.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.8.0")


    // Digit recogniser: ONNX Runtime is the smallest general-purpose inference
    // runtime that handles our CRNN + CTC graph without a bespoke native build.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.2")
}
