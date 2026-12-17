package com.koodoreader.reader

import android.app.Application
import com.koodoreader.feature.crash.CrashMonitoring
import com.koodoreader.reader.debug.DoKitInitializer
import com.koodoreader.reader.shell.installTtsCloudRuntime
import com.koodoreader.reader.zhconvert.ZhConvertBridge

/**
 * Application entry point. WebView shell host for the webview track; the
 * native track adds startup hooks:
 *  - registering the device-side SQLite engine (framework sqlite) for the
 *    desktop .db bridge — sqlite-jdbc's natives don't exist on Android, so it
 *    must never run there;
 *  - the P6 简繁转换 bridge: binds the pure-JVM `:core:locale`
 *    ZhConvertSettingsStore port to DataStore and installs the layout-pipeline
 *    text transform hook (docs/p6-zh-locale-design.md §4.1).
 *  - DoKit in-app debug toolkit (debug builds only): floating panel with layout
 *    boundaries, view hierarchy and memory/CPU metrics.
 */
class KoodoReaderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLogWriter.install(this)
        AndroidDesktopDb.install()
        ZhConvertBridge.install(this)
        // Cloud TTS runtime (engine factory + encrypted credentials + HTTP
        // transport) for the TTS foreground service.
        installTtsCloudRuntime(this)
        DoKitInitializer.install(this)
        // Process-wide uncaught-exception handler + breadcrumb ring (redaction-only,
        // NoopCrashBackend by default — no data leaves the device until a real backend
        // is attached with user consent; see :feature:crash CrashMonitoring docs).
        CrashMonitoring.install()
        CrashMonitoring.breadcrumb("app", "onCreate")
        // P1-5 自动同步策略层：进程级 attach，autoSync 开启时恢复间隔轮询。
        // 不在 onCreate 里做 IO；轮询协程自己管理自己的调度。
        com.koodoreader.reader.shell.SyncAutoHolder.attach(
            this,
            kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.Dispatchers.Default + kotlinx.coroutines.SupervisorJob(),
            ),
        ).startPolling()
    }
}
