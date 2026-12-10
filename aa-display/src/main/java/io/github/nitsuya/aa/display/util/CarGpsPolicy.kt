package io.github.nitsuya.aa.display.util

object CarGpsPolicy {
    const val DEFAULT_STALE_TIMEOUT_MS = 5_000L

    fun isFresh(
        lastUpdateElapsedMs: Long?,
        nowElapsedMs: Long,
        staleTimeoutMs: Long = DEFAULT_STALE_TIMEOUT_MS,
    ): Boolean {
        if (lastUpdateElapsedMs == null) return false
        val age = nowElapsedMs - lastUpdateElapsedMs
        return age in 0L..staleTimeoutMs
    }

    fun normalizeBearing(bearing: Float?): Float? {
        if (bearing == null || !bearing.isFinite()) return null
        val wrapped = bearing % 360f
        return if (wrapped < 0f) wrapped + 360f else wrapped
    }

    fun effectiveBearing(
        locationBearing: Float?,
        hasLocationBearing: Boolean,
        compassBearing: Float?,
    ): Float? {
        if (hasLocationBearing) {
            normalizeBearing(locationBearing)?.let { return it }
        }
        return normalizeBearing(compassBearing)
    }

    fun effectiveSpeedMps(
        locationSpeed: Float?,
        hasLocationSpeed: Boolean,
        carSpeedMps: Float?,
    ): Float? {
        if (hasLocationSpeed && locationSpeed != null && locationSpeed.isFinite() && locationSpeed >= 0f) {
            return locationSpeed
        }
        if (carSpeedMps != null && carSpeedMps.isFinite() && carSpeedMps >= 0f) {
            return carSpeedMps
        }
        return null
    }

    fun mpsToKmh(mps: Float): Float = mps * 3.6f
}
