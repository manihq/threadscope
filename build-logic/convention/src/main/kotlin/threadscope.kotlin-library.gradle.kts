// Pure Kotlin/JVM library (no Android framework dependency). Consumed by Android apps as a JAR.
plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

configureThreadScopeKotlin()

tasks.withType<Test>().configureEach {
    maxParallelForks = 1
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
