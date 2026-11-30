import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.version(alias: String): String = findVersion(alias).get().requiredVersion

/**
 * Shared Kotlin compiler settings for every ThreadScope library module:
 * JVM 17 bytecode, strict explicit-API mode for production sources, and opt-in to the
 * SPI annotation shared between ThreadScope modules.
 */
internal fun Project.configureThreadScopeKotlin() {
    tasks.withType<KotlinJvmCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            allWarningsAsErrors.set(false)
            freeCompilerArgs.add("-opt-in=io.github.manihq.threadscope.ThreadScopeInternalApi")
            if (!name.contains("Test", ignoreCase = true)) {
                freeCompilerArgs.add("-Xexplicit-api=strict")
            }
        }
    }
}
