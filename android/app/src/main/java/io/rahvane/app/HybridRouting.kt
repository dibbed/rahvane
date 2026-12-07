package io.rahvane.app

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLException

internal data class HybridResult(val plan: Plan, val fallbackRegion: OfflineRegion? = null)

private fun allowsOfflineFallback(error: Exception): Boolean {
    if (error !is ConnectException && error !is NoRouteToHostException &&
        error !is SocketTimeoutException && error !is UnknownHostException) return false
    var cause: Throwable? = error
    repeat(16) {
        val current = cause ?: return true
        if (current is SSLException || current is CertificateException ||
            current is CancellationException || current is ApiFailure) return false
        cause = current.cause
    }
    return false
}

internal fun planWithFallback(
    allowFallback: Boolean, preferred: OfflineRegion?, origin: Coordinate, destination: Coordinate,
    distancePenalty: Int, availableRegions: () -> List<OfflineRegion>,
    online: () -> Plan, offline: (OfflineRegion) -> Plan,
): HybridResult {
    try {
        return HybridResult(online())
    } catch (error: Exception) {
        // The native planner cannot apply the server's distance preference.
        if (!allowFallback || distancePenalty != 0 || !allowsOfflineFallback(error)) throw error
        val region = coveringRegion(availableRegions(), preferred, origin, destination) ?: throw error
        return HybridResult(offline(region), region)
    }
}
