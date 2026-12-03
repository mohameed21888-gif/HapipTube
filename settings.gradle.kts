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
        maven {
            url = uri("https://jitpack.io")
            // JitPack builds arbitrary GitHub tags on demand and does not sign them. Only groups that really live there
            // (com.github.<owner>[.<repo>]) may resolve from it; every other group must come from Google / Maven Central.
            content { includeGroupByRegex("(?i)com\\.github\\..*") }
        }
    }
}

rootProject.name = "HapipTube"
include(":app")
