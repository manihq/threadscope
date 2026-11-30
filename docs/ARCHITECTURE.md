# Architecture

This document is the Phase 1 deliverable: technical feasibility, module architecture,
event model and the monitoring capability matrix. The public API is specified in
[API_DESIGN.md](API_DESIGN.md).

## 1. Design principles

1. **Never fabricate.** Every event carries a `Confidence`. `OBSERVED` means instrumentation
   ran at the moment of the transition, on the thread where it happened. `INFERRED` means it
   was derived from comparing samples. If ThreadScope cannot know something, it does not emit it.
2. **Never hurt the host app.** Recording never blocks, never throws into application code,
   never retains `Context`/`Activity`/`View`/`Job` references, and is bounded in memory.
3. **Pay for what you use.** Before installation, or when disabled, every API is a no-op that
   costs one volatile read. Stack traces, sampling threads and the dashboard are opt-in.
4. **Modular.** The engine is plain Kotlin/JVM. Android, coroutines, executors and Compose are
   separate artifacts with one-way dependencies.

## 2. Technical feasibility

What the Android runtime and Kotlin make observable, and at what cost:

| Question | Finding | Consequence for ThreadScope |
|---|---|---|
| Can we list threads cheaply? | `ThreadGroup.enumerate` returns live runtime-attached threads without walking stacks. `Thread.getAllStackTraces()` walks every stack and is far more expensive. | Thread snapshots use `enumerate`; stacks only when `captureStackTraces = true`. |
| Can we know when a thread starts/ends? | There is no public, supported thread-lifecycle callback on Android. | Lifecycle is **inferred** by diffing periodic samples (`THREAD_FIRST_SEEN` / `THREAD_NO_LONGER_SEEN`). Threads shorter than the interval are invisible. Documented, never faked. |
| Can we know what a thread executed? | Not without instrumentation. Sampling stacks is statistical and costly. | Execution is captured only where code is instrumented: `ThreadScope.trace`, wrapped executors (Phase 4), coroutine context (Phase 3). |
| Can we follow work across threads? | Only if the context is carried explicitly (closure capture, executor wrapper, coroutine context). | `captureContext` / `continueTrace` / `wrap`. A `THREAD_TRANSITION` is emitted only for explicit propagation. Unlinked work is never guessed to be related. |
| Main-thread identity? | `Looper.getMainLooper().thread` is exact. | `AndroidMainThreadDetector`; cached, compared by reference. |
| Monotonic time? | `System.nanoTime()` is monotonic on Android (it does not advance in deep sleep). | All durations use `ThreadScopeClock.nanoTime()`; wall clock is display-only. |
| Coroutine lifecycle? | See [COROUTINE_MONITORING.md](COROUTINE_MONITORING.md). `ThreadContextElement` observes when a coroutine starts and stops running on a thread; `Job.invokeOnCompletion` observes completion, cancellation and failure; `kotlinx-coroutines-debug` probes are JVM-agent based and not usable on Android. | Phase 3 reports execution slices and completion as `OBSERVED`, and never labels a slice end as a "suspension" unless that is provable. |
| Executors? | Arbitrary `Executor` instances cannot be hooked without bytecode instrumentation. | Phase 4 provides explicit wrappers (`ExecutorService`, `ThreadPoolExecutor` hooks). No promise of automatic coverage. |
| Frame timing? | `FrameMetrics` (API 24+) / `JankStats` give per-frame data per window. | Phase 4 optional integration; correlated with main-thread traces by monotonic time. |

## 3. Module architecture

```mermaid
graph TD
    core["threadscope-core<br/>(JVM) model · config · tracing · SPI"]
    collector["threadscope-collector<br/>(JVM) ring buffer · sampling · batching · export"]
    android["threadscope-android<br/>(AAR) initialize · main thread · thread monitor"]
    testing["threadscope-testing<br/>(AAR) JUnit rule · fake clock"]
    coroutines["threadscope-coroutines<br/>(JVM) Phase 3"]
    executors["threadscope-executors<br/>(JVM) Phase 4"]
    compose["threadscope-compose<br/>(AAR) Phase 5 dashboard"]

    collector --> core
    android --> core
    android --> collector
    testing --> android
    coroutines -.-> core
    executors -.-> core
    compose -.-> android
```

Solid arrows exist today; dashed arrows are planned. Rules enforced by the build:

- `threadscope-core` depends only on `kotlinx-coroutines-core` (for `Flow`). No Android, no Compose.
- Nothing depends on `threadscope-compose`; apps can ship without UI.
- Feature modules (`coroutines`, `executors`) depend on `core` only. They plug in through
  the `ThreadScope` facade and SPI, so they work with any installation.
- `core` and `collector` are plain JVM libraries. They are fully unit-testable without
  Robolectric and are consumed by Android apps like any other JAR.

### Runtime structure

```
ThreadScope (facade, object)
   └── Runtime (one per installation, swapped atomically)
         ├── ThreadScopeConfig (immutable, replaced by configure {})
         ├── Recorder ──────────────► EventCollector (BoundedEventCollector)
         │     ▲                          ├── EventFilter
         │     │                          ├── TraceSampler (trace-coherent)
         │     │                          ├── EventRing (lock-free, bounded)
         │     │                          └── MutableSharedFlow (live, DROP_OLDEST)
         ├── Tracer (thread-local context stacks)
         └── ThreadMonitorComponent (JvmThreadMonitor, sampler thread while session active)
```

Before installation the facade points to `Runtime.DISABLED`, whose collector and monitor are
no-ops. `install` swaps the runtime with a single `StateFlow` write and closes the old one;
flows collected from the facade switch to the new runtime automatically.

## 4. Event pipeline

```
application thread                         collector                        consumers
───────────────────                        ─────────                        ─────────
trace("x") { … }
  │ isRecording?  ── no ──► return block()      (one volatile read, no allocation)
  │ yes
  ▼
Tracer.begin ── ExecutionEvent ──► submit()
                                    ├─ filter     (counted: filtered)
                                    ├─ sampling   (counted: sampledOut)
                                    ├─ ring.add   (counted: overwritten / rejected)
                                    └─ tryEmit ─────────────────────────────► ThreadScope.events
                                                                              ThreadScope.snapshot()
```

`submit` performs a few atomic increments, one atomic reference store and a non-suspending
`tryEmit`. It never takes a lock and never waits for a consumer.

**Backpressure:** producers are never slowed down. The retention ring evicts by
`OverflowPolicy` (`DROP_OLDEST` by default, or `DROP_NEWEST` to keep startup history), and
each live subscriber has a bounded buffer that drops its oldest entries if the subscriber lags.
Every drop at the retention level is counted in `ThreadScope.stats()`.

## 5. Event model

One flat, immutable `ExecutionEvent` type for every signal (see `event/ExecutionEvent.kt`):

| Field | Meaning |
|---|---|
| `id` | Process-unique, strictly increasing. Never reused across re-installation. |
| `sessionId` | Session that produced the event. |
| `type` | `TRACE_STARTED`, `TRACE_COMPLETED`, `TRACE_FAILED`, `THREAD_TRANSITION`, `THREAD_FIRST_SEEN`, `THREAD_NO_LONGER_SEEN`, `SESSION_STARTED`, `SESSION_STOPPED`. Coroutine and executor types arrive with their modules. |
| `source` | `MANUAL_TRACE`, `THREAD_SAMPLER`, `SDK`. |
| `confidence` | `OBSERVED` or `INFERRED`. |
| `monotonicNanos` | Monotonic timestamp; the only value used for durations and ordering. |
| `wallClockMillis` | Display/export only. |
| `traceId`, `parentTraceId`, `rootTraceId` | Trace tree. `rootTraceId` enables coherent sampling. `0` = absent. |
| `threadId`, `threadName`, `isMainThread` | Thread where the event happened. |
| `coroutineId`, `parentCoroutineId`, `dispatcher` | Filled by `threadscope-coroutines` (Phase 3). `0`/`null` until then. |
| `operation` | Name given to `trace`, or session name. |
| `durationNanos` | On completion/failure events; `-1` otherwise. |
| `metadata` | Small immutable map, defensively copied. |
| `error` | Exception class and truncated message for `TRACE_FAILED`. |
| `stackTrace` | Only when `captureStackTraces = true`. |

Why flat? It keeps the hot path to one allocation per event, makes filtering trivial and
maps 1:1 onto JSON Lines export. Sentinel values (`0`, `-1`) avoid boxing.

## 6. Monitoring capability matrix

| Capability | Mechanism | Confidence | Phase | Status |
|---|---|---|---|---|
| Thread list: id, name, priority, state, daemon, group | `ThreadGroup.enumerate` snapshot | point-in-time | 2 | ✅ |
| Main-thread identification | `Looper.getMainLooper().thread` | exact | 2 | ✅ |
| Thread appeared / disappeared | diff of consecutive samples | INFERRED | 2 | ✅ |
| Exact thread creation/termination time | no supported hook | — | — | ❌ not possible without instrumentation |
| Synchronous operation start/end/duration | `ThreadScope.trace` | OBSERVED | 2 | ✅ |
| Nested operations, parent/child | thread-local context stack | OBSERVED | 2 | ✅ |
| Exceptions in traced operations | `try/finally` in `trace` | OBSERVED | 2 | ✅ |
| Thread transitions | explicit propagation (`wrap`, `continueTrace`) | OBSERVED | 2 | ✅ |
| Thread transitions of un-instrumented code | — | — | — | ❌ never guessed |
| Event buffering, filtering, sampling, batching, retention, export | collector | — | 2 | ✅ |
| Coroutine creation, parent/child | `CopyableThreadContextElement.copyForChild` | OBSERVED | 3 | planned |
| Coroutine runs on / leaves a thread | `ThreadContextElement` update/restore | OBSERVED | 3 | planned |
| Coroutine completion / cancellation / failure | `Job.invokeOnCompletion` | OBSERVED | 3 | planned |
| "Suspended" vs "re-dispatched" | not distinguishable via context elements | — | 3 | reported as "execution paused" |
| `traceSuspend` | coroutine-context trace propagation | OBSERVED | 3 | planned |
| Executor task queue wait, run time, failure | explicit `ExecutorService` / `ThreadPoolExecutor` wrappers | OBSERVED | 4 | planned |
| Main-thread slow-operation warnings | thresholds on main-thread traces | OBSERVED | 4 | planned |
| Frame timing correlation | `FrameMetrics` / `JankStats` | OBSERVED | 4 | planned (optional) |
| StrictMode integration | `StrictMode.ThreadPolicy` listener (API 28+) | OBSERVED | 4 | planned (optional) |
| Dashboard, timeline, hierarchy | Compose module | — | 5 | planned |

## 7. Threading model of the SDK itself

- **Application threads** only ever run `submit` (lock-free) and `Tracer` (thread-local).
- **`ThreadScope-Sampler`** (daemon, `MIN_PRIORITY`) exists only while a session is active and
  `monitorThreads` is on. It is reported in snapshots with `isThreadScopeThread = true`.
- **Lifecycle calls** (`install`, `configure`, `startSession`, `stopSession`, `shutdown`) are
  serialised by a lock. They are rare and never on a recording hot path.
