package com.koodoreader.reader

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全局崩溃捕获，多渠道兜底，保证"总能拿回日志"，且**绝不影响 App 启动**。
 *
 * 日志落点（任一可行即可取回）：
 *  1. **内建存储** `/data/data/com.koodoreader/files/crash.log` —— 无需权限，恒可写（adb 可取）。
 *  2. **外置存储** `/sdcard/Android/data/com.koodoreader/files/crash-logs/crash.log` —— 文件管理器可见。
 *  3. **logcat** tag `KoodoCrashLog`。
 *
 * 不弹启动崩溃提示、不自动读写剪贴板（自用阅读时保留剪贴板内容）。
 * 设计原则：崩溃记录器自己绝不能成为崩溃源，所有 IO/服务调用都静默吞异常。
 */
object CrashLogWriter {

    private const val TAG = "KoodoCrashLog"
    private var appContext: Context? = null
    private var internalFile: File? = null
    private var externalFile: File? = null
    private var threadHandlerBackup: Thread.UncaughtExceptionHandler? = null

    /** 由 [KoodoReaderApp.onCreate] 调用。保证**永不抛出异常**。 */
    fun install(context: Context) {
        val app = context.applicationContext
        appContext = app

        // 1) 内建存储：恒可写、无需权限（首选的"保底文件"）
        internalFile = try {
            val f = File(app.filesDir, "crash.log")
            runCatching { f.parentFile?.mkdirs() }
            f
        } catch (_: Throwable) { null }

        // 2) 外置存储：文件管理器可见
        externalFile = try {
            val dir = app.getExternalFilesDir("crash-logs")
            if (dir == null) null
            else {
                runCatching { dir.mkdirs() }
                File(dir, "crash.log")
            }
        } catch (_: Throwable) { null }

        // 启动即写一条（任何失败都被吞）
        tryWriteStartup(app)

        threadHandlerBackup = try { Thread.getDefaultUncaughtExceptionHandler() } catch (_: Throwable) { null }
        try {
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    handleCrash(thread, throwable)
                } catch (_: Throwable) { }
                try {
                    threadHandlerBackup?.uncaughtException(thread, throwable)
                } catch (_: Throwable) { }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "failed to install handler", t)
        }
        Log.i(TAG, "installed. internal=${internalFile?.absolutePath} external=${externalFile?.absolutePath}")
    }

    // ── 崩溃处理 ─────────────────────────────────────────────────────────────
    private fun handleCrash(thread: Thread, throwable: Throwable) {
        val text = buildCrashText(thread, throwable)
        tryWrite(text)
        Log.e(TAG, "CRASH\n$text")
    }

    /** 把崩溃文本追加到所有可行文件。 */
    private fun tryWrite(text: String) {
        try { internalFile?.appendText(text) } catch (_: Throwable) { }
        try { externalFile?.appendText(text) } catch (_: Throwable) { }
    }

    private fun buildCrashText(thread: Thread, throwable: Throwable): String = buildString {
        appendLine()
        appendLine("══════════════ CRASH @ ${time()} ══════════════")
        appendLine("  app    : ${contextInfo()}")
        appendLine("  thread : ${thread.name} (id=${thread.id})")
        appendLine("  class  : ${throwable.javaClass.name}")
        appendLine("  message: ${throwable.message}")
        appendLine()
        try {
            val w = java.io.StringWriter()
            throwable.printStackTrace(java.io.PrintWriter(w, true))
            w.toString().lines().forEach { appendLine("  $it") }
        } catch (_: Throwable) { }

        var cause = throwable.cause
        var depth = 1
        while (cause != null) {
            appendLine("  ── CAUSE #$depth: ${cause.javaClass.name}: ${cause.message} ──")
            try {
                val cw = java.io.StringWriter()
                cause.printStackTrace(java.io.PrintWriter(cw, true))
                cw.toString().lines().forEach { appendLine("    $it") }
            } catch (_: Throwable) { }
            cause = cause.cause
            depth++
        }
        appendLine("══════════════════════════════════════════")
    }

    private fun contextInfo(): String {
        val app = appContext ?: return "unknown"
        return try {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            "${app.packageName} v${info.versionName}(${info.versionCode}) " +
                "android=${android.os.Build.VERSION.RELEASE} sdk=${android.os.Build.VERSION.SDK_INT} " +
                "device=${android.os.Build.MANUFACTURER}/${android.os.Build.MODEL}"
        } catch (_: Throwable) {
            "unknown"
        }
    }

    private fun tryWriteStartup(app: Context) {
        val line = buildString {
            appendLine("══════════════════════════════════════════")
            appendLine("  [STARTUP] ${time()}")
            appendLine("  " + contextInfo())
            appendLine("  log paths:")
            appendLine("    internal: ${internalFile?.absolutePath}")
            appendLine("    external: ${externalFile?.absolutePath}")
            if (internalFile == null && externalFile == null) appendLine("    !! NO FILE PATH AVAILABLE — check logcat tag KoodoCrashLog !")
        }
        tryWrite(line)
        Log.i(TAG, "startup\n$line")
    }

    private fun time(): String = try {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
    } catch (_: Throwable) {
        ""
    }
}
