plugins {
    id("threadscope.kotlin-library")
    id("threadscope.publishing")
}

dependencies {
    api(project(":threadscope-core"))

    testImplementation(libs.junit4)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
}
