import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ---- Branding knobs ---------------------------------------------------------
// Change these (and app_name in res/values/strings.xml) to rebrand the app.
val brandApplicationId = "dev.clydevibe"
val clydevibeVersionCode = providers.gradleProperty("clydevibeVersionCode").orElse("30400").get().toInt()
val stableRelease = providers.gradleProperty("clydevibeStableRelease").orElse("false").get().toBooleanStrict()
val requestedVersion = providers.gradleProperty("clydevibeVersionName").orElse("1.0.3").get()
val clydevibeVersionName = if (stableRelease) {
    require(requestedVersion.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+"))) { "Stable builds require a stable version name." }
    requestedVersion
} else {
    "${requestedVersion.substringBefore('-')}-alpha.$clydevibeVersionCode"
}
// -----------------------------------------------------------------------------

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

if (stableRelease) {
    require(listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all {
        !keystoreProps.getProperty(it).isNullOrBlank()
    }) { "Stable builds require a configured signing keystore." }
}

android {
    namespace = "dev.clydevibe"
    compileSdk = 35

    defaultConfig {
        applicationId = brandApplicationId
        minSdk = 26
        // IMPORTANT: targetSdk 28 on purpose. Android 10+ forbids exec()ing files
        // from the app's data directory for apps targeting API 29+, and this app
        // must exec proot from there (same trade-off Termux makes). The APK is
        // meant to be side-loaded, not published on Google Play.
        targetSdk = 28
        versionCode = clydevibeVersionCode
        versionName = clydevibeVersionName

        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        if (keystoreProps.containsKey("storeFile")) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Falls back to the debug key when keystore.properties is absent, so
            // `assembleRelease` always yields an installable APK.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // On Android/Termux hosts the official CMake/NDK toolchains are x86_64 Linux
    // binaries and cannot run natively. In that case use the checked-in prebuilt
    // libclydevibe.so files under src/main/jniLibs (rebuild with tools/build-native.sh).
    val prebuiltNative = project.hasProperty("clydevibe.prebuiltNative") ||
        file("/system/build.prop").exists()

    // Never package the checked-in fallback .so files alongside CMake outputs.
    // Android/Termux uses the prebuilt libraries; desktop CI/build hosts use CMake.
    sourceSets.getByName("main").jniLibs.setSrcDirs(
        if (prebuiltNative) listOf("src/main/jniLibs") else emptyList<String>(),
    )

    if (!prebuiltNative) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }
}

dependencies {
    implementation("com.github.mik3y:usb-serial-for-android:3.12.0")
    implementation("androidx.annotation:annotation:1.9.1")
    implementation("androidx.core:core:1.15.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
