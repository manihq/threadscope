# Testing

## Running

```bash
./gradlew test           # all JVM unit tests
./gradlew build          # assemble + test + lint (what CI runs)
```

All tests are plain JVM tests. No device, emulator or Robolectric is needed: the engine has no
Android framework dependency, and Android-specific pieces (`Looper`) are behind
`MainThreadDetector`.

## Layout

| Module | Tests |
|---|---|
| `threadscope-core` | Configuration validation, event categories, no-op behaviour before installation. |
| `threadscope-collector` | Ring buffer ordering/overflow/concurrency, collector filtering/sampling/retention/overflow policies/resizing, live stream (Turbine), trace sampler distribution, batching (virtual time), JSON Lines export. |
| `threadscope-testing` | Integration tests for `threadscope-android` (they live here to avoid a test-dependency cycle): tracing, nesting, exceptions, thread transitions, concurrent tracing, sessions, re-installation, thread snapshots, inferred thread lifecycle, sampler lifecycle. |

## Phase 2 coverage against the brief

| Brief item | Test |
|---|---|
| Main-thread identification | `ThreadMonitorTest.snapshotContainsCurrentThreadAndIdentifiesMain`, `TracingTest.traceRecords…` |
| Thread event collection | `ThreadMonitorTest.threadAppearingAndDisappearingBetweenSamplesIsInferred` |
| No fabricated thread events | `ThreadMonitorTest.threadThatLivesBetweenSamplesIsNeverReported` |
| Thread transitions | `TracingTest.wrapPropagatesContext…`, `TracingTest.unwrappedWorkOnAnotherThreadIsNotLinked` |
| Concurrent event submission | `BoundedEventCollectorTest.concurrentSubmissionIsAccountedExactly`, `EventRingTest.concurrent*`, `TracingTest.concurrentTracing…` |
| Buffer overflow | `EventRingTest.overwritesOldestWhenFull`, `BoundedEventCollectorTest.dropOldest…`, `dropNewest…` |
| Sampling | `TraceSamplerTest.*`, `BoundedEventCollectorTest.samplingKeepsOrDropsWholeTraces` |

Coroutine, executor and allocation/performance tests arrive with Phases 3, 4 and 6.

## Writing tests for your app

```kotlin
class CheckoutViewModelTest {
    private val clock = FakeThreadScopeClock()
    @get:Rule val threadScope = ThreadScopeRule(clock)

    @Test fun submitIsTraced() {
        viewModel.submit()
        val done = threadScope.events(EventType.TRACE_COMPLETED).single { it.operation == "Submit Order" }
        assertTrue(done.isMainThread)
    }
}
```

`ThreadScopeRule` turns background thread sampling off for determinism. Drive it with
`JvmThreadMonitor.pollNow()` if you need it.

## Libraries

JUnit 4, Turbine, kotlinx-coroutines-test. MockK is in the version catalog for later phases.
Phase 2 needs no mocks, because every collaborator has a real, cheap implementation or an SPI fake.
