# Contributing

Thanks for helping improve ThreadScope.

## Setup

- JDK 17, Android SDK with platform 36.
- `./gradlew build` must pass before you open a PR (CI runs the same command).

## Ground rules

1. **No fabricated data.** A new event type must state its `Confidence` and the exact
   mechanism that produces it. If a signal is inferred, label it `INFERRED` and document the gap
   in `docs/LIMITATIONS.md`.
2. **Hot paths stay lock-free and non-blocking.** Anything called from `trace` or `submit` must
   not lock, wait, do I/O, or throw into application code.
3. **Bounded memory.** No unbounded collections. No retained `Context`, `Activity`, `View`,
   `Job` or `CoroutineScope`.
4. **Module boundaries.** `threadscope-core` must not depend on Android or Compose. Feature
   modules depend on `core`, not on each other.
5. **Public API.** Explicit API mode is on. No data classes in the public API. SPI types need
   `@ThreadScopeInternalApi`. Document every public declaration.
6. **Tests.** Every behaviour change comes with JVM unit tests. Concurrency code needs a
   multi-threaded test.

## Commits and releases

- Conventional, descriptive commit messages. Update `CHANGELOG.md` under *Unreleased*.
- Releases: set `VERSION_NAME`, tag `vX.Y.Z`; `.github/workflows/release.yml` publishes to Maven Central.
- Versioning follows [Semantic Versioning](https://semver.org). Before 1.0, minor versions may break APIs.
