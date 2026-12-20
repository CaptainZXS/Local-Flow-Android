pluginManagement {
    repositories {
        // The environment's global init script prepends an offline Maven cache whose Kotlin
        // plugin metadata references variant jars that are not present locally. Resolve build
        // plugins from the public repositories first; dependency resolution still falls back to
        // the offline cache (configured by the init script) when needed.
        clear()
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

// Keep plugin classpath resolution on the public repositories. The environment's global init
// script prepends a local Maven cache that lacks some Kotlin plugin variant jars; Gradle does
// not fall back to another repository once module metadata is found there.
gradle.beforeProject {
    buildscript.repositories.clear()
    buildscript.repositories {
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
    }
}

rootProject.name = "LocalFlow-Android"

include(
    ":app",
    ":core:model",
    ":core:common",
    ":core:designsystem",
    ":core:data",
    ":core:domain",
    ":network:android",
    ":network:vpn",
    ":feature:dashboard",
    ":feature:onboarding",
    ":feature:rules",
    ":feature:apps",
    ":feature:network",
    ":feature:diagnostics",
    ":feature:settings",
)
