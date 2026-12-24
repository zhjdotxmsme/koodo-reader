// P1-7 — biometric unlock for private books.
//
// Spec: 「生物识别解锁（BiometricPrompt）+ 失败不泄露书名」. The gate is a
// plain helper (not a composable) so it is testable: the caller supplies the
// fragment activity, the gate returns whether the session is unlocked.
//
// Failure-privacy rule: the prompt's title never includes a book name — it is
// a generic "Unlock private books" line, and the shelf shows blurred/placeholder
// covers for private rows while the gate is closed (see LibraryScreen).
package com.koodoreader.reader.shell

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Session-scoped private-books unlock gate.
 *
 * One successful confirmation unlocks the session (until the process dies or
 * [lock] is called) — asking for a fingerprint on every interaction would be
 * hostile; the spec asks for an unlock before private content shows.
 */
class PrivateBooksGate(private val prefs: LibraryPrefs) {

    private val _unlockedFlow = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Reactive session unlock state so every screen reacts to lock/unlock. */
    val unlockedFlow: kotlinx.coroutines.flow.StateFlow<Boolean> = _unlockedFlow

    /** Whether the session has been unlocked (process-scoped, resets on kill). */
    @Volatile
    var unlocked: Boolean = false
        private set

    fun lock() {
        unlocked = false
        _unlockedFlow.value = false
    }

    /** Explicitly grant session unlock when device has no biometric/credential enrolled. */
    fun grantSessionUnlock() {
        unlocked = true
        _unlockedFlow.value = true
    }

    /** Device has any biometric/credential authenticator enrolled. */
    fun canAuthenticate(activity: FragmentActivity): Boolean {
        val manager = BiometricManager.from(activity)
        val can = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        )
        return can == BiometricManager.BIOMETRIC_SUCCESS
    }

    /**
     * Shows the system prompt; [onResult] gets true on success.
     *
     * The prompt is intentionally GENERIC — no book title, no count — so a
     * failed or shoulder-surfed attempt leaks nothing.
     */
    fun showUnlockPrompt(
        activity: FragmentActivity,
        onResult: (success: Boolean) -> Unit,
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlocked = true
                    _unlockedFlow.value = true
                    onResult(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    // 用户取消 / 设备无凭据都算失败；不区分（不泄露任何信息）。
                    onResult(false)
                }
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(UNLOCK_TITLE)
                .setSubtitle(UNLOCK_SUBTITLE)
                .setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                )
                .build(),
        )
    }

    /**
     * Whether private content may be shown now: the session is unlocked.
     * (The shelf's own [LibraryPrefs.showPrivate] is the *intent* switch;
     * this gate is the *credential* check in front of it.)
     */
    fun mayShowPrivate(): Boolean = unlocked

    companion object {
        // Generic strings — never a book name (failure-privacy rule).
        const val UNLOCK_TITLE = "Unlock private books"
        const val UNLOCK_SUBTITLE = "Confirm to show your private shelf"

        /** Process-wide gate (one unlock per app session). */
        @Volatile
        private var shared: PrivateBooksGate? = null

        fun shared(prefs: LibraryPrefs): PrivateBooksGate =
            shared ?: synchronized(this) {
                shared ?: PrivateBooksGate(prefs).also { shared = it }
            }
    }
}
