// Maven Central publishing via the Central Portal. Coordinates and POM metadata come from
// gradle.properties (GROUP, VERSION_NAME, POM_*) and each module's POM_ARTIFACT_ID / POM_NAME.
plugins {
    id("com.vanniktech.maven.publish")
}

mavenPublishing {
    publishToMavenCentral()
    // Sign only when a key is provided (CI release job); local publishToMavenLocal stays unsigned.
    if (providers.gradleProperty("signingInMemoryKey").isPresent) {
        signAllPublications()
    }
    pom {
        description.set(providers.gradleProperty("POM_DESCRIPTION").orElse("ThreadScope Android thread & coroutine monitoring SDK"))
        inceptionYear.set("2026")
    }
}
