package io.github.manihq.threadscope

/**
 * Marks service-provider APIs used between ThreadScope modules.
 *
 * These APIs carry no compatibility guarantee. Application code should not need them;
 * use the [ThreadScope] facade instead.
 */
@RequiresOptIn(
    message = "ThreadScope SPI used between ThreadScope modules. It may change without notice.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.CONSTRUCTOR,
    AnnotationTarget.TYPEALIAS,
)
public annotation class ThreadScopeInternalApi
