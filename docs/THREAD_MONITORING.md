# Thread monitoring

Thread monitoring ships in `threadscope-android` (the engine itself uses only JVM APIs).

## Two kinds of data

| | Snapshots | Events |
|---|---|---|
| API | `threads.snapshot()`, `threads.observe()`, `threads.samples`, `threads.latestSample()` | `threads.events`, `ThreadScope.events` |
| What | Every live thread at one instant | Things that happened |
| Completeness | Says nothing about what happened between two snapshots | Only what was instrumented or inferred |

**Neither one is an execution history.** A thread that appears in two snapshots may have run
thousands of tasks in between, or none.

## Snapshots

`ThreadInfo` contains `id`, `name`, `priority`, `state` (`Thread.State`), `isDaemon`,
`isMainThread`, `groupName`, `isThreadScopeThread`, and `stackTrace` when
`captureStackTraces = true`.

Threads are enumerated through the root `ThreadGroup`, so stacks are not walked unless requested.
`Thread.getAllStackTraces()` is avoided on purpose: it suspends and walks every thread.

```kotlin
val snapshot = ThreadScope.threads.snapshot()
snapshot.threads.filter { it.state == Thread.State.BLOCKED }.forEach { Log.w("TS", it.toString()) }
```

`observe(intervalMillis)` is a **cold** flow: each collector polls on `Dispatchers.Default` for as
long as it collects, independent of sessions. Good for a live screen.

## Background sampler and inferred lifecycle

While a session is active, ThreadScope is enabled and `monitorThreads = true`, a single daemon thread
named `ThreadScope-Sampler` takes a snapshot every `threadSamplingIntervalMs`:

1. The snapshot is published to `threads.samples` (replay 1) and `latestSample()`.
2. Its thread ids are compared with the previous sample from the same session:
   - new id → `THREAD_FIRST_SEEN`
   - missing id → `THREAD_NO_LONGER_SEEN`

Both events are `Confidence.INFERRED` with `source = THREAD_SAMPLER`, and their timestamp is the
time of the sample that noticed the change. The first sample of a session is a baseline and emits
nothing. Threads that start and finish between two samples are **never reported**; a test
asserts this.

The sampler stops on `stopSession()`, `configure { enabled = false }`, `configure { monitorThreads = false }`
and `shutdown()`.

## Observed thread information

Every `ThreadScope.trace` event carries the exact `threadId`, `threadName` and `isMainThread` of
the thread it ran on (`OBSERVED`). When a trace context is passed explicitly to another thread
(`wrap`, `continueTrace`), the first trace there emits `THREAD_TRANSITION` with `fromThreadId`,
`fromThreadName` and `parentOperation` metadata.

```kotlin
ThreadScope.threads.events.collect { e ->
    when (e.type) {
        EventType.THREAD_TRANSITION -> println("${e.metadata["fromThreadName"]} → ${e.threadName}: ${e.operation}")
        EventType.THREAD_FIRST_SEEN -> println("new thread (inferred): ${e.threadName}")
        else -> Unit
    }
}
```

## Main thread

`AndroidMainThreadDetector` returns `Looper.getMainLooper().thread`. It is cached by the runtime
and compared by reference, which costs nothing per event. In JVM tests,
`ThreadScopeTesting.install(mainThread = …)` chooses the thread.
