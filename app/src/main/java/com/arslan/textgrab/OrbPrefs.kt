package com.arslan.textgrab

import android.content.Context

// SharedPreferences for recognition settings and floating orb appearance, plus a
// change listener so running services pick up edits from the settings sheet live.
object OrbPrefs {
    private const val PREFS = "orb_settings"
    private const val KEY_MODE = "ocr_mode" // "auto" | "force"
    private const val KEY_WHITELIST = "ocr_whitelist"
    private const val KEY_ORB_SIZE = "orb_size_dp"
    private const val KEY_ORB_OPACITY = "orb_opacity"
    private const val KEY_ORB_SNAP = "orb_snap"
    private const val KEY_CAPTURE_SHIZUKU = "capture_shizuku"
    private const val KEY_ORB_ONEHAND = "orb_onehand"
    private const val KEY_ORB_HAND = "orb_hand" // "right" | "left"
    private const val KEY_ORB_LOCK_HEIGHT = "orb_lock_height"
    private const val KEY_ORB_HEIGHT_PERCENT = "orb_height_percent"
    private const val KEY_ORB_ANGLE = "orb_angle_threshold" // degrees, 0 = off

    private val listeners = mutableListOf<() -> Unit>()

    fun mode(context: Context): String =
        prefs(context).getString(KEY_MODE, "auto") ?: "auto"

    fun setMode(context: Context, value: String) {
        prefs(context).edit().putString(KEY_MODE, value).apply()
        notifyChanged()
    }

    fun whitelist(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_WHITELIST, emptySet()) ?: emptySet()

    fun setWhitelist(context: Context, value: Set<String>) {
        prefs(context).edit().putStringSet(KEY_WHITELIST, value).apply()
        notifyChanged()
    }

    fun orbSizeDp(context: Context): Int = prefs(context).getInt(KEY_ORB_SIZE, 52)

    fun setOrbSizeDp(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_ORB_SIZE, value).apply()
        notifyChanged()
    }

    fun orbOpacity(context: Context): Int = prefs(context).getInt(KEY_ORB_OPACITY, 100)

    fun setOrbOpacity(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_ORB_OPACITY, value).apply()
        notifyChanged()
    }

    fun orbSnap(context: Context): Boolean = prefs(context).getBoolean(KEY_ORB_SNAP, true)

    fun setOrbSnap(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ORB_SNAP, value).apply()
        notifyChanged()
    }

    fun shizukuCapture(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CAPTURE_SHIZUKU, false)

    fun setShizukuCapture(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_CAPTURE_SHIZUKU, value).apply()
        notifyChanged()
    }

    // One-hand mode: the orb always snaps to the preferred side instead of the
    // nearest edge, so it stays within thumb reach.
    fun orbOnehand(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ORB_ONEHAND, false)

    fun setOrbOnehand(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ORB_ONEHAND, value).apply()
        notifyChanged()
    }

    fun orbHand(context: Context): String =
        prefs(context).getString(KEY_ORB_HAND, "right") ?: "right"

    fun setOrbHand(context: Context, value: String) {
        prefs(context).edit().putString(KEY_ORB_HAND, value).apply()
        notifyChanged()
    }

    // Snap the orb to a fixed vertical position instead of wherever it was dropped.
    fun orbLockHeight(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ORB_LOCK_HEIGHT, false)

    fun setOrbLockHeight(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ORB_LOCK_HEIGHT, value).apply()
        notifyChanged()
    }

    fun orbHeightPercent(context: Context): Int =
        prefs(context).getInt(KEY_ORB_HEIGHT_PERCENT, 70)

    fun setOrbHeightPercent(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_ORB_HEIGHT_PERCENT, value).apply()
        notifyChanged()
    }

    // When dragging the orb and releasing, a swipe at/above this angle from the
    // horizontal triggers capture directly; 0 disables the gesture.
    fun orbAngleThreshold(context: Context): Int =
        prefs(context).getInt(KEY_ORB_ANGLE, 0)

    fun setOrbAngleThreshold(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_ORB_ANGLE, value).apply()
        notifyChanged()
    }

    fun addListener(listener: () -> Unit) {
        synchronized(listeners) { listeners.add(listener) }
    }

    fun removeListener(listener: () -> Unit) {
        synchronized(listeners) { listeners.remove(listener) }
    }

    fun notifyChanged() {
        synchronized(listeners) {
            listeners.toList().forEach { listener -> runCatching { listener() } }
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
