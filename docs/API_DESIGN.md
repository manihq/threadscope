# Public API design

The conceptual API from the project brief, refined into idiomatic, binary-stable Kotlin.
Everything below compiles and is covered by tests unless marked *Phase N*.

## Principles

- **One entry point:** the `ThreadScope` object. Platform modules add extension functions to
  it (`ThreadScope.initialize(context)`), so discoverability stays in one place.
- **Explicit API mode** (`-Xexplicit-api=strict`) in every module: nothing becomes public by accident.
- **No data classes in the public API.** Adding a field to a data class breaks `copy` and
  `componentN` binary compatibility. Public models are regular classes.
- **Immutable configuration** built by a DSL; `configure {}` produces a new validated instance.
- **SPI behind an opt-in.** Types used between ThreadScope modules are annotated
  `@ThreadScopeInternalApi` (`RequiresOptIn` at `ERROR` level), so applications cannot depend
  on them by accident.
- **Stable coroutines APIs only.** No `@ExperimentalCoroutinesApi` in the public surface
  (e.g. the facade uses `channelFlow` + `collectLatest`, not `flatMapLatest`).
- **Java-friendly:** `@file:JvmName`, `Runnable`/`Callable` overloads, constants on companions.

## Initialization (threadscope-android)

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ThreadScope.initialize(this) {
            enabled = BuildConfig.DEBUG      // default: true when the app is debuggable
            monitorThreads = true
            threadSamplingIntervalMs = 1_000
            eventBufferCapacity = 5_000
        }
    }
}
```

`initialize` reads only `applicationInfo` from the context and retains nothing. Calling it
again replaces the installation.

## Configuration

```kotlin
ThreadScope.configure {
    samplingEnabled = true
    samplingRate = 0.1             // keep 10% of root traces, complete trees only
    captureStackTraces = false
    eventBufferCapacity = 10_000   // reallocates, keeps the newest events
    overflowPolicy = OverflowPolicy.DROP_OLDEST
    retentionMillis = 5 * 60_000
    eventFilter = EventFilter { it.operation?.startsWith("internal.") != true }
}
```

`configure` returns `false` if ThreadScope is not installed.

| Option | Default | Notes |
|---|---|---|
| `enabled` | `true` (`initialize`: app debuggable) | Master switch. |
| `monitorThreads` | `true` | Background sampler while a session is active. |
| `threadSamplingIntervalMs` | `1000` | ≥ 50. |
| `captureStackTraces` / `maxStackTraceDepth` | `false` / `32` | Trace starts and snapshots. |
| `eventBufferCapacity` | `5000` | 16..1,000,000. |
| `liveEventBufferCapacity` | `1024` | Per subscriber; installation-time only. |
| `overflowPolicy` | `DROP_OLDEST` | or `DROP_NEWEST`. |
| `samplingEnabled` / `samplingRate` | `false` / `1.0` | Trace-coherent. |
| `retentionMillis` | `0` | 0 = bounded by capacity only. |
| `eventFilter` | `null` | Must be fast; a throwing filter drops the event. |
| `autoStartSession` | `true` | |

Options for later modules (`monitorCoroutines`, `monitorExecutors`, `mainThreadThresholdMs`,
`slowOperationThresholdMs`) are added together with the code that honours them, not before.

## Tracing

```kotlin
val user = ThreadScope.trace("Fetch User") { repository.fetchUser() }

ThreadScope.trace("Checkout", metadata = mapOf("cartSize" to "3")) {
    ThreadScope.trace("Validate") { validator.run() }   // child of Checkout
}
```

- `inline`: no lambda allocation; return value and exceptions pass through unchanged.
- Thread-safe; nesting is per thread.
- Not for `suspend` blocks. *Phase 3:* `ThreadScope.traceSuspend("Load Dashboard") { … }`
  in `threadscope-coroutines`, which carries the trace in the coroutine context.

### Cross-thread propagation

```kotlin
ThreadScope.trace("Sync") {
    executor.execute(ThreadScope.wrap(Runnable {
        ThreadScope.trace("Upload") { api.upload() }    // child of Sync + THREAD_TRANSITION
    }))
}

val ctx = ThreadScope.captureContext()
handler.post { ThreadScope.continueTrace(ctx) { ThreadScope.trace("Render") { … } } }
```

## Observation

```kotlin
ThreadScope.events.collect { event -> … }                 // every collected event (hot)
ThreadScope.threads.events.collect { event -> … }         // thread events only
ThreadScope.threads.snapshot()                            // live threads now
ThreadScope.threads.observe(intervalMillis = 500).collect { snapshot -> … }  // cold polling
ThreadScope.threads.samples.collect { snapshot -> … }     // background sampler output
ThreadScope.snapshot()                                     // retained events, oldest first
ThreadScope.stats()                                        // accepted / filtered / dropped counters
```

Collecting `ThreadScope.events` before installation is fine; delivery starts once installed.

## Sessions

```kotlin
val session = ThreadScope.startSession("checkout-flow")   // stops the current one
ThreadScope.stopSession()
ThreadScope.clearEvents()
ThreadScope.shutdown()                                     // back to no-op, threads released
```

## Export and batching (threadscope-collector)

```kotlin
ThreadScope.events
    .batched(maxSize = 200, maxLatencyMillis = 1_000)
    .collect { batch -> file.appendText(buildString { JsonLinesExporter.write(batch, this) }) }
```

## Testing (threadscope-testing)

```kotlin
class RepositoryTest {
    private val clock = FakeThreadScopeClock()
    @get:Rule val threadScope = ThreadScopeRule(clock)

    @Test fun fetchIsTraced() {
        ThreadScope.trace("fetch") { clock.advanceMillis(20) }
        assertEquals(20_000_000, threadScope.events(EventType.TRACE_COMPLETED).single().durationNanos)
    }
}
```

## Planned surface (not yet implemented)

| API | Module | Phase |
|---|---|---|
| `ThreadScope.coroutineContext(name)` | threadscope-coroutines | 3 |
| `ThreadScope.traceSuspend(name) { }` | threadscope-coroutines | 3 |
| `ExecutorService.monitored(name)` | threadscope-executors | 4 |
| Main-thread thresholds, frame metrics | threadscope-android | 4 |
| `ThreadScopeDashboard()` | threadscope-compose | 5 |
