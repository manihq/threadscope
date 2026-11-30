# Performance

Status: the design is implemented (Phase 2). Measured numbers come in Phase 6 with the
`benchmarks` module (Jetpack Microbenchmark on devices). Until then this page describes costs
by construction, not by measurement.

## Hot-path costs by construction

| Situation | Cost of `ThreadScope.trace(name) { block }` |
|---|---|
| Not installed / disabled / no session | A couple of volatile reads and a branch. No allocation (the function is `inline`) and no `ThreadLocal` access. |
| Recording | One `TraceToken` + two `ExecutionEvent` allocations, two `ThreadLocal` reads, ~6 atomic increments, two atomic reference stores, two `tryEmit`s. No locks. |
| Recording with metadata | Plus one defensive map copy. |
| `captureStackTraces = true` | Plus a `Throwable().stackTrace` walk. Expensive; debug use only. |

`EventCollector.submit` never blocks: no `synchronized`, no CAS retry loops, no suspension.

## Memory

- Retention: `eventBufferCapacity` references (default 5,000) plus the events themselves.
  A typical trace event without metadata or stack is roughly 100–150 bytes on ART, so the default
  buffer holds well under 1 MB.
- Live stream: `liveEventBufferCapacity` (default 1,024) references per active subscriber.
- Per thread: one small `ArrayList` trace stack, created on first trace.
- No references to `Context`, `Activity`, `View`, `Job` or `CoroutineScope` are kept.
  `TraceContext` objects hold only primitives and strings.

## Background work

- Exactly one SDK thread (`ThreadScope-Sampler`, daemon, `MIN_PRIORITY`), and only while a
  session is active with `monitorThreads = true`. Default period: 1 s.
- A sample is one `ThreadGroup.enumerate` call plus one `ThreadInfo` per thread. Stacks are
  walked only with `captureStackTraces = true`.

## Tuning for production

```kotlin
ThreadScope.initialize(this) {
    enabled = true
    samplingEnabled = true
    samplingRate = 0.05            // 5% of root traces, complete trees only
    monitorThreads = false         // or a long interval, e.g. 10_000
    captureStackTraces = false
    eventBufferCapacity = 2_000
}
```

## Planned benchmarks (Phase 6)

- `trace {}` overhead: disabled, enabled, sampled out, with metadata.
- `submit` throughput with 1, 4 and 8 producers; allocation per event.
- Ring buffer overflow behaviour under contention.
- Sampler cost per thread count.
