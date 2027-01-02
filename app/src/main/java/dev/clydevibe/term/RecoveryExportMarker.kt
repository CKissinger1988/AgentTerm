package dev.clydevibe.term

import android.content.Context

/**
 * A local marker for an attempted SAF write. It contains only a timestamp.
 * SAF does not provide atomic rename or an authoritative completion receipt.
 */
internal object RecoveryExportMarker {
    private const val PREFS = "recovery_export_marker"
    private const val KEY = "attempt"
    private var writing = false
    private var unresolved = false

    enum class State { CLEAR, WRITING, UNCERTAIN }

    fun classify(present: Boolean, writing: Boolean): State = when {
        writing -> State.WRITING
        present -> State.UNCERTAIN
        else -> State.CLEAR
    }

    fun timestamp(value: String?): Long? = value?.toLongOrNull()?.takeIf { it > 0 && it.toString() == value }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized fun state(context: Context): State {
        val prefs = prefs(context)
        // A malformed marker is still an uncertain attempt.
        return classify(prefs.contains(KEY) || unresolved, writing)
    }

    @Synchronized fun attemptTime(context: Context): Long? =
        runCatching { timestamp(prefs(context).getString(KEY, null)) }.getOrNull()

    /** Persist before opening the document. Refuse another attempt while unresolved. */
    @Synchronized fun begin(context: Context, nowMs: Long): Boolean {
        val prefs = prefs(context)
        if (nowMs <= 0 || writing || unresolved || prefs.contains(KEY)) return false
        if (!prefs.edit().putString(KEY, nowMs.toString()).commit()) {
            unresolved = true
            return false
        }
        writing = true
        return true
    }

    /** Clear only after the output stream closed successfully. Failed writes retain the marker. */
    @Synchronized fun finish(context: Context, closedSuccessfully: Boolean): Boolean {
        val cleared = closedSuccessfully && prefs(context).edit().remove(KEY).commit()
        writing = false
        unresolved = !cleared
        return cleared
    }

    /** Owner acknowledgement never opens, rewrites or deletes a document. */
    @Synchronized fun acknowledge(context: Context): Boolean {
        if (writing) return false
        val cleared = prefs(context).edit().remove(KEY).commit()
        if (cleared) unresolved = false
        return cleared
    }
}
