# Build log (failure)

Commit 58a8fb0cb1cc51cb99c91477e509c4ee65b00cd3, run 48668310144.

```
To honour the JVM settings for this build a single-use Daemon process will be forked. For more on this, please refer to https://docs.gradle.org/8.9/userguide/gradle_daemon.html#sec:disabling_the_daemon in the Gradle documentation.
Daemon will be stopped at the end of the build 
> Task :app:checkKotlinGradlePluginConfigurationErrors SKIPPED
> Task :app:preBuild UP-TO-DATE
> Task :app:preDebugBuild UP-TO-DATE
> Task :app:generateDebugBuildConfig
> Task :app:generateDebugResValues FROM-CACHE
> Task :app:checkDebugAarMetadata
> Task :app:mapDebugSourceSetPaths
> Task :app:generateDebugResources
> Task :app:packageDebugResources
> Task :app:createDebugCompatibleScreenManifests
> Task :app:extractDeepLinksDebug FROM-CACHE
> Task :app:parseDebugLocalResources
> Task :app:mergeDebugResources
> Task :app:processDebugMainManifest
> Task :app:processDebugManifest
> Task :app:javaPreCompileDebug FROM-CACHE
> Task :app:processDebugManifestForPackage
> Task :app:preDebugUnitTestBuild UP-TO-DATE
> Task :app:javaPreCompileDebugUnitTest FROM-CACHE
> Task :app:buildKotlinToolingMetadata
> Task :app:preReleaseBuild UP-TO-DATE
> Task :app:generateReleaseBuildConfig
> Task :app:generateReleaseResValues FROM-CACHE
> Task :app:checkReleaseAarMetadata
> Task :app:mapReleaseSourceSetPaths
> Task :app:generateReleaseResources
> Task :app:processDebugResources
> Task :app:mergeReleaseResources
> Task :app:packageReleaseResources
> Task :app:parseReleaseLocalResources FROM-CACHE
> Task :app:createReleaseCompatibleScreenManifests
> Task :app:extractDeepLinksRelease FROM-CACHE
> Task :app:processReleaseMainManifest
> Task :app:processReleaseManifest
> Task :app:javaPreCompileRelease FROM-CACHE
> Task :app:processReleaseManifestForPackage
> Task :app:preReleaseUnitTestBuild UP-TO-DATE
> Task :app:javaPreCompileReleaseUnitTest FROM-CACHE
> Task :app:processReleaseResources

> Task :app:kspDebugKotlin
w: [ksp] /home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/data/FormDatabase.kt:15: Schema export directory was not provided to the annotation processor so Room cannot export the schema. You can either provide `room.schemaLocation` annotation processor argument by applying the Room Gradle plugin (id 'androidx.room') OR set exportSchema to false.

> Task :app:kspReleaseKotlin
w: [ksp] /home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/data/FormDatabase.kt:15: Schema export directory was not provided to the annotation processor so Room cannot export the schema. You can either provide `room.schemaLocation` annotation processor argument by applying the Room Gradle plugin (id 'androidx.room') OR set exportSchema to false.

> Task :app:compileReleaseKotlin
> Task :app:compileDebugKotlin
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/pipeline/FormGridDetector.kt:331:31 Condition is always 'true'.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/pipeline/training/Json.kt:101:35 Unchecked cast of 'kotlin.Any?' to 'kotlin.collections.Map<kotlin.String, kotlin.Any?>'.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/CameraScreen.kt:100:26 'val LocalLifecycleOwner: ProvidableCompositionLocal<LifecycleOwner>' is deprecated. Moved to lifecycle-runtime-compose library in androidx.lifecycle.compose package.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/CameraScreen.kt:124:40 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/CameraScreen.kt:305:22 'fun setTargetResolution(p0: Size): ImageAnalysis.Builder' is deprecated. Deprecated in Java.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/CameraScreen.kt:967:32 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/CropScreen.kt:220:36 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ImportScreen.kt:179:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/LayoutEditorScreen.kt:138:44 'val Icons.Filled.ArrowBack: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowBack.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ReviewScreen.kt:172:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ReviewScreen.kt:364:9 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ReviewScreen.kt:394:9 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ReviewScreen.kt:437:17 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ScanReviewScreen.kt:141:48 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ScanReviewScreen.kt:299:62 'val Icons.Filled.RotateRight: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.RotateRight.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:82:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:202:13 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:307:90 'field versionCode: Int' is deprecated. Deprecated in Java.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:364:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:430:13 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:485:13 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:490:13 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/TrainingScreens.kt:152:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/TrainingScreens.kt:277:13 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/TrainingScreens.kt:541:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/TrainingScreens.kt:778:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.

> Task :app:compileReleaseKotlin
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/pipeline/FormGridDetector.kt:331:31 Condition is always 'true'.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/pipeline/training/Json.kt:101:35 Unchecked cast of 'kotlin.Any?' to 'kotlin.collections.Map<kotlin.String, kotlin.Any?>'.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/CameraScreen.kt:100:26 'val LocalLifecycleOwner: ProvidableCompositionLocal<LifecycleOwner>' is deprecated. Moved to lifecycle-runtime-compose library in androidx.lifecycle.compose package.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/CameraScreen.kt:124:40 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/CameraScreen.kt:305:22 'fun setTargetResolution(p0: Size): ImageAnalysis.Builder' is deprecated. Deprecated in Java.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/CameraScreen.kt:967:32 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/CropScreen.kt:220:36 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ImportScreen.kt:179:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/LayoutEditorScreen.kt:138:44 'val Icons.Filled.ArrowBack: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowBack.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ReviewScreen.kt:172:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ReviewScreen.kt:364:9 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ReviewScreen.kt:394:9 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ReviewScreen.kt:437:17 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ScanReviewScreen.kt:141:48 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/ScanReviewScreen.kt:299:62 'val Icons.Filled.RotateRight: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.RotateRight.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:82:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:202:13 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:307:90 'field versionCode: Int' is deprecated. Deprecated in Java.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:364:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:430:13 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:485:13 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/SettingsScreen.kt:490:13 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/TrainingScreens.kt:152:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/TrainingScreens.kt:277:13 'fun Divider(modifier: Modifier = ..., thickness: Dp = ..., color: Color = ...): Unit' is deprecated. Renamed to HorizontalDivider.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/TrainingScreens.kt:541:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.
w: file:///home/runner/work/Ocr/Ocr/app/src/main/kotlin/ir/atieh/formocr/ui/TrainingScreens.kt:778:44 'val Icons.Filled.ArrowForward: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ArrowForward.

> Task :app:compileReleaseJavaWithJavac
> Task :app:compileDebugJavaWithJavac
> Task :app:processDebugJavaRes
> Task :app:bundleDebugClassesToCompileJar
> Task :app:bundleDebugClassesToRuntimeJar
> Task :app:bundleReleaseClassesToCompileJar
> Task :app:bundleReleaseClassesToRuntimeJar
> Task :app:processReleaseJavaRes
> Task :app:kspDebugUnitTestKotlin
> Task :app:kspReleaseUnitTestKotlin
> Task :app:compileDebugUnitTestKotlin
> Task :app:compileDebugUnitTestJavaWithJavac NO-SOURCE
> Task :app:processDebugUnitTestJavaRes
> Task :app:compileReleaseUnitTestKotlin
> Task :app:testDebugUnitTest
> Task :app:compileReleaseUnitTestJavaWithJavac NO-SOURCE
> Task :app:processReleaseUnitTestJavaRes
> Task :app:testReleaseUnitTest
gradle/actions: Writing build results to /home/runner/work/_temp/.gradle-actions/build-results/__run_7-1796943732464.json

BUILD SUCCESSFUL in 1m 48s
53 actionable tasks: 44 executed, 9 from cache
To honour the JVM settings for this build a single-use Daemon process will be forked. For more on this, please refer to https://docs.gradle.org/8.9/userguide/gradle_daemon.html#sec:disabling_the_daemon in the Gradle documentation.
Daemon will be stopped at the end of the build 
> Task :app:buildKotlinToolingMetadata UP-TO-DATE
> Task :app:checkKotlinGradlePluginConfigurationErrors SKIPPED
> Task :app:preBuild UP-TO-DATE
> Task :app:preReleaseBuild UP-TO-DATE
> Task :app:generateReleaseBuildConfig UP-TO-DATE
> Task :app:checkReleaseAarMetadata UP-TO-DATE
> Task :app:generateReleaseResValues UP-TO-DATE
> Task :app:mapReleaseSourceSetPaths UP-TO-DATE
> Task :app:generateReleaseResources UP-TO-DATE
> Task :app:mergeReleaseResources UP-TO-DATE
> Task :app:packageReleaseResources UP-TO-DATE
> Task :app:parseReleaseLocalResources UP-TO-DATE
> Task :app:createReleaseCompatibleScreenManifests UP-TO-DATE
> Task :app:extractDeepLinksRelease UP-TO-DATE
> Task :app:processReleaseMainManifest UP-TO-DATE
> Task :app:processReleaseManifest UP-TO-DATE
> Task :app:processReleaseManifestForPackage UP-TO-DATE
> Task :app:processReleaseResources UP-TO-DATE
> Task :app:kspReleaseKotlin UP-TO-DATE
> Task :app:compileReleaseKotlin UP-TO-DATE
> Task :app:javaPreCompileRelease UP-TO-DATE
> Task :app:compileReleaseJavaWithJavac UP-TO-DATE
> Task :app:extractProguardFiles
> Task :app:generateReleaseLintVitalReportModel
> Task :app:mergeReleaseJniLibFolders
> Task :app:mergeReleaseArtProfile
> Task :app:checkReleaseDuplicateClasses
> Task :app:mergeReleaseNativeLibs
> Task :app:expandReleaseL8ArtProfileWildcards FROM-CACHE
> Task :app:mergeReleaseGeneratedProguardFiles
> Task :app:processReleaseJavaRes UP-TO-DATE

> Task :app:stripReleaseDebugSymbols
Unable to strip the following libraries, packaging them as they are: libandroidx.graphics.path.so, libimage_processing_util_jni.so, libjpeg.so, libleptonica.so, libonnxruntime.so, libonnxruntime4j_jni.so, libpngx.so, libtesseract.so.

> Task :app:extractReleaseNativeSymbolTables FROM-CACHE
> Task :app:mergeReleaseNativeDebugMetadata NO-SOURCE
> Task :app:mergeReleaseStartupProfile
> Task :app:mergeReleaseShaders
> Task :app:compileReleaseShaders NO-SOURCE
> Task :app:generateReleaseAssets UP-TO-DATE
> Task :app:mergeReleaseAssets
> Task :app:expandReleaseArtProfileWildcards
> Task :app:extractReleaseVersionControlInfo
> Task :app:mergeReleaseJavaResource
> Task :app:compressReleaseAssets
> Task :app:convertLinkedResourcesToProtoRelease
> Task :app:collectReleaseDependencies
> Task :app:sdkReleaseDependencyData
> Task :app:validateSigningRelease
> Task :app:writeReleaseAppMetadata
> Task :app:writeReleaseSigningConfigVersions
> Task :app:lintVitalAnalyzeRelease
> Task :app:minifyReleaseWithR8
> Task :app:lintVitalReportRelease
> Task :app:lintVitalRelease
> Task :app:l8DexDesugarLibRelease
> Task :app:compileReleaseArtProfile
> Task :app:shrinkReleaseRes
> Task :app:convertShrunkResourcesToBinaryRelease
> Task :app:optimizeReleaseResources
> Task :app:packageRelease
> Task :app:createReleaseApkListingFileRedirect
> Task :app:assembleRelease
gradle/actions: Writing build results to /home/runner/work/_temp/.gradle-actions/build-results/__run_8-1796943841500.json

BUILD SUCCESSFUL in 1m 52s
54 actionable tasks: 32 executed, 2 from cache, 20 up-to-date
```
