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
import io.github.nitsuya.aa.display.util.CarGpsPolicy

enum class GpsOverrideStatus {
    OFF,
    WAITING,
    ACTIVE,
    NO_PERMISSION,
}

data class GpsDebugSnapshot(
    val carConnected: Boolean,
    val supportedSensors: Set<String>,
    val carLocation: Location?,
    val carUpdateElapsedMs: Long?,
    val compassBearing: Float?,
    val carSpeedMps: Float?,
    val deviceLocation: Location?,
    val deviceIsMock: Boolean,
    val hasDeviceLocationPermission: Boolean,
    val overrideEnabled: Boolean,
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
    private var carLocation: Location? = null
    private var carUpdateElapsedMs: Long? = null
    private var compassBearing: Float? = null
    private var carSpeedMps: Float? = null

    private var deviceLocation: Location? = null
    private var deviceListenerRegistered = false

    private var overrideEnabled = false
    private var debugEnabled = false
    private var overrideStatus = GpsOverrideStatus.OFF
    private val activeTestProviders = LinkedHashSet<String>()
    private var mockPermissionDenied = false
    private var tickScheduled = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!tickScheduled) return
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
        val manager = runCatching {
            car.getCarManager(Car.SENSOR_SERVICE) as? CarSensorManager
        }.onFailure { e ->
            Log.w(TAG, "getCarManager(SENSOR_SERVICE) failed", e)
        }.getOrNull()
        carSensorManager = manager
        if (manager != null) {
            registerCarSensors(manager)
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
        carLocation = null
        carUpdateElapsedMs = null
        compassBearing = null
        carSpeedMps = null
        removeAllTestProviders()
        overrideStatus = if (overrideEnabled) GpsOverrideStatus.WAITING else GpsOverrideStatus.OFF
        updateTickAndListeners()
        emitSnapshot()
    }

    fun updateConfig(overrideEnabled: Boolean, debugEnabled: Boolean) {
        val overrideChanged = this.overrideEnabled != overrideEnabled
        this.overrideEnabled = overrideEnabled
        this.debugEnabled = debugEnabled
        if (overrideChanged) {
            mockPermissionDenied = false
        }
        if (!overrideEnabled) {
            removeAllTestProviders()
            overrideStatus = GpsOverrideStatus.OFF
        } else {
            val fresh = CarGpsPolicy.isFresh(carUpdateElapsedMs, SystemClock.elapsedRealtime())
            val loc = carLocation
            if (fresh && loc != null) {
                injectMockLocation(loc)
            } else {
                overrideStatus = if (mockPermissionDenied) GpsOverrideStatus.NO_PERMISSION else GpsOverrideStatus.WAITING
            }
        }
        updateTickAndListeners()
        emitSnapshot()
    }

    fun stop() {
        overrideEnabled = false
        debugEnabled = false
        stopTick()
        unregisterDeviceLocationListener()
        detachCar()
    }

    private fun registerCarSensors(manager: CarSensorManager) {
        supportedSensors.clear()
        val types = runCatching { manager.supportedSensors }.getOrNull()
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
            val supported = runCatching { manager.isSensorSupported(sensorType) }.getOrDefault(false)
            if (supported) {
                supportedSensors.add(label)
                val added = runCatching {
                    manager.addListener(carSensorListener, sensorType, CarSensorManager.SENSOR_RATE_UI)
                }.onFailure { e ->
                    Log.w(TAG, "addListener failed for $label", e)
                }.getOrDefault(false)
                if (added) {
                    runCatching { manager.getLatestSensorEvent(sensorType) }.getOrNull()?.let { latest ->
                        handleCarSensorEvent(latest)
                    }
                }
            }
        }
    }

    private fun handleCarSensorEvent(event: CarSensorEvent) {
        when (event.sensorType) {
            CarSensorManager.SENSOR_TYPE_LOCATION -> {
                val loc = runCatching { event.getLocation(null) }.getOrNull() ?: return
                carLocation = Location(loc)
                carUpdateElapsedMs = SystemClock.elapsedRealtime()
                if (overrideEnabled) {
                    injectMockLocation(loc)
                }
                emitSnapshot()
            }
            CarSensorManager.SENSOR_TYPE_COMPASS -> {
                val data = runCatching { event.compassData }.getOrNull() ?: return
                compassBearing = CarGpsPolicy.normalizeBearing(data.bearing)
                emitSnapshot()
            }
            CarSensorManager.SENSOR_TYPE_CAR_SPEED -> {
                val data = runCatching { event.carSpeedData }.getOrNull() ?: return
                carSpeedMps = data.carSpeed.takeIf { it.isFinite() && it >= 0f }
                emitSnapshot()
            }
        }
    }

    private fun evaluateStaleFallback() {
        if (!overrideEnabled) return
        if (activeTestProviders.isNotEmpty() && !CarGpsPolicy.isFresh(carUpdateElapsedMs, SystemClock.elapsedRealtime())) {
            Log.i(TAG, "car GPS stale (> ${CarGpsPolicy.DEFAULT_STALE_TIMEOUT_MS}ms); falling back to device GPS")
            removeAllTestProviders()
            overrideStatus = if (mockPermissionDenied) GpsOverrideStatus.NO_PERMISSION else GpsOverrideStatus.WAITING
        }
    }

    private fun injectMockLocation(source: Location) {
        val manager = locationManager ?: return
        val nowMs = System.currentTimeMillis()
        val nowElapsedNanos = SystemClock.elapsedRealtimeNanos()
        val effectiveBearing = CarGpsPolicy.effectiveBearing(
            locationBearing = if (source.hasBearing()) source.bearing else null,
            hasLocationBearing = source.hasBearing(),
            compassBearing = compassBearing,
        )
        val effectiveSpeed = CarGpsPolicy.effectiveSpeedMps(
            locationSpeed = if (source.hasSpeed()) source.speed else null,
            hasLocationSpeed = source.hasSpeed(),
            carSpeedMps = carSpeedMps,
        )

        var anySuccess = false
        for (provider in MOCK_PROVIDERS) {
            try {
                ensureTestProvider(manager, provider)
                val mockLoc = Location(provider).apply {
                    latitude = source.latitude
                    longitude = source.longitude
                    if (source.hasAltitude()) altitude = source.altitude
                    accuracy = if (source.hasAccuracy() && source.accuracy > 0f) source.accuracy else 5.0f
                    if (effectiveBearing != null) bearing = effectiveBearing
                    if (effectiveSpeed != null) speed = effectiveSpeed
                    time = nowMs
                    elapsedRealtimeNanos = nowElapsedNanos
                }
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
                carLocation = carLocation,
                carUpdateElapsedMs = carUpdateElapsedMs,
                compassBearing = compassBearing,
                carSpeedMps = carSpeedMps,
                deviceLocation = devLoc,
                deviceIsMock = devIsMock,
                hasDeviceLocationPermission = hasDeviceLocationPermission(),
                overrideEnabled = overrideEnabled,
                overrideStatus = overrideStatus,
                nowElapsedMs = SystemClock.elapsedRealtime(),
            )
        )
    }
}
