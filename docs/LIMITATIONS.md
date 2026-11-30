# Limitations

ThreadScope reports what it can actually observe. This page lists what it **cannot** do, so
nobody mistakes missing data for "nothing happened".

## Threads

- **No complete thread history.** Snapshots are point-in-time. Nothing between two snapshots is known.
- **Short-lived threads are invisible** to the sampler if they start and end within one
  `threadSamplingIntervalMs`.
- **Lifecycle times are approximate.** `THREAD_FIRST_SEEN` / `THREAD_NO_LONGER_SEEN` carry the time
  of the sample that noticed the change, not the real start or end. They are always `INFERRED`.
- **Native threads** not attached to the ART runtime are not enumerated.
- **Thread state is a snapshot.** `RUNNABLE` does not mean the thread is on a CPU right now.
- **No automatic execution capture.** What a thread ran is known only for code wrapped in
  `ThreadScope.trace` (and, later, instrumented coroutines and executors).

## Tracing

- `trace` is synchronous. In `suspend` code it measures only up to the first suspension's thread
  hop correctly. Use `traceSuspend` (Phase 3) for coroutines.
- Cross-thread parent/child links exist **only** when the context is propagated explicitly
  (`wrap`, `continueTrace`). Work posted without propagation shows up as an unrelated root trace.
  This is intentional: ThreadScope never guesses.
- If ThreadScope is re-installed while a trace is running, that trace's completion is dropped
  (its start belongs to the previous runtime).
- Trace names and metadata are application-provided strings. Do not put personal data in them.

## Collection

- **Bounded by design.** When the buffer is full, events are evicted (`DROP_OLDEST`) or rejected
  (`DROP_NEWEST`). Check `ThreadScope.stats()`.
- In `DROP_OLDEST` mode, when the ring wraps while two producers race for the same slot, the
  slower one may overwrite the newer event. This only happens when the buffer is already evicting.
- With `DROP_NEWEST`, the capacity check can be exceeded by up to the number of concurrently
  submitting threads; those events evict the oldest slots.
- Live subscribers that fall behind by more than `liveEventBufferCapacity` lose their oldest
  undelivered events. These per-subscriber drops are not counted in `stats()`.
- Changing `eventBufferCapacity` at runtime can lose events submitted during the swap.
- `liveEventBufferCapacity` only applies at installation.
- Retention age uses the monotonic clock, which does not advance during deep sleep.

## Not yet implemented (by phase)

| Feature | Phase |
|---|---|
| Coroutine lifecycle, hierarchy, `traceSuspend`, `ThreadScope.coroutineContext()` | 3 |
| Executor wrappers, queue wait time | 4 |
| Main-thread slow-operation warnings, frame metrics, StrictMode | 4 |
| Compose dashboard, timeline, hierarchy view | 5 |
| Benchmarks, sample app, first Maven Central release | 6 |

## Coroutine limitations known in advance (Phase 3)

See [COROUTINE_MONITORING.md](COROUTINE_MONITORING.md): only coroutines in an instrumented
context are observed; a suspension and a re-dispatch look the same; suspend calls that never
suspend are invisible; `kotlinx-coroutines-debug` probes cannot run on Android.
