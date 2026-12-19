package io.github.nitsuya.aa.display.ui.aa

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.support.car.Car
import android.support.car.hardware.CarSensorEvent
import android.support.car.hardware.CarSensorManager
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.nitsuya.aa.display.CoreApi
import io.github.nitsuya.aa.display.util.CarGpsOverrideMode
import io.github.nitsuya.aa.display.util.CarGpsPolicy
import io.github.nitsuya.aa.display.util.CarLocationHookPolicy

enum class GpsOverrideStatus {
    OFF,
    WAITING,
    ACTIVE,
    NO_PERMISSION,
    SYSTEM_UNAVAILABLE,
}

data class GpsDebugSnapshot(
    val carConnected: Boolean,
    val supportedSensors: Set<String>,
    val registeredSensors: Set<String>,
    val carLocation: Location?,
    val carUpdateElapsedMs: Long?,
    val compassBearing: Float?,
    val carSpeedMps: Float?,
    val deviceLocation: Location?,
    val deviceIsMock: Boolean,
    val hasDeviceLocationPermission: Boolean,
    val hasFineLocationPermission: Boolean,
    val carSensorDiagnostic: String?,
    val overrideEnabled: Boolean,
    val overrideMode: CarGpsOverrideMode,
    val staleTimeoutMs: Long,
    val overrideStatus: GpsOverrideStatus,
    val nowElapsedMs: Long,
)

class CarGpsBridge(
    private val context: Context,
    private val onStateChanged: (GpsDebugSnapshot) -> Unit,
) {
    companion object {
        private const val TAG = "AADisplay_CarGpsBridge"
        private const val TICK_INTERVAL_MS = 1_000L
        private val MOCK_PROVIDERS = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.FUSED_PROVIDER,
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private var carSensorManager: CarSensorManager? = null
    private var carConnected = false
    private val supportedSensors = LinkedHashSet<String>()
    private val registeredSensors = LinkedHashSet<String>()
    private var carSensorDiagnostic: String? = null
    private var lastFinePermissionState: Boolean? = null
    private var carLocation: Location? = null
    private var carUpdateElapsedMs: Long? = null
    private var compassBearing: Float? = null
    private var compassUpdateElapsedMs: Long? = null
    private var carSpeedMps: Float? = null
    private var carSpeedUpdateElapsedMs: Long? = null
    private var lastMockElapsedNanos: Long = 0L

    private var deviceLocation: Location? = null
    private var deviceListenerRegistered = false

    private var overrideEnabled = false
    private var overrideMode = CarGpsOverrideMode.SYSTEM
    private var staleTimeoutMs = CarGpsPolicy.DEFAULT_STALE_TIMEOUT_MS
    private var debugEnabled = false
    private var overrideStatus = GpsOverrideStatus.OFF
    private val activeTestProviders = LinkedHashSet<String>()
    private var systemInjectionActive = false
    private var mockPermissionDenied = false
    private var tickScheduled = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!tickScheduled) return
            maybeRetryCarSensors()
            evaluateStaleFallback()
            emitSnapshot()
            mainHandler.postDelayed(this, TICK_INTERVAL_MS)
        }
    }

    private val carSensorListener = CarSensorManager.OnSensorChangedListener { _, event ->
        if (event == null) return@OnSensorChangedListener
        mainHandler.post {
            handleCarSensorEvent(event)
        }
    }

    private val deviceLocationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            deviceLocation = Location(location)
            emitSnapshot()
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    fun attachCar(car: Car) {
        detachCar()
        carConnected = true
        var managerError: Throwable? = null
        val manager = runCatching {
            car.getCarManager(Car.SENSOR_SERVICE) as? CarSensorManager
        }.onFailure { e ->
            managerError = e
            Log.w(TAG, "getCarManager(SENSOR_SERVICE) failed", e)
        }.getOrNull()
        carSensorManager = manager
        if (manager != null) {
            registerCarSensors(manager)
        } else {
            carSensorDiagnostic = managerError?.let {
                "MGR:${CarGpsPolicy.summarizeSensorError(it)}"
            } ?: "NO_MGR"
        }
        updateTickAndListeners()
        emitSnapshot()
    }

    fun detachCar() {
        carSensorManager?.let { manager ->
            runCatching { manager.removeListener(carSensorListener) }
        }
        carSensorManager = null
        carConnected = false
        supportedSensors.clear()
        registeredSensors.clear()
        carSensorDiagnostic = null
        lastFinePermissionState = null
        carLocation = null
        carUpdateElapsedMs = null
        compassBearing = null
        compassUpdateElapsedMs = null
        carSpeedMps = null
        carSpeedUpdateElapsedMs = null
        lastMockElapsedNanos = 0L
        removeAllTestProviders()
        clearSystemLocation()
        overrideStatus = if (overrideEnabled) GpsOverrideStatus.WAITING else GpsOverrideStatus.OFF
        updateTickAndListeners()
        emitSnapshot()
    }

    fun updateConfig(
        overrideEnabled: Boolean,
        overrideMode: CarGpsOverrideMode,
        staleTimeoutMs: Long,
        debugEnabled: Boolean,
    ) {
        val overrideChanged = this.overrideEnabled != overrideEnabled
        val modeChanged = this.overrideMode != overrideMode
        this.overrideEnabled = overrideEnabled
        this.overrideMode = overrideMode
        this.staleTimeoutMs = staleTimeoutMs
        this.debugEnabled = debugEnabled
        if (overrideChanged || modeChanged) {
            mockPermissionDenied = false
        }
        if (modeChanged || !overrideEnabled) {
            removeAllTestProviders()
            clearSystemLocation()
        }
        if (!overrideEnabled) {
            overrideStatus = GpsOverrideStatus.OFF
        } else {
            val fresh = CarGpsPolicy.isFresh(carUpdateElapsedMs, SystemClock.elapsedRealtime(), staleTimeoutMs)
            val loc = carLocation
            if (fresh && loc != null) {
                applyOverrideLocation(loc)
            } else {
                overrideStatus = if (overrideMode == CarGpsOverrideMode.MOCK && mockPermissionDenied) {
                    GpsOverrideStatus.NO_PERMISSION
                } else {
                    GpsOverrideStatus.WAITING
                }
            }
        }
        updateTickAndListeners()
        maybeRetryCarSensors()
        emitSnapshot()
    }

    fun stop() {
        overrideEnabled = false
        debugEnabled = false
        stopTick()
        unregisterDeviceLocationListener()
        detachCar()
    }

    private fun hasFineLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun registerCarSensors(manager: CarSensorManager) {
        val fineGranted = hasFineLocationPermission()
        lastFinePermissionState = fineGranted
        supportedSensors.clear()
        registeredSensors.clear()
        val diagnostics = mutableListOf<String>()

        val types = runCatching { manager.supportedSensors }
            .onFailure { e ->
                Log.w(TAG, "supportedSensors failed", e)
                diagnostics.add("SUP:${CarGpsPolicy.summarizeSensorError(e)}")
            }
            .getOrNull()
        if (types != null) {
            types.forEach { t ->
                when (t) {
                    CarSensorManager.SENSOR_TYPE_LOCATION -> supportedSensors.add("LOC")
                    CarSensorManager.SENSOR_TYPE_COMPASS -> supportedSensors.add("COMP")
                    CarSensorManager.SENSOR_TYPE_CAR_SPEED -> supportedSensors.add("SPD")
                }
            }
        }

        val targetTypes = listOf(
            CarSensorManager.SENSOR_TYPE_LOCATION to "LOC",
            CarSensorManager.SENSOR_TYPE_COMPASS to "COMP",
            CarSensorManager.SENSOR_TYPE_CAR_SPEED to "SPD",
        )
        targetTypes.forEach { (sensorType, label) ->
            val supported = runCatching { manager.isSensorSupported(sensorType) }
                .getOrDefault(label in supportedSensors)
            if (!supported) return@forEach
            supportedSensors.add(label)

            if (sensorType == CarSensorManager.SENSOR_TYPE_LOCATION && !fineGranted) {
                diagnostics.add("LOC:NO_FINE_PERM")
                return@forEach
            }

            var added = false
            var lastError: Throwable? = null
            for (rate in CarGpsPolicy.PREFERRED_CAR_SENSOR_RATES) {
                val ok = runCatching {
                    manager.addListener(carSensorListener, sensorType, rate)
                }.onFailure { e ->
                    lastError = e
                    Log.w(TAG, "addListener failed for $label rate=$rate", e)
                }.getOrDefault(false)
                if (ok) {
                    added = true
                    break
                }
            }

            if (added) {
                registeredSensors.add(label)
                runCatching { manager.getLatestSensorEvent(sensorType) }.getOrNull()?.let { latest ->
                    handleCarSensorEvent(latest)
                }
            } else {
                diagnostics.add("$label:${CarGpsPolicy.summarizeSensorError(lastError) ?: "DENIED"}")
            }
        }
        carSensorDiagnostic = diagnostics.takeIf { it.isNotEmpty() }?.joinToString(";")
    }

    private fun maybeRetryCarSensors() {
        val manager = carSensorManager ?: return
        if (!carConnected) return
        val fineNow = hasFineLocationPermission()
        if (fineNow && lastFinePermissionState != true) {
            runCatching { manager.removeListener(carSensorListener) }
            registerCarSensors(manager)
        }
    }

    private fun decodeLocationFromEvent(event: CarSensorEvent): Location? {
        val nowMs = System.currentTimeMillis()
        val nowElapsedNanos = SystemClock.elapsedRealtimeNanos()
        val resolvedElapsedNanos = CarGpsPolicy.resolveEventElapsedNanos(event.timestamp, nowElapsedNanos)
        val resolvedTimeMs = CarGpsPolicy.resolveWallTimeMs(nowMs, nowElapsedNanos, resolvedElapsedNanos)
        val decoded = CarGpsPolicy.decodeCarLocation(event.intValues, event.floatValues)
        if (decoded != null) {
            return Location("Car-GPS").apply {
                latitude = decoded.latitude
                longitude = decoded.longitude
                decoded.accuracy?.let { accuracy = it }
                decoded.altitude?.let { altitude = it }
                decoded.speed?.let { speed = it }
                decoded.bearing?.let { bearing = it }
                elapsedRealtimeNanos = resolvedElapsedNanos
                time = resolvedTimeMs
            }
        }
        return runCatching { event.getLocation(null) }.getOrNull()?.apply {
            val fallbackElapsed = CarGpsPolicy.resolveEventElapsedNanos(elapsedRealtimeNanos, nowElapsedNanos)
            elapsedRealtimeNanos = fallbackElapsed
            time = CarGpsPolicy.resolveWallTimeMs(nowMs, nowElapsedNanos, fallbackElapsed)
        }
    }

    private fun handleCarSensorEvent(event: CarSensorEvent) {
        val nowElapsedMs = SystemClock.elapsedRealtime()
        when (event.sensorType) {
            CarSensorManager.SENSOR_TYPE_LOCATION -> {
                val loc = decodeLocationFromEvent(event) ?: return
                carLocation = Location(loc)
                carUpdateElapsedMs = nowElapsedMs
                if (overrideEnabled) {
                    applyOverrideLocation(loc)
                }
                emitSnapshot()
            }
            CarSensorManager.SENSOR_TYPE_COMPASS -> {
                val data = runCatching { event.compassData }.getOrNull() ?: return
                val normalized = CarGpsPolicy.normalizeBearing(data.bearing)
                compassBearing = normalized
                compassUpdateElapsedMs = if (normalized != null) nowElapsedMs else null
                emitSnapshot()
            }
            CarSensorManager.SENSOR_TYPE_CAR_SPEED -> {
                val data = runCatching { event.carSpeedData }.getOrNull() ?: return
                val speed = data.carSpeed.takeIf { it.isFinite() && it >= 0f }
                carSpeedMps = speed
                carSpeedUpdateElapsedMs = if (speed != null) nowElapsedMs else null
                emitSnapshot()
            }
        }
    }

    private fun evaluateStaleFallback() {
        if (!overrideEnabled) return
        if ((activeTestProviders.isNotEmpty() || systemInjectionActive) &&
            !CarGpsPolicy.isFresh(carUpdateElapsedMs, SystemClock.elapsedRealtime(), staleTimeoutMs)
        ) {
            Log.i(TAG, "car GPS stale (> ${staleTimeoutMs}ms); falling back to device GPS")
            removeAllTestProviders()
            clearSystemLocation()
            overrideStatus = if (overrideMode == CarGpsOverrideMode.MOCK && mockPermissionDenied) {
                GpsOverrideStatus.NO_PERMISSION
            } else {
                GpsOverrideStatus.WAITING
            }
        }
    }

    private fun buildPreparedLocation(
        provider: String,
        source: Location,
        timeMs: Long,
        elapsedRealtimeNanos: Long,
        nowElapsedMs: Long,
    ): Location {
        val freshCompass = if (CarGpsPolicy.isFresh(compassUpdateElapsedMs, nowElapsedMs, CarGpsPolicy.AUX_SENSOR_FRESH_MS)) {
            compassBearing
        } else {
            null
        }
        val freshCarSpeed = if (CarGpsPolicy.isFresh(carSpeedUpdateElapsedMs, nowElapsedMs, CarGpsPolicy.AUX_SENSOR_FRESH_MS)) {
            carSpeedMps
        } else {
            null
        }
        val effectiveBearing = CarGpsPolicy.effectiveBearing(
            locationBearing = if (source.hasBearing()) source.bearing else null,
            hasLocationBearing = source.hasBearing(),
            compassBearing = freshCompass,
        )
        val effectiveSpeed = CarGpsPolicy.effectiveSpeedMps(
            locationSpeed = if (source.hasSpeed()) source.speed else null,
            hasLocationSpeed = source.hasSpeed(),
            carSpeedMps = freshCarSpeed,
        )
        return Location(provider).apply {
            latitude = source.latitude
            longitude = source.longitude
            accuracy = if (source.hasAccuracy() && source.accuracy > 0f) {
                source.accuracy
            } else {
                CarLocationHookPolicy.DEFAULT_HORIZONTAL_ACCURACY_METERS
            }
            if (source.hasAltitude()) {
                altitude = source.altitude
                verticalAccuracyMeters = if (source.hasVerticalAccuracy() && source.verticalAccuracyMeters > 0f) {
                    source.verticalAccuracyMeters
                } else {
                    CarLocationHookPolicy.DEFAULT_VERTICAL_ACCURACY_METERS
                }
            }
            if (effectiveBearing != null) {
                bearing = effectiveBearing
                bearingAccuracyDegrees = if (source.hasBearingAccuracy() && source.bearingAccuracyDegrees > 0f) {
                    source.bearingAccuracyDegrees
                } else {
                    CarLocationHookPolicy.DEFAULT_BEARING_ACCURACY_DEGREES
                }
            }
            if (effectiveSpeed != null) {
                speed = effectiveSpeed
                speedAccuracyMetersPerSecond = if (source.hasSpeedAccuracy() && source.speedAccuracyMetersPerSecond > 0f) {
                    source.speedAccuracyMetersPerSecond
                } else {
                    CarLocationHookPolicy.DEFAULT_SPEED_ACCURACY_MPS
                }
            }
            time = timeMs
            this.elapsedRealtimeNanos = elapsedRealtimeNanos
            isMock = false
        }
    }

    private fun applyOverrideLocation(source: Location) {
        val nowMs = System.currentTimeMillis()
        val nowElapsedNanos = SystemClock.elapsedRealtimeNanos()
        val nowElapsedMs = SystemClock.elapsedRealtime()
        if (overrideMode == CarGpsOverrideMode.SYSTEM) {
            if (activeTestProviders.isNotEmpty()) {
                removeAllTestProviders()
            }
            val resolvedElapsed = CarGpsPolicy.resolveEventElapsedNanos(source.elapsedRealtimeNanos, nowElapsedNanos)
            val resolvedTimeMs = CarGpsPolicy.resolveWallTimeMs(nowMs, nowElapsedNanos, resolvedElapsed)
            val prepared = buildPreparedLocation(
                provider = "Car-GPS",
                source = source,
                timeMs = resolvedTimeMs,
                elapsedRealtimeNanos = resolvedElapsed,
                nowElapsedMs = nowElapsedMs,
            )
            val ok = runCatching { CoreApi.updateCarLocation(prepared, staleTimeoutMs) }.getOrDefault(false)
            systemInjectionActive = ok
            overrideStatus = if (ok) GpsOverrideStatus.ACTIVE else GpsOverrideStatus.SYSTEM_UNAVAILABLE
        } else {
            clearSystemLocation()
            injectMockLocation(source, nowMs, nowElapsedNanos, nowElapsedMs)
        }
    }

    private fun clearSystemLocation() {
        if (!systemInjectionActive) return
        systemInjectionActive = false
        runCatching { CoreApi.clearCarLocation() }
    }

    private fun injectMockLocation(
        source: Location,
        nowMs: Long,
        nowElapsedNanos: Long,
        nowElapsedMs: Long,
    ) {
        val manager = locationManager ?: return
        val timestamps = CarLocationHookPolicy.resolveInjectedTimestamps(
            sourceElapsedNanos = source.elapsedRealtimeNanos,
            nowMs = nowMs,
            nowElapsedNanos = nowElapsedNanos,
            lastInjectedElapsedNanos = lastMockElapsedNanos,
        )
        lastMockElapsedNanos = timestamps.elapsedRealtimeNanos

        var anySuccess = false
        for (provider in MOCK_PROVIDERS) {
            try {
                ensureTestProvider(manager, provider)
                val mockLoc = buildPreparedLocation(
                    provider = provider,
                    source = source,
                    timeMs = timestamps.timeMs,
                    elapsedRealtimeNanos = timestamps.elapsedRealtimeNanos,
                    nowElapsedMs = nowElapsedMs,
                )
                manager.setTestProviderLocation(provider, mockLoc)
                anySuccess = true
            } catch (e: SecurityException) {
                Log.w(TAG, "Mock location permission denied for provider=$provider", e)
                mockPermissionDenied = true
                removeAllTestProviders()
                overrideStatus = GpsOverrideStatus.NO_PERMISSION
                return
            } catch (e: Throwable) {
                Log.w(TAG, "setTestProviderLocation failed for provider=$provider", e)
            }
        }
        mockPermissionDenied = false
        overrideStatus = if (anySuccess) GpsOverrideStatus.ACTIVE else GpsOverrideStatus.WAITING
    }

    private fun ensureTestProvider(manager: LocationManager, provider: String) {
        if (provider in activeTestProviders) return
        val properties = ProviderProperties.Builder()
            .setHasAltitudeSupport(true)
            .setHasSpeedSupport(true)
            .setHasBearingSupport(true)
            .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
            .setAccuracy(ProviderProperties.ACCURACY_FINE)
            .build()
        runCatching { manager.removeTestProvider(provider) }
        manager.addTestProvider(provider, properties)
        manager.setTestProviderEnabled(provider, true)
        activeTestProviders.add(provider)
    }

    private fun removeAllTestProviders() {
        val manager = locationManager ?: return
        val toRemove = activeTestProviders.toList()
        activeTestProviders.clear()
        for (provider in toRemove) {
            runCatching { manager.setTestProviderEnabled(provider, false) }
            runCatching { manager.removeTestProvider(provider) }
        }
    }

    private fun updateTickAndListeners() {
        if (debugEnabled) {
            ensureDeviceLocationListener()
        } else {
            unregisterDeviceLocationListener()
        }
        val needTick = debugEnabled || overrideEnabled
        if (needTick && !tickScheduled) {
            tickScheduled = true
            mainHandler.postDelayed(tickRunnable, TICK_INTERVAL_MS)
        } else if (!needTick && tickScheduled) {
            stopTick()
        }
    }

    private fun stopTick() {
        tickScheduled = false
        mainHandler.removeCallbacks(tickRunnable)
    }

    private fun hasDeviceLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    private fun ensureDeviceLocationListener() {
        val manager = locationManager ?: return
        if (deviceListenerRegistered || !hasDeviceLocationPermission()) return
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.FUSED_PROVIDER)
        var registeredAny = false
        for (provider in providers) {
            runCatching {
                if (manager.allProviders.contains(provider)) {
                    manager.requestLocationUpdates(provider, 1_000L, 0f, deviceLocationListener, Looper.getMainLooper())
                    registeredAny = true
                    if (deviceLocation == null) {
                        manager.getLastKnownLocation(provider)?.let { deviceLocation = Location(it) }
                    }
                }
            }.onFailure { e ->
                Log.w(TAG, "requestLocationUpdates failed for $provider", e)
            }
        }
        deviceListenerRegistered = registeredAny
    }

    private fun unregisterDeviceLocationListener() {
        val manager = locationManager ?: return
        if (!deviceListenerRegistered) return
        runCatching { manager.removeUpdates(deviceLocationListener) }
        deviceListenerRegistered = false
    }

    private fun emitSnapshot() {
        val devLoc = deviceLocation
        val devIsMock = if (devLoc != null) {
            devLoc.isMock
        } else {
            false
        }
        onStateChanged(
            GpsDebugSnapshot(
                carConnected = carConnected,
                supportedSensors = supportedSensors.toSet(),
                registeredSensors = registeredSensors.toSet(),
                carLocation = carLocation,
                carUpdateElapsedMs = carUpdateElapsedMs,
                compassBearing = compassBearing,
                carSpeedMps = carSpeedMps,
                deviceLocation = devLoc,
                deviceIsMock = devIsMock,
                hasDeviceLocationPermission = hasDeviceLocationPermission(),
                hasFineLocationPermission = hasFineLocationPermission(),
                carSensorDiagnostic = carSensorDiagnostic,
                overrideEnabled = overrideEnabled,
                overrideMode = overrideMode,
                staleTimeoutMs = staleTimeoutMs,
                overrideStatus = overrideStatus,
                nowElapsedMs = SystemClock.elapsedRealtime(),
            )
        )
    }
}
