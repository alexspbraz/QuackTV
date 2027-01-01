import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val commits = providers.exec { commandLine("git", "rev-list", "--count", "HEAD"); isIgnoreExitValue = true }
    .standardOutput.asText.map { it.trim().toIntOrNull() ?: 1 }
// Without git, from a shallow clone or after another history restart the number falls, and phones refuse the update.
if (1000 + commits.get() < 1011 && gradle.startParameter.taskNames.any {
        it.contains("release", ignoreCase = true) || it.substringAfterLast(':') in listOf("assemble", "build", "bundle")
    }) throw GradleException("versionCode would be below 1011, that of 1.0.1. Build a release from a full clone.")
val signing = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "app.quacktv"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "app.quacktv"
        minSdk = 24 // the oldest the current Compose libraries allow
        targetSdk = 36
        // The offset keeps phones accepting updates over builds from before the history restarted at one commit.
        versionCode = 1000 + commits.get()
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (signing != null) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    // One APK per CPU type (FFmpeg is large) plus a universal one for easy sideloading.
    splits {
        abi {
            // AGP cannot build an app bundle with splits on (issuetracker 402800800); the bundle splits by itself.
            isEnable = gradle.startParameter.taskNames.none { it.contains("bundle", ignoreCase = true) }
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isUniversalApk = true
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // java.time on Android 7.
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures { compose = true; buildConfig = true }
    // The migration test reads the exported schemas.
    sourceSets { getByName("androidTest").assets.directories.add("schemas") }
    // Media3 marks most of its player API "unstable"; using it is deliberate and the version is pinned.
    lint { disable += "UnsafeOptInUsageError" }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    // Security floor: Media3 asks for an older Guava.
    constraints { implementation("com.google.guava:guava:33.8.0-android") }
    coreLibraryDesugaring(libs.desugar)
    // The migration test helper needs a newer one than the app resolves, and the test APK must match the debug app.
    constraints { implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.13.0") }
    implementation(project(":core"))
    implementation(libs.coroutines.android)
    implementation(libs.core.ktx)
    implementation(libs.splash)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.tv.material)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.room.paging)
    ksp(libs.room.compiler)
    implementation(libs.paging.compose)
    implementation(libs.work)
    implementation(libs.datastore)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.hls)
    implementation(libs.media3.dash)
    implementation(libs.media3.rtsp)
    implementation(libs.media3.okhttp)
    implementation(libs.media3.rtmp)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    // Built by tools/build-nextlib.sh: upstream pins older native libraries.
    implementation(files("libs/nextlib-media3ext-1.11.2-0.19.0-quack.aar"))
    implementation(libs.okhttp)
    implementation(libs.zxing) // only to draw the "Add from phone" code
    implementation(libs.coil.compose)
    implementation(libs.coil.okhttp)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.test)
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)
    debugImplementation(libs.compose.test.manifest)
}
