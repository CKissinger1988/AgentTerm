package dev.clydevibe.env

import android.content.Intent
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** App-private signing key for explicit internal session-launch intents. */
internal object SessionLaunchAuthority {
    const val ACTION = "dev.clydevibe.OPEN_SESSION"
    const val EXTRA_KIND = "kind"
    const val EXTRA_WORKING_DIRECTORY = SessionLaunchPolicy.WORKING_DIRECTORY_EXTRA
    private const val EXTRA_ISSUED_AT = "dev.clydevibe.extra.SESSION_LAUNCH_ISSUED_AT"
    private const val EXTRA_TOKEN = "dev.clydevibe.extra.SESSION_LAUNCH_TOKEN"
    private const val EXTRA_PURPOSE = "dev.clydevibe.extra.SESSION_LAUNCH_PURPOSE"
    private const val KEY_ALIAS = "clydevibe.session-launch.hmac.v1"
    @Volatile private var cachedKey: SecretKey? = null

    @Synchronized private fun secret(): SecretKey {
        cachedKey?.let { return it }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { cachedKey = it; return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build())
        return generator.generateKey().also { cachedKey = it }
    }

    fun authorize(intent: Intent, kind: SessionKind, workingDirectory: String = "/root",
        purpose: SessionLaunchPolicy.Purpose = SessionLaunchPolicy.Purpose.INTERNAL): Intent {
        val issuedAt = System.currentTimeMillis()
        // Malformed internal paths are routed to the fail-closed review, not a caller crash.
        val token = if (SessionLaunchPolicy.validDirectory(workingDirectory))
            runCatching { SessionLaunchPolicy.issue(secret(), kind.name, workingDirectory, issuedAt, purpose) }.getOrNull() else null
        intent.setAction(ACTION)
            .putExtra(EXTRA_KIND, kind.name)
            .putExtra(EXTRA_WORKING_DIRECTORY, workingDirectory)
            .putExtra(EXTRA_ISSUED_AT, issuedAt)
            .putExtra(EXTRA_PURPOSE, purpose.name)
        if (token != null) intent.putExtra(EXTRA_TOKEN, token) else intent.removeExtra(EXTRA_TOKEN)
        return intent
    }

    fun verified(intent: Intent): SessionKind? = runCatching {
        if (intent.action != ACTION) return null
        val kindName = intent.getStringExtra(EXTRA_KIND) ?: return null
        val directory = intent.getStringExtra(EXTRA_WORKING_DIRECTORY) ?: "/root"
        val issuedAt = intent.getLongExtra(EXTRA_ISSUED_AT, 0L)
        val token = intent.getStringExtra(EXTRA_TOKEN)
        val purpose = SessionLaunchPolicy.Purpose.valueOf(intent.getStringExtra(EXTRA_PURPOSE) ?: return null)
        if (!SessionLaunchPolicy.accepts(secret(), kindName, directory, issuedAt, token, System.currentTimeMillis(), purpose)) return null
        SessionKind.valueOf(kindName)
    }.getOrNull()

    /** A bounded, displayable candidate for an explicit user-confirmation dialog. */
    fun reviewedCandidate(intent: Intent): Pair<SessionKind, String>? = runCatching {
        if (intent.action != ACTION) return null
        val kind = SessionKind.valueOf(intent.getStringExtra(EXTRA_KIND) ?: return null)
        val directory = intent.getStringExtra(EXTRA_WORKING_DIRECTORY) ?: "/root"
        if (!SessionLaunchPolicy.validDirectory(directory)) return null
        kind to directory
    }.getOrNull()

    fun clear(intent: Intent) {
        intent.removeExtra(EXTRA_KIND)
        intent.removeExtra(EXTRA_WORKING_DIRECTORY)
        intent.removeExtra(EXTRA_ISSUED_AT)
        intent.removeExtra(EXTRA_TOKEN)
        intent.removeExtra(EXTRA_PURPOSE)
    }
}
