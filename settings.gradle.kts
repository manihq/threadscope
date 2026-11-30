pluginManagement {
    includeBuild("build-logic")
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
    }
}

rootProject.name = "threadscope"

// Phase 1-2 modules. Later phases add: threadscope-coroutines, threadscope-executors,
// threadscope-compose, threadscope-export, sample-app, benchmarks (see docs/ROADMAP.md).
include(
    ":threadscope-core",
    ":threadscope-collector",
    ":threadscope-android",
    ":threadscope-testing",
)
