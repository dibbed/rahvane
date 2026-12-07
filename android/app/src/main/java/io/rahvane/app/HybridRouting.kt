package io.rahvane.app

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal data class HybridResult(val plan: Plan, val usedFallback: Boolean)

internal fun planWithFallback(
    allowFallback: Boolean, region: OfflineRegion?, origin: Coordinate, destination: Coordinate,
    online: () -> Plan, offline: () -> Plan,
): HybridResult {
    try {
        return HybridResult(online(), false)
    } catch (error: Exception) {
        val transportFailure = error is ConnectException || error is NoRouteToHostException ||
            error is SocketTimeoutException || error is UnknownHostException
        if (!allowFallback || !transportFailure || region?.contains(origin) != true ||
            !region.contains(destination)) throw error
        return HybridResult(offline(), true)
    }
}
