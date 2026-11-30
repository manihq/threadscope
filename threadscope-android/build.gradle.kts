plugins {
    id("threadscope.android-library")
    id("threadscope.publishing")
}

android {
    namespace = "io.github.manihq.threadscope.android"
}

dependencies {
    api(project(":threadscope-core"))
    implementation(project(":threadscope-collector"))
    // Integration tests for this module live in :threadscope-testing (avoids a dependency cycle).
}
