package io.github.nitsuya.aa.display.util

enum class CarGpsOverrideMode(val configValue: String) {
    SYSTEM("system"),
    MOCK("mock");

    companion object {
        fun fromConfig(value: String?): CarGpsOverrideMode {
            return when (value?.lowercase()) {
                MOCK.configValue -> MOCK
                else -> SYSTEM
            }
        }
    }
}

data class DecodedCarLocation(
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float?,
    val altitude: Double?,
    val speed: Float?,
    val bearing: Float?,
)

object CarGpsPolicy {
    const val DEFAULT_STALE_TIMEOUT_SEC = 5
    const val MAX_STALE_TIMEOUT_SEC = 3_600
    const val DEFAULT_STALE_TIMEOUT_MS = DEFAULT_STALE_TIMEOUT_SEC * 1_000L
    const val AUX_SENSOR_FRESH_MS = 2_000L
    const val MAX_EVENT_TIMESTAMP_SKEW_NANOS = 2_000_000_000L
    const val SENSOR_RATE_FASTEST = 0
    const val SENSOR_RATE_FAST = 1
    const val SENSOR_RATE_NORMAL = 3

    private const val LOC_FLAG_LATITUDE = 0x01
    private const val LOC_FLAG_LONGITUDE = 0x02
    private const val LOC_FLAG_ACCURACY = 0x04
    private const val LOC_FLAG_ALTITUDE = 0x08
    private const val LOC_FLAG_SPEED = 0x10
    private const val LOC_FLAG_BEARING = 0x20

    // Android Auto 18.1 CarSensorManagerImpl.registerListener accepts 0 (FASTEST), 1 (FAST), 3 (NORMAL)
    // and rejects SENSOR_RATE_UI (2). Prefer FASTEST so head units deliver minimum-latency updates.
    val PREFERRED_CAR_SENSOR_RATES = listOf(SENSOR_RATE_FASTEST, SENSOR_RATE_FAST, SENSOR_RATE_NORMAL)

    fun staleTimeoutSecondsToMs(seconds: Int): Long {
        if (seconds <= 0) return 0L
        return seconds.coerceAtMost(MAX_STALE_TIMEOUT_SEC) * 1_000L
    }

    fun isCarGpsSourceActive(overrideEnabled: Boolean, statusActive: Boolean): Boolean =
        overrideEnabled && statusActive

    fun isFresh(
        lastUpdateElapsedMs: Long?,
        nowElapsedMs: Long,
        staleTimeoutMs: Long = DEFAULT_STALE_TIMEOUT_MS,
    ): Boolean {
        if (lastUpdateElapsedMs == null) return false
        if (staleTimeoutMs <= 0L) return true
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
        if (carSpeedMps != null && carSpeedMps.isFinite() && carSpeedMps >= 0f) {
            return carSpeedMps
        }
        if (hasLocationSpeed && locationSpeed != null && locationSpeed.isFinite() && locationSpeed >= 0f) {
            return locationSpeed
        }
        return null
    }

    fun resolveEventElapsedNanos(
        eventTimestampNanos: Long,
        nowElapsedNanos: Long,
        maxPastSkewNanos: Long = MAX_EVENT_TIMESTAMP_SKEW_NANOS,
    ): Long {
        if (eventTimestampNanos > 0L) {
            val ageNanos = nowElapsedNanos - eventTimestampNanos
            if (ageNanos in 0L..maxPastSkewNanos) {
                return eventTimestampNanos
            }
        }
        return nowElapsedNanos
    }

    fun resolveWallTimeMs(
        nowMs: Long,
        nowElapsedNanos: Long,
        resolvedElapsedNanos: Long,
    ): Long {
        val lagMs = (nowElapsedNanos - resolvedElapsedNanos).coerceAtLeast(0L) / 1_000_000L
        return nowMs - lagMs
    }

    fun mpsToKmh(mps: Float): Float = mps * 3.6f

    fun summarizeSensorError(throwable: Throwable?): String? {
        if (throwable == null) return null
        val msg = throwable.message.orEmpty()
        return when (throwable) {
            is SecurityException -> when {
                msg.contains("ACCESS_FINE_LOCATION", ignoreCase = true) -> "NO_FINE_PERM"
                msg.contains("CAR_SPEED", ignoreCase = true) -> "NO_SPD_PERM"
                else -> "SEC"
            }
            is IllegalArgumentException -> if (msg.contains("rate", ignoreCase = true)) "BAD_RATE" else "BAD_ARG"
            is IllegalStateException -> "NOT_CONN"
            else -> throwable.javaClass.simpleName.ifBlank { "ERR" }.take(16)
        }
    }

    private fun readLeInt32(bytesAsInts: IntArray, offset: Int): Int {
        return (bytesAsInts[offset] and 0xFF) or
            ((bytesAsInts[offset + 1] and 0xFF) shl 8) or
            ((bytesAsInts[offset + 2] and 0xFF) shl 16) or
            ((bytesAsInts[offset + 3] and 0xFF) shl 24)
    }

    fun decodeCarLocation(intValues: IntArray?, floatValues: FloatArray?): DecodedCarLocation? {
        if (intValues == null || intValues.isEmpty()) return null
        val flags = intValues[0]
        if ((flags and LOC_FLAG_LATITUDE) == 0 || (flags and LOC_FLAG_LONGITUDE) == 0) {
            return null
        }

        val isGmsPackedBytes = intValues.size >= 9 && (1..8).all { intValues[it] in -128..127 }
        val lat: Double
        val lon: Double
        when {
            isGmsPackedBytes -> {
                lat = readLeInt32(intValues, 1) * 1.0e-7
                lon = readLeInt32(intValues, 5) * 1.0e-7
            }
            intValues.size >= 3 -> {
                lat = intValues[1] * 1.0e-7
                lon = intValues[2] * 1.0e-7
            }
            floatValues != null && floatValues.size >= 2 -> {
                lat = floatValues[0].toDouble()
                lon = floatValues[1].toDouble()
            }
            else -> return null
        }

        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
            return null
        }

        val accuracy = if ((flags and LOC_FLAG_ACCURACY) != 0 &&
            floatValues != null && floatValues.size > 2 &&
            floatValues[2].isFinite() && floatValues[2] > 0f
        ) {
            floatValues[2]
        } else {
            null
        }
        val altitude = if ((flags and LOC_FLAG_ALTITUDE) != 0 &&
            floatValues != null && floatValues.size > 3 &&
            floatValues[3].isFinite()
        ) {
            floatValues[3].toDouble()
        } else {
            null
        }
        val speed = if ((flags and LOC_FLAG_SPEED) != 0 &&
            floatValues != null && floatValues.size > 4 &&
            floatValues[4].isFinite() && floatValues[4] >= 0f
        ) {
            floatValues[4]
        } else {
            null
        }
        val bearing = if ((flags and LOC_FLAG_BEARING) != 0 &&
            floatValues != null && floatValues.size > 5 &&
            floatValues[5].isFinite()
        ) {
            normalizeBearing(floatValues[5])
        } else {
            null
        }

        return DecodedCarLocation(
            latitude = lat,
            longitude = lon,
            accuracy = accuracy,
            altitude = altitude,
            speed = speed,
            bearing = bearing,
        )
    }
}
