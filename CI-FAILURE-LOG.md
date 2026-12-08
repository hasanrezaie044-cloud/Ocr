# Build log (failure)

Commit fd380df5a1e25f7c20b795e87a8e51005226f0b7, run 48106938206.

```

Welcome to Gradle 8.9!

Here are the highlights of this release:
 - Enhanced Error and Warning Messages
 - IDE Integration Improvements
 - Daemon JVM Information

For more details see https://docs.gradle.org/8.9/release-notes.html

To honour the JVM settings for this build a single-use Daemon process will be forked. For more on this, please refer to https://docs.gradle.org/8.9/userguide/gradle_daemon.html#sec:disabling_the_daemon in the Gradle documentation.
Daemon will be stopped at the end of the build 
> Task :app:checkKotlinGradlePluginConfigurationErrors SKIPPED
> Task :app:preBuild UP-TO-DATE
> Task :app:preDebugBuild UP-TO-DATE
> Task :app:generateDebugBuildConfig FROM-CACHE
> Task :app:generateDebugResValues FROM-CACHE
> Task :app:checkDebugAarMetadata
> Task :app:mapDebugSourceSetPaths
> Task :app:generateDebugResources FROM-CACHE
> Task :app:mergeDebugResources FROM-CACHE
> Task :app:packageDebugResources FROM-CACHE
> Task :app:parseDebugLocalResources FROM-CACHE
> Task :app:createDebugCompatibleScreenManifests
> Task :app:extractDeepLinksDebug FROM-CACHE
> Task :app:processDebugMainManifest FROM-CACHE
> Task :app:processDebugManifest FROM-CACHE
> Task :app:processDebugManifestForPackage FROM-CACHE
> Task :app:processDebugResources FROM-CACHE
> Task :app:kspDebugKotlin FROM-CACHE
> Task :app:compileDebugKotlin FROM-CACHE
> Task :app:javaPreCompileDebug FROM-CACHE
> Task :app:compileDebugJavaWithJavac FROM-CACHE
> Task :app:preDebugUnitTestBuild UP-TO-DATE
> Task :app:javaPreCompileDebugUnitTest FROM-CACHE
> Task :app:bundleDebugClassesToCompileJar
> Task :app:processDebugJavaRes
> Task :app:bundleDebugClassesToRuntimeJar
> Task :app:kspDebugUnitTestKotlin FROM-CACHE
> Task :app:compileDebugUnitTestKotlin FROM-CACHE
> Task :app:compileDebugUnitTestJavaWithJavac NO-SOURCE
> Task :app:processDebugUnitTestJavaRes
> Task :app:testDebugUnitTest FROM-CACHE
gradle/actions: Writing build results to /home/runner/work/_temp/.gradle-actions/build-results/__run_6-1796747521027.json

BUILD SUCCESSFUL in 14s
26 actionable tasks: 7 executed, 19 from cache
To honour the JVM settings for this build a single-use Daemon process will be forked. For more on this, please refer to https://docs.gradle.org/8.9/userguide/gradle_daemon.html#sec:disabling_the_daemon in the Gradle documentation.
Daemon will be stopped at the end of the build 
> Task :app:preBuild UP-TO-DATE
> Task :app:preDebugBuild UP-TO-DATE
> Task :app:mergeDebugNativeDebugMetadata NO-SOURCE
> Task :app:checkKotlinGradlePluginConfigurationErrors SKIPPED
> Task :app:generateDebugBuildConfig UP-TO-DATE
> Task :app:checkDebugAarMetadata UP-TO-DATE
> Task :app:generateDebugResValues UP-TO-DATE
> Task :app:mapDebugSourceSetPaths UP-TO-DATE
> Task :app:generateDebugResources UP-TO-DATE
> Task :app:mergeDebugResources UP-TO-DATE
> Task :app:packageDebugResources UP-TO-DATE
> Task :app:parseDebugLocalResources UP-TO-DATE
> Task :app:createDebugCompatibleScreenManifests UP-TO-DATE
> Task :app:extractDeepLinksDebug UP-TO-DATE
> Task :app:processDebugMainManifest UP-TO-DATE
> Task :app:processDebugManifest UP-TO-DATE
> Task :app:processDebugManifestForPackage UP-TO-DATE
> Task :app:processDebugResources UP-TO-DATE
> Task :app:kspDebugKotlin UP-TO-DATE
> Task :app:compileDebugKotlin UP-TO-DATE
> Task :app:javaPreCompileDebug UP-TO-DATE
> Task :app:compileDebugJavaWithJavac UP-TO-DATE
> Task :app:mergeDebugShaders
> Task :app:compileDebugShaders NO-SOURCE
> Task :app:generateDebugAssets UP-TO-DATE
> Task :app:mergeDebugAssets
> Task :app:compressDebugAssets FROM-CACHE
> Task :app:l8DexDesugarLibDebug FROM-CACHE
> Task :app:desugarDebugFileDependencies FROM-CACHE
> Task :app:dexBuilderDebug FROM-CACHE
> Task :app:mergeDebugGlobalSynthetics FROM-CACHE
> Task :app:processDebugJavaRes UP-TO-DATE
> Task :app:mergeDebugJniLibFolders
> Task :app:checkDebugDuplicateClasses
> Task :app:mergeDebugNativeLibs
> Task :app:mergeDebugJavaResource
> Task :app:validateSigningDebug
> Task :app:mergeExtDexDebug FROM-CACHE
> Task :app:mergeLibDexDebug FROM-CACHE
> Task :app:mergeProjectDexDebug FROM-CACHE
> Task :app:writeDebugAppMetadata
> Task :app:writeDebugSigningConfigVersions
> Task :app:buildKotlinToolingMetadata
> Task :app:preSideloadBuild UP-TO-DATE
> Task :app:generateSideloadBuildConfig FROM-CACHE
> Task :app:checkSideloadAarMetadata

> Task :app:stripDebugDebugSymbols
Unable to strip the following libraries, packaging them as they are: libandroidx.graphics.path.so, libimage_processing_util_jni.so, libjpeg.so, libleptonica.so, libonnxruntime.so, libonnxruntime4j_jni.so, libpngx.so, libtesseract.so.

> Task :app:generateSideloadResValues FROM-CACHE
> Task :app:mapSideloadSourceSetPaths
> Task :app:generateSideloadResources FROM-CACHE
> Task :app:mergeSideloadResources FROM-CACHE
> Task :app:packageSideloadResources FROM-CACHE
> Task :app:parseSideloadLocalResources FROM-CACHE
> Task :app:createSideloadCompatibleScreenManifests
> Task :app:extractDeepLinksSideload FROM-CACHE
> Task :app:processSideloadMainManifest FROM-CACHE
> Task :app:processSideloadManifest FROM-CACHE
> Task :app:processSideloadManifestForPackage FROM-CACHE
> Task :app:processSideloadResources FROM-CACHE
> Task :app:kspSideloadKotlin FROM-CACHE
> Task :app:compileSideloadKotlin FROM-CACHE
> Task :app:javaPreCompileSideload FROM-CACHE
> Task :app:compileSideloadJavaWithJavac FROM-CACHE
> Task :app:extractProguardFiles
> Task :app:generateSideloadLintVitalReportModel
> Task :app:lintVitalAnalyzeSideload FROM-CACHE
> Task :app:packageDebug
> Task :app:createDebugApkListingFileRedirect
> Task :app:assembleDebug
> Task :app:mergeSideloadJniLibFolders
> Task :app:mergeSideloadArtProfile
> Task :app:checkSideloadDuplicateClasses
> Task :app:expandSideloadL8ArtProfileWildcards FROM-CACHE
> Task :app:expandSideloadArtProfileWildcards FROM-CACHE
> Task :app:mergeSideloadGeneratedProguardFiles
> Task :app:mergeSideloadNativeLibs
> Task :app:processSideloadJavaRes
> Task :app:mergeSideloadStartupProfile
> Task :app:mergeSideloadShaders
> Task :app:compileSideloadShaders NO-SOURCE
> Task :app:generateSideloadAssets UP-TO-DATE

> Task :app:stripSideloadDebugSymbols
Unable to strip the following libraries, packaging them as they are: libandroidx.graphics.path.so, libimage_processing_util_jni.so, libjpeg.so, libleptonica.so, libonnxruntime.so, libonnxruntime4j_jni.so, libpngx.so, libtesseract.so.

> Task :app:mergeSideloadAssets
> Task :app:extractSideloadNativeSymbolTables FROM-CACHE
> Task :app:mergeSideloadNativeDebugMetadata NO-SOURCE
> Task :app:compressSideloadAssets FROM-CACHE
> Task :app:extractSideloadVersionControlInfo
> Task :app:optimizeSideloadResources FROM-CACHE
> Task :app:collectSideloadDependencies
> Task :app:sdkSideloadDependencyData
> Task :app:mergeSideloadJavaResource
> Task :app:validateSigningSideload
> Task :app:minifySideloadWithR8 FROM-CACHE
> Task :app:l8DexDesugarLibSideload FROM-CACHE
> Task :app:compileSideloadArtProfile FROM-CACHE
> Task :app:writeSideloadAppMetadata
> Task :app:writeSideloadSigningConfigVersions
> Task :app:packageSideload
> Task :app:createSideloadApkListingFileRedirect
> Task :app:lintVitalReportSideload
> Task :app:lintVitalSideload
> Task :app:assembleSideload
gradle/actions: Writing build results to /home/runner/work/_temp/.gradle-actions/build-results/__run_7-1796747534051.json

BUILD SUCCESSFUL in 17s
90 actionable tasks: 39 executed, 32 from cache, 19 up-to-date
```
