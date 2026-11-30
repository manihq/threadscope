plugins {
    id("threadscope.android-library")
    id("threadscope.publishing")
}

android {
    namespace = "io.github.manihq.threadscope.testing"
}

dependencies {
    api(project(":threadscope-android"))
    implementation(project(":threadscope-collector"))
    api(libs.junit4)

    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
}
