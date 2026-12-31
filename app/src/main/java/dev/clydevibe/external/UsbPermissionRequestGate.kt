package dev.clydevibe.external

import java.util.UUID

/** One pending, explicitly requested Android USB permission callback. */
internal class UsbPermissionRequestGate {
    data class Request(val token: String, val deviceId: Int, val deviceName: String, val issuedAt: Long)

    companion object {
        const val MAX_AGE_MS = 5 * 60_000L
    }

    private var pending: Request? = null

    @Synchronized
    fun create(deviceId: Int, deviceName: String, now: Long): Request {
        return Request(UUID.randomUUID().toString(), deviceId, deviceName, now).also { pending = it }
    }

    /** Invalid/stale callbacks cannot consume a different device's pending approval. */
    @Synchronized
    fun consume(token: String?, deviceId: Int, deviceName: String, now: Long): Boolean {
        val request = pending ?: return false
        if (request.token != token || request.deviceId != deviceId || request.deviceName != deviceName) return false
        pending = null
        return request.issuedAt >= 0 && now >= request.issuedAt && now - request.issuedAt <= MAX_AGE_MS
    }

    @Synchronized
    fun cancel(request: Request? = null) {
        if (request == null || pending == request) pending = null
    }

    @Synchronized
    fun cancelDevice(deviceId: Int, deviceName: String) {
        if (pending?.let { it.deviceId == deviceId && it.deviceName == deviceName } == true) pending = null
    }
}
