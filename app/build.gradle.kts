plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.hapiptube.app"
    // Candidate baseline per HapipTube_SKILL.md §9 device-compatibility notes — not final until a
    // real low-RAM device POC runs. Re-check against docs/DEVICE-COMPATIBILITY logic before Phase 1 sign-off.
    compileSdk = 36 // media3 1.10.1 is built against 36 and its AAR metadata demands it; needs AGP 8.12+. targetSdk stays 35 on purpose (no new 36 behaviour changes yet).

    defaultConfig {
        applicationId = "com.hapiptube.app"
        minSdk = 24 // candidate baseline — Android 5/API 21-22 is Legacy-study only, not committed
        targetSdk = 35
        // CI (release.yml) passes HAPIPTUBE_VERSION_CODE = github.run_number, which only ever
        // increases — safe fallback of 1 here is only used for a local, non-CI debug build.
        versionCode = (System.getenv("HAPIPTUBE_VERSION_CODE")?.toIntOrNull()) ?: 1
        versionName = "0.7.0+$versionCode"
        // owner/name of the GitHub repo the in-app updater reads releases from. CI sets it from github.repository;
        // empty (local build) turns the update check off instead of guessing a repo.
        buildConfigField("String", "UPDATE_REPO", "\"${System.getenv("HAPIPTUBE_UPDATE_REPO") ?: ""}\"")
    }

    signingConfigs {
        create("release") {
            // Populated only in CI from GitHub Secrets (release.yml) — never commit a real
            // keystore path/password here. A local release build without these env vars falls
            // through to Gradle's own error, which is the correct behavior (fail loud, not silently
            // sign with nothing).
            val keystorePath = System.getenv("HAPIPTUBE_KEYSTORE_PATH")
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("HAPIPTUBE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("HAPIPTUBE_KEY_ALIAS")
                keyPassword = System.getenv("HAPIPTUBE_KEY_PASSWORD")
            }
        }
    }

    splits {
        abi {
            // Release only: a debug build must also run on x86 emulators / 32-bit phones. (Those would still lack
            // the arm64 native MP3 encoder, but everything else works; the CI .so check reads the release APK.)
            isEnable = gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) }
            reset()
            // arm64-v8a only, per SKILL.md §9 — virtually every phone from the last several years
            // is arm64; not bundling armeabi-v7a/x86/x86_64 native libs is the other real size win
            // alongside minification, with no professionalism trade-off for this audience.
            include("arm64-v8a")
            isUniversalApk = false
        }
    }

    buildTypes {
        release {
            // Per D-011's lightness principle: this is the single biggest real APK-size lever
            // (HapipTube_SKILL.md §9), now turned on for the build CI actually ships.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Only when CI supplied a keystore: a local assembleRelease then still builds (unsigned) instead of
            // dying with "SigningConfig 'release' is missing required property 'storeFile'".
            if (System.getenv("HAPIPTUBE_KEYSTORE_PATH") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Required by NewPipeExtractor's own README for any minSdk below 33.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            // Several dependencies (NewPipeExtractor + its transitive libs, OkHttp, Compose) each ship the
            // same license/metadata files under META-INF; without excludes the build can fail with
            // "N files found with path 'META-INF/...'". None of these are needed at runtime.
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES")
        }
    }
}

ksp {
    // Room schema JSONs (exportSchema = true in AppDatabase) -- required to write real migrations
    // later (Phase 4 will change the schema). Commit the generated app/schemas/ folder.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // --- Compose / UI ---
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    // CloudDownload / Headphones / LibraryMusic live only in the "extended" icon set. It is huge in a
    // debug build, but R8 (release) strips every icon not referenced -- so it costs nothing in the shipped APK.
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // --- Room (local DB only — see HapipTube_SKILL.md §5) ---
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // --- Background downloads ---
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // --- Media3 (Phase 5 — included now so Gradle sync is verified early) ---
    // Deliberately NOT media3-exoplayer: for local-file-only playback (we only ever play what we
    // already downloaded — no DASH/HLS, no adaptive streaming, no DRM) ExoPlayer's engine is pure
    // overhead. We get the same professional MediaSession/notification/lock-screen/Bluetooth
    // integration via media3-session alone, backed by a custom lightweight Player that wraps
    // native android.media.MediaPlayer — this is Media3's own documented pattern (SimpleBasePlayer:
    // "a Player implementation that reduces the number of methods to implement to a minimum...
    // when using a custom player that you want to connect to a MediaSession"), not a workaround.
    implementation("androidx.media3:media3-session:1.10.1")
    implementation("androidx.media3:media3-common:1.10.1")
    // Trim / compress / extract audio (D-016 item 7). Transformer is the one media3 module that brings the ExoPlayer
    // decoding stack with it; playback itself still uses HapipPlayer (D-011), this is only used for editing files.
    implementation("androidx.media3:media3-transformer:1.10.1")
    implementation("androidx.media3:media3-effect:1.10.1")
    // media3-ui intentionally absent: D-011 says session + common ONLY. It is View/AppCompat based and
    // the UI here is Compose, so it would only add weight. (Fixed 2026-11-29: it had slipped in.)

    // --- Extraction engine candidate A (see data/extractor/README-POC.md for the A/B comparison) ---
    // GPLv3 — isolation behind ExtractorAdapter is mandatory per HapipTube_SKILL.md §5.
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // OkHttp — backs our own Downloader implementation for NewPipeExtractor (see data/extractor/NewPipeDownloaderImpl.kt)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // --- MP3 encoding (Phase 3) — LAME via JitPack, LGPL, genuinely free ---
    // NOT ffmpeg-kit-maintained: its free tier turned out to be decode/remux + Opus/Vorbis/Speex
    // only — MP3 encode is a paid tier there. This avoids that cost entirely for this one feature.
    implementation("com.github.naman14:TAndroidLame:1.1") {
        exclude(group = "com.android.support")
    }

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")

    // Required by isCoreLibraryDesugaringEnabled above (NewPipeExtractor minSdk<33 requirement).
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.3")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}