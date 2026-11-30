pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // NewPipeExtractor is published via JitPack — required for the extractor dependency below.
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "HapipTube"
include(":app")
