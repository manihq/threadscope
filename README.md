# ThreadScope

**See how your Android app actually runs across threads, executors and coroutines.**

ThreadScope is a lightweight Android monitoring SDK. You add it as a dependency, initialize
it once, and get a stream of execution events, thread snapshots and trace trees, with no
monitoring infrastructure of your own to build.

> **Status: `0.1.0-SNAPSHOT`, Phases 1–2 of 6.** Thread monitoring, manual tracing and event
> collection are implemented and tested. Coroutine monitoring, executor wrappers, main-thread
> diagnostics and the Compose dashboard are designed but **not implemented yet**. See the
> [roadmap](docs/ROADMAP.md). Not yet published to Maven Central.

## Honest by design

Every event says how ThreadScope knows it happened:

- `OBSERVED`: recorded by instrumentation at the moment it happened, on the thread where it happened.
- `INFERRED`: derived from comparing periodic samples (for example, "a thread appeared between two samples").

ThreadScope never fabricates events, and never guesses that work on two threads is related
unless you propagated the context. See [LIMITATIONS.md](docs/LIMITATIONS.md).

## Quick start

```kotlin
// settings.gradle.kts → repositories { mavenCentral() }   (after the first release)
dependencies {
    debugImplementation("io.github.manihq.threadscope:threadscope-android:0.1.0")
    testImplementation("io.github.manihq.threadscope:threadscope-testing:0.1.0")
}
```

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ThreadScope.initialize(this) {
            enabled = BuildConfig.DEBUG
            monitorThreads = true
            eventBufferCapacity = 5_000
        }
    }
}
```

Trace work, including across threads:

```kotlin
val user = ThreadScope.trace("Fetch User") { repository.fetchUser() }

ThreadScope.trace("Sync") {
    executor.execute(ThreadScope.wrap(Runnable {
        ThreadScope.trace("Upload") { api.upload() }   // child of "Sync", records a THREAD_TRANSITION
    }))
}
```

Observe:

```kotlin
lifecycleScope.launch {
    ThreadScope.events.collect { e -> Log.d("ThreadScope", e.toString()) }
}

val snapshot = ThreadScope.threads.snapshot()          // live threads, priorities, states
ThreadScope.threads.events.collect { /* transitions, threads first/no longer seen */ }
ThreadScope.stats()                                    // accepted, filtered, sampled out, dropped
```

Export:

```kotlin
File(filesDir, "trace.jsonl").bufferedWriter().use { JsonLinesExporter.write(ThreadScope.snapshot(), it) }
```

## Modules

| Artifact | Type | Contents |
|---|---|---|
| `threadscope-core` | JAR | Event model, configuration, `ThreadScope` facade, tracing, SPI |
| `threadscope-collector` | JAR | Lock-free bounded buffer, filtering, trace-coherent sampling, batching, JSON Lines export |
| `threadscope-android` | AAR | `ThreadScope.initialize(context)`, main-thread detection, thread monitor |
| `threadscope-testing` | AAR | `ThreadScopeRule`, `FakeThreadScopeClock` |

Planned: `threadscope-coroutines`, `threadscope-executors`, `threadscope-compose`.

## Compatibility

| | |
|---|---|
| minSdk / compileSdk | 23 / 36 |
| Kotlin | 2.4.20 |
| kotlinx.coroutines | 1.11.0 |
| Android Gradle Plugin | 9.4.0 (Gradle 9.6.0, JDK 17) |
| Architecture | Works with Views or Compose, MVVM/MVI, Clean Architecture; no framework assumptions |

## Performance

Disabled or uninstalled, `trace {}` costs a couple of volatile reads and no allocation.
Recording never takes a lock or blocks a producer, and memory is bounded by
`eventBufferCapacity`. Details: [PERFORMANCE.md](docs/PERFORMANCE.md).

## Documentation

[Architecture](docs/ARCHITECTURE.md) · [API design](docs/API_DESIGN.md) ·
[Thread monitoring](docs/THREAD_MONITORING.md) · [Coroutine monitoring (design)](docs/COROUTINE_MONITORING.md) ·
[Performance](docs/PERFORMANCE.md) · [Limitations](docs/LIMITATIONS.md) · [Testing](docs/TESTING.md) ·
[Roadmap](docs/ROADMAP.md) · [Contributing](CONTRIBUTING.md) · [Changelog](CHANGELOG.md)

## License

Apache License 2.0. See [LICENSE](LICENSE).
