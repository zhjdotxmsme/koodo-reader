package com.koodoreader.reader.debug

import android.app.Application
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.didichuxing.doraemonkit.DoKit
import com.koodoreader.reader.BuildConfig

/**
 * Wraps DoKit (DoraemonKit) initialization so that the debug toolkit is only
 * enabled in debug builds and never leaks into release builds.
 *
 * DoKit is integrated as a `debugImplementation` dependency; the no-op artifact
 * is used for release, but this wrapper additionally guards the init call with
 * [BuildConfig.DEBUG] and swallows any unexpected initialization errors so the
 * app can still launch if the toolkit is incompatible with a future AGP or
 * Android version.
 */
object DoKitInitializer {

    private const val TAG = "DoKitInitializer"

    /**
     * Whether the initializer is allowed to run. Replaceable in unit tests so
     * the decision can be forced without relying on [BuildConfig.DEBUG].
     *
     * `internal` + [VisibleForTesting]: production code inside this module
     * could still change it, but no other module can, and the annotation
     * states that it exists for tests.
     */
    @JvmStatic
    @VisibleForTesting
    internal var enabledProvider: () -> Boolean = { BuildConfig.DEBUG }

    /**
     * The actual DoKit install logic. Replaceable in unit tests to avoid
     * touching the real Android framework or DoKit internals.
     */
    @JvmStatic
    @VisibleForTesting
    internal var installer: (Application) -> Unit = { application ->
        DoKit.Builder(application)
            .productId("") // platform features are not used; keep empty.
            .disableUpload() // do not send any app info to DoKit servers.
            // The tool panel is opened from Settings → Developer tools
            // (DoKitInitializer.showToolPanel), so no floating icon is needed.
            .alwaysShowMainIcon(false)
            .build()
    }

    /**
     * Opens DoKit's tool panel on the current Activity.
     *
     * This is the only entry point now that the floating icon is gone; the
     * Settings screen shows a "Developer tools" row in debug builds. The
     * release no-op artifact declares the same method, so it compiles (and
     * does nothing) there.
     */
    @JvmStatic
    fun showToolPanel() {
        if (!enabledProvider()) return
        runCatching {
            // dokitx-no-op（release/benchmark 变体）不声明 showToolPanel 静态方法，
            // 直接调用在 release 编译不过；反射调用。release 由 enabledProvider
            // 早退，反射路径只在带完整 SDK 的 debug 变体上执行。
            DoKit::class.java.getMethod("showToolPanel").invoke(null)
        }
            .onFailure { Log.e(TAG, "Failed to open the DoKit tool panel.", it) }
    }

    /**
     * Initializes DoKit when [enabledProvider] returns true.
     *
     * @return true if initialization was attempted and succeeded, false if it
     *         was skipped or the installer threw.
     */
    @JvmStatic
    fun install(application: Application): Boolean {
        if (!enabledProvider()) {
            Log.i(TAG, "DoKit disabled for this build/flavor.")
            return false
        }
        return try {
            installer(application)
            Log.i(TAG, "DoKit initialized.")
            true
        } catch (error: Exception) {
            // DoKit is a debug-only tool; never crash the app because of it.
            // Only Exception is caught on purpose: swallowing an Error (an
            // OutOfMemoryError, or the NoClassDefFoundError of a broken
            // dependency) would hide the very failure this guard exists for.
            Log.e(TAG, "Failed to initialize DoKit, continuing without it.", error)
            false
        }
    }
}
