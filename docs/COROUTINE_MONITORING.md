# Coroutine monitoring — feasibility study (Phase 1)

Status: **design only**. Implementation is Phase 3 (`threadscope-coroutines`). Nothing in
this document ships yet.

## The core problem

A coroutine's life is: created → started → (runs on a thread → suspends → resumes, possibly on
another thread)* → completes, is cancelled, or fails. The brief asks for all of these. Not all of
them are observable through supported public APIs, and ThreadScope must not invent the rest.

## Candidate techniques

| Technique | What it observes | Android? | Verdict |
|---|---|---|---|
| `ThreadContextElement` | `updateThreadContext` runs when the coroutine **starts or resumes running on a thread**; `restoreThreadContext` runs when it **stops running on that thread** (it suspended, completed or was re-dispatched). | ✅ | **Primary signal.** Exact thread attribution and timing for every execution slice. |
| `CopyableThreadContextElement.copyForChild` | Called when a **child coroutine is created** with this element in its parent's context: gives creation time and the parent id. | ✅ | **Primary signal for creation and hierarchy.** Currently annotated as a delicate/experimental API. ThreadScope will isolate it behind its own opt-in annotation and document it (brief §12). Check its stability status again when implementing. |
| `Job.invokeOnCompletion` | Completion, cancellation (`CancellationException`) and failure, on the completing thread. | ✅ | **Primary signal for terminal states.** The handler captures only primitive ids, never the `Job`. |
| `ContinuationInterceptor` wrapper | Dispatches only. Replaces the user's dispatcher identity and interferes with `Dispatchers.Main.immediate` / `Unconfined` semantics. | ✅ | Rejected. It changes behaviour, and that is not acceptable for a monitor. |
| `kotlinx-coroutines-debug` `DebugProbes` | Full state machine, including suspension points. | ❌ | Relies on JVM agent attachment (`java.lang.instrument` / ByteBuddy), which Android does not support. JVM unit tests only. |
| AGP bytecode instrumentation (`AsmClassVisitorFactory`) | Could hook `BaseContinuationImpl.resumeWith` or suspend-point state machines. | ✅ | Possible future opt-in Gradle plugin. Heavy, version-fragile; out of scope for v1. |

## What Phase 3 will report

| Event | Source | Confidence |
|---|---|---|
| `COROUTINE_CREATED` (id, parent id, name, dispatcher) | `copyForChild` / explicit context element | OBSERVED |
| `COROUTINE_RUNNING` (thread) | `updateThreadContext` | OBSERVED |
| `COROUTINE_PAUSED` (thread, slice duration) | `restoreThreadContext` while the `Job` is still active | OBSERVED (the thread was released) |
| `COROUTINE_COMPLETED` / `CANCELLED` / `FAILED` | `invokeOnCompletion` | OBSERVED |
| Time executing | sum of RUNNING→PAUSED slices | derived from OBSERVED events |
| Time not executing ("suspended") | lifetime minus executing time | INFERRED |

ThreadScope will **not** emit an event named "suspended". A `restoreThreadContext` means the coroutine
stopped running on a thread. That happens on a real suspension, and also on `yield()` or a
re-dispatch, and the context element cannot tell these apart. Calling every slice end a
suspension would be the kind of fabrication the brief forbids. Suspension calls that complete
without suspending produce no slice boundary at all, so they are invisible. Both cases go into
LIMITATIONS.md.

## Identity without retention

- Each instrumented coroutine gets a `Long` id from a process-wide counter, stored in the element.
- No `Job`, `CoroutineScope` or continuation is stored in any ThreadScope structure. Lookups that
  need the parent use the id captured at creation.
- Per-coroutine bookkeeping lives in the element instance (which the coroutine owns), so it is
  collected with the coroutine.

## Integration shape

```kotlin
val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + ThreadScope.coroutineContext("ApplicationScope"))
```

`coroutineContext()` returns a `CoroutineContext.Element`, so `+` preserves every other element.
Children inherit (and copy) the element, which gives automatic hierarchy for every coroutine
launched from an instrumented scope. Coroutines outside such scopes are not observed, and the
docs will say so.

`traceSuspend(name) { }` will add a trace frame to the coroutine context (not to a thread-local), so
nesting survives thread switches. A resumption on a different thread from the previous slice
emits an OBSERVED `THREAD_TRANSITION`.

## Validation plan

Phase 3 tests will check, on deterministic `StandardTestDispatcher` and on real multi-threaded
dispatchers:

- every `RUNNING` has a matching `PAUSED` or terminal event on the same thread;
- slice counts match the number of real dispatches in controlled scenarios (`delay`, `yield`,
  `withContext` switches);
- no slice events for suspend calls that return without suspending;
- parent/child ids match `Job` relationships in the test;
- after completion, no strong references remain (verified with `WeakReference` + GC in JVM tests).
