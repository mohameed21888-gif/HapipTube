// Top-level build file. Versions re-checked 2026-11-27 — re-verify before every real build,
// per HapipTube_INSTRUCTIONS.md "مكتبات حساسة" section.
plugins {
    id("com.android.application") version "8.12.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.0" apply false
    id("com.google.devtools.ksp") version "2.1.0-1.0.29" apply false
    // Required since Kotlin 2.0: Compose compiler moved out of AGP into its own plugin, versioned
    // to match the Kotlin version exactly. Missing this = hard Gradle sync failure, not optional.
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0" apply false
}

tasks.register("clean", Delete::class) {
    delete(rootProject.layout.buildDirectory)
}
