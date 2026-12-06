package dev.ntfyphone

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent

/**
 * Optional lock on the app itself. Calls, transcripts and voicemail stay on this
 * phone, so a lost or borrowed phone should not hand them over.
 *
 * The gate is the phone's own screen lock (PIN, pattern, password or fingerprint)
 * through [KeyguardManager], so nothing here holds or invents a secret of its own.
 * The topic code is never touched by this lock.
 */
object AppLock {
    private const val FILE = "ntfy_phone_lock"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_UNLOCKED_AT = "unlocked_at"

    /** How long one confirmation lasts before the app asks again. */
    private const val UNLOCK_WINDOW_MS = 3 * 60_000L

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun keyguard(c: Context): KeyguardManager? =
        c.getSystemService(KeyguardManager::class.java)

    /** Off by default: a lock is opt-in. */
    fun enabled(c: Context): Boolean = sp(c).getBoolean(KEY_ENABLED, false)

    /**
     * Turning the lock off forgets the unlock, so switching it back on asks again.
     * The caller is responsible for confirming the phone lock before turning it on.
     */
    fun setEnabled(c: Context, on: Boolean) {
        val edit = sp(c).edit().putBoolean(KEY_ENABLED, on)
        if (!on) edit.remove(KEY_UNLOCKED_AT)
        edit.apply()
    }

    /** True when this phone has a PIN, pattern, password or enrolled biometric. */
    fun hasDeviceCredential(c: Context): Boolean =
        keyguard(c)?.isDeviceSecure == true

    /**
     * The system's own confirm-credential screen. Null when the phone has no
     * screen lock, in which case the lock cannot be turned on.
     */
    @Suppress("DEPRECATION")
    fun credentialIntent(c: Context): Intent? =
        runCatching {
            keyguard(c)?.createConfirmDeviceCredentialIntent(
                "Unlock Ntfy Phone",
                "Your PIN or fingerprint keeps the line private"
            )
        }.getOrNull()

    /** Called after a successful confirmation, so screens can open without asking again. */
    fun markUnlocked(c: Context) {
        sp(c).edit().putLong(KEY_UNLOCKED_AT, System.currentTimeMillis()).apply()
    }

    /** True while the last confirmation is still fresh; always true when the lock is off. */
    fun isUnlocked(c: Context): Boolean {
        if (!enabled(c)) return true
        val at = sp(c).getLong(KEY_UNLOCKED_AT, 0L)
        if (at <= 0L) return false
        return System.currentTimeMillis() - at < UNLOCK_WINDOW_MS
    }

    /**
     * One line at the top of every screen that shows something private.
     * Returns true when the screen may continue; false when [LockActivity] has been
     * opened and the caller must finish itself.
     */
    fun guard(a: Activity): Boolean {
        if (isUnlocked(a)) return true
        LockActivity.start(a)
        return false
    }
}
