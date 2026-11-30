@file:JvmName("ThreadScopeAndroid")
@file:OptIn(ThreadScopeInternalApi::class)

package io.github.manihq.threadscope.android

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Looper
import io.github.manihq.threadscope.ThreadScope
import io.github.manihq.threadscope.ThreadScopeConfig
import io.github.manihq.threadscope.ThreadScopeInternalApi
import io.github.manihq.threadscope.spi.MainThreadDetector

/**
 * Installs ThreadScope for an Android application.
 *
 * ```
 * class App : Application() {
 *     override fun onCreate() {
 *         super.onCreate()
 *         ThreadScope.initialize(this) {
 *             enabled = BuildConfig.DEBUG
 *             monitorThreads = true
 *             eventBufferCapacity = 5_000
 *         }
 *     }
 * }
 * ```
 *
 * `enabled` defaults to whether the app is debuggable, so release builds stay silent unless
 * explicitly enabled. Only `applicationInfo` is read from [context]; no `Context`, `Activity`
 * or `View` is retained. Calling it again replaces the previous installation.
 * Safe to call from any thread; performs no I/O.
 */
public fun ThreadScope.initialize(
    context: Context,
    block: ThreadScopeConfig.Builder.() -> Unit = {},
) {
    val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    val config = ThreadScopeConfig.build {
        enabled = debuggable
        block()
    }
    install(ThreadScopeInstallations.standard(config, AndroidMainThreadDetector))
}

/** Main thread = the thread of [Looper.getMainLooper]. */
internal object AndroidMainThreadDetector : MainThreadDetector {
    override fun mainThread(): Thread = Looper.getMainLooper().thread
}
