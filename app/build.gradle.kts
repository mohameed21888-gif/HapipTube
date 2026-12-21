plugins {
    id("com.android.application")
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
        versionName = "0.8.0+$versionCode"
        // owner/name of the GitHub repo the in-app updater reads releases from. CI sets it from github.repository;
        // empty (local build) turns the update check off instead of guessing a repo.
        // Batch 2: same single CPU type for debug builds so CI builds stay small and quick.
        ndk { abiFilters += listOf("arm64-v8a") }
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

    buildTypes {
        release {
            // D-016 item 11: ONE APK that carries both 64-bit and 32-bit ARM native libs (the only native lib is the small
            // MP3 encoder, so this costs little). x86 stays debug-only. The file keeps the name HapipTube-<N>-arm64-v8a.apk
            // so the in-app updater's name contract does not change.
            // Batch 2 (ADR D-028): arm64 only. The bundled Python + FFmpeg engine is large per CPU type; the owner's phone is arm64.
            ndk { abiFilters += listOf("arm64-v8a") }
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
        // Batch 2: the yt-dlp engine's Python/FFmpeg ship as executables inside lib*.so files; Android must extract
        // them to disk (nativeLibraryDir) so they can be launched as processes.
        jniLibs { useLegacyPackaging = true }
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
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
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

    // --- Media3 (D-035: ExoPlayer plays everything; the old MediaPlayer wrapper was removed) ---
    // Playback runs in PlaybackService (ExoPlayer + MediaSession). media3-transformer below already carried the
    // ExoPlayer engine into the APK, so using it for playback adds no size.
    implementation("androidx.media3:media3-exoplayer:1.10.1")
    implementation("androidx.media3:media3-session:1.10.1")
    implementation("androidx.media3:media3-common:1.10.1")
    // Trim / compress / extract audio (D-016 item 7). Transformer is the one media3 module that brings the ExoPlayer
    // decoding stack with it; playback uses the same ExoPlayer engine through PlaybackService (D-035); Transformer is used for editing files.
    implementation("androidx.media3:media3-transformer:1.10.1")
    implementation("androidx.media3:media3-effect:1.10.1")
    // media3-ui intentionally absent: D-011 says session + common ONLY. It is View/AppCompat based and
    // the UI here is Compose, so it would only add weight. (Fixed 2026-11-29: it had slipped in.)

    // --- Extraction engine candidate A (see data/extractor/README-POC.md for the A/B comparison) ---
    // GPLv3 — isolation behind ExtractorAdapter is mandatory per HapipTube_SKILL.md §5.
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")

    // --- Universal download engine (Batch 2, ADR D-028): yt-dlp + Python + FFmpeg + QuickJS, wrapped by youtubedl-android ---
    // GPLv3-compatible (app is GPLv3). Used ONLY through data/engine/YtDlpEngine.kt (isolation boundary, SKILL section 5).
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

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