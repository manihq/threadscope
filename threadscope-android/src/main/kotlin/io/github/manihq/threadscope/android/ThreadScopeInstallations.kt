package io.github.manihq.threadscope.android

import io.github.manihq.threadscope.ThreadScopeConfig
import io.github.manihq.threadscope.ThreadScopeInternalApi
import io.github.manihq.threadscope.android.thread.JvmThreadMonitor
import io.github.manihq.threadscope.collector.BoundedEventCollector
import io.github.manihq.threadscope.spi.MainThreadDetector
import io.github.manihq.threadscope.spi.ThreadScopeClock
import io.github.manihq.threadscope.spi.ThreadScopeInstallation

/** Builds the standard set of components: bounded collector + thread monitor. */
@ThreadScopeInternalApi
public object ThreadScopeInstallations {
    public fun standard(
        config: ThreadScopeConfig,
        mainThreadDetector: MainThreadDetector,
        clock: ThreadScopeClock = ThreadScopeClock.System,
    ): ThreadScopeInstallation = ThreadScopeInstallation(
        config = config,
        clock = clock,
        mainThreadDetector = mainThreadDetector,
        collectorFactory = { cfg, c -> BoundedEventCollector(cfg, c) },
        threadMonitorFactory = { recorder, cfg, collector -> JvmThreadMonitor(recorder, cfg, collector) },
    )
}
