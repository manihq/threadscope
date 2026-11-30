# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project adheres to
[Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added
- Phase 1 design: architecture, feasibility study, module graph, event model, public API
  design, monitoring capability matrix, coroutine instrumentation study.
- `threadscope-core`: `ExecutionEvent` model with observability confidence, immutable
  `ThreadScopeConfig`, `ThreadScope` facade, synchronous `trace` with nesting, exception capture,
  explicit cross-thread propagation (`captureContext`, `continueTrace`, `wrap`) and observed thread
  transitions, sessions, no-op mode before installation.
- `threadscope-collector`: lock-free bounded ring buffer, `DROP_OLDEST` / `DROP_NEWEST` overflow
  policies, event filtering, deterministic trace-coherent sampling, age-based retention,
  live event stream, batching operator, JSON Lines exporter, collection statistics.
- `threadscope-android`: `ThreadScope.initialize(context)`, `Looper`-based main-thread
  detection, thread snapshots, background sampler with inferred thread lifecycle events.
- `threadscope-testing`: `ThreadScopeRule`, `FakeThreadScopeClock`, `ThreadScopeTesting`.
- Gradle convention plugins, version catalog, GitHub Actions CI and Maven Central release workflow.
