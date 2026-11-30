plugins {
    id("threadscope.kotlin-library")
    id("threadscope.publishing")
}

dependencies {
    // Flow is part of the public API (ThreadScope.events, ThreadScope.threads).
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit4)
}
