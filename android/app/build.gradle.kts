import org.jetbrains.kotlin.compose.compiler.gradle.ComposeFeatureFlag

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val generatedLocalesRoot = layout.buildDirectory.dir("generated/assets/locales")

val syncRepoLocales = tasks.register<Sync>("syncRepoLocales") {
    from(rootProject.file("../locales"))
    into(generatedLocalesRoot.map { it.dir("locales") })
    include("**/*.ftl")
}

android {
    namespace = "com.ytm.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ytm.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-mvp"

        // Match the native Rust library ABI built by scripts/build-android.sh.
        // Add "x86_64" if you also build libytm_ffi.so for x86_64 emulators.
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    sourceSets {
        getByName("main") {
            assets.srcDir(generatedLocalesRoot)
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Fallback to debug keystore so `./gradlew assembleRelease` produces an immediately
            // installable R8-optimized APK when no custom release keystore is configured.
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            // Keep .so uncompressed and 16 KB page-aligned for Android 15+ devices.
            useLegacyPackaging = false
        }
    }

    lint {
        // Generated UniFFI bindings guard java.lang.ref.Cleaner behind Class.forName at runtime.
        disable += setOf("NewApi")
    }
}

composeCompiler {
    // StrongSkipping is enabled by default on Kotlin 2.0.20+; also optimize non-skipping groups.
    featureFlags.add(ComposeFeatureFlag.OptimizeNonSkippingGroups)
}

tasks.named("preBuild") {
    dependsOn(syncRepoLocales)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)

    // UniFFI JNA runtime bridge (must use @aar on Android so libjnidispatch.so is packaged).
    implementation(variantOf(libs.jna) { artifactType("aar") })

    // Media3 ExoPlayer (progressive + HLS) and background MediaSessionService.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.common)

    // Async artwork loading, dynamic album art color extraction, streaming downloads, and local persistence.
    implementation(libs.coil.compose)
    implementation(libs.androidx.palette.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.okhttp)
}
