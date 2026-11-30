# Roadmap

| Phase | Scope | Status |
|---|---|---|
| 1 | Feasibility, architecture, module graph, event model, API design, capability matrix | ✅ [ARCHITECTURE.md](ARCHITECTURE.md), [API_DESIGN.md](API_DESIGN.md), [COROUTINE_MONITORING.md](COROUTINE_MONITORING.md) |
| 2 | Thread monitoring, event collection, tracing, tests | ✅ |
| 3 | `threadscope-coroutines`: `ThreadScope.coroutineContext()`, coroutine lifecycle events, hierarchy, `traceSuspend`, instrumentation-accuracy tests | next |
| 4 | `threadscope-executors` wrappers; main-thread thresholds, slow-operation warnings, frame metrics, StrictMode | |
| 5 | `threadscope-compose`: overview, thread explorer, coroutine explorer, timeline (lanes, zoom, selection), hierarchy, event details | |
| 6 | Benchmarks, sample app, remaining docs (EXECUTOR_MONITORING.md), first Maven Central release | |
