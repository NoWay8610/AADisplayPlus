package io.github.nitsuya.aa.display.xposed.hook

import android.location.Location
import android.os.Binder
import android.os.SystemClock
import io.github.nitsuya.aa.display.util.CarGpsPolicy
import io.github.nitsuya.aa.display.util.CarLocationHookPolicy
import io.github.nitsuya.aa.display.util.LocationResultFactory
import io.github.nitsuya.aa.display.util.LocationResultFactoryKind
import io.github.nitsuya.aa.display.util.ResolvedLocationTimestamps
import io.github.nitsuya.aa.display.xposed.XposedRuntimeContext
import io.github.nitsuya.aa.display.xposed.log
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

object CarLocationHook {
    private const val TAG = "AAD_CarLocationHook"
    private const val CLASS_LOCATION_PROVIDER_MANAGER = "com.android.server.location.provider.LocationProviderManager"
    private const val CLASS_LOCATION_RESULT = "android.location.LocationResult"

    private data class ActiveCarLocation(
        val location: Location,
        val updatedElapsedMs: Long,
        val staleTimeoutMs: Long,
    )

    @Volatile
    private var available = false

    @Volatile
    private var activeState: ActiveCarLocation? = null

    private var onReportLocationMethod: Method? = null
    private var getNameMethod: Method? = null
    private var resultFactory: LocationResultFactory? = null
    private val providerManagers = ConcurrentHashMap<String, Any>()
    private val isInjecting = ThreadLocal.withInitial { false }
    private val lastInjectedElapsedNanos = AtomicLong(0L)
    private val injectLock = Any()

    fun init(ctx: XposedRuntimeContext) {
        runCatching {
            val lpmClass = ctx.loadClass(CLASS_LOCATION_PROVIDER_MANAGER)
            val lrClass = ctx.loadClass(CLASS_LOCATION_RESULT)

            val onReport = CarLocationHookPolicy.selectOnReportLocation(
                lpmClass.declaredMethods.asIterable(),
                lrClass,
            ) ?: error("missing or ambiguous LocationProviderManager.onReportLocation(LocationResult)")
            val getName = CarLocationHookPolicy.selectGetName(
                lpmClass.methods.asIterable(),
            ) ?: error("missing or ambiguous LocationProviderManager.getName()")
            val factory = CarLocationHookPolicy.selectLocationResultFactory(
                lrClass.declaredMethods.asIterable(),
                lrClass,
                Array<Location>::class.java,
            ) ?: error("missing or ambiguous LocationResult factory")

            onReport.isAccessible = true
            getName.isAccessible = true
            factory.method.isAccessible = true

            onReportLocationMethod = onReport
            getNameMethod = getName
            resultFactory = factory

            lpmClass.declaredConstructors.forEach { ctor ->
                ctx.hookAfter(ctor) { param ->
                    val manager = param.thisObject ?: return@hookAfter
                    val name = resolveProviderName(manager) ?: return@hookAfter
                    if (CarLocationHookPolicy.isTargetProvider(name)) {
                        providerManagers[name] = manager
                        log(TAG, "captured LocationProviderManager: $name")
                    }
                }
            }

            ctx.hookBefore(onReport) { param ->
                val manager = param.thisObject ?: return@hookBefore
                val name = resolveProviderName(manager) ?: return@hookBefore
                if (CarLocationHookPolicy.isTargetProvider(name) && !providerManagers.containsKey(name)) {
                    providerManagers[name] = manager
                    log(TAG, "captured LocationProviderManager lazily: $name")
                }

                val state = activeState ?: return@hookBefore
                if (isInjecting.get() == true) return@hookBefore
                if (!CarLocationHookPolicy.isTargetProvider(name)) return@hookBefore

                if (!CarGpsPolicy.isFresh(state.updatedElapsedMs, SystemClock.elapsedRealtime(), state.staleTimeoutMs)) {
                    activeState = null
                    return@hookBefore
                }

                // Drop native GNSS / Fused updates while car GPS is active so downstream FLP/nav engines
                // do not receive duplicated stale coordinates with advancing timestamps (which causes severe lag).
                param.returnEarly(null)
            }

            available = true
            log(TAG, "CarLocationHook initialized (factory=${factory.method.name}/${factory.kind})")
        }.onFailure { error ->
            available = false
            log(TAG, "CarLocationHook unavailable; system location injection disabled", error)
        }
    }

    fun updateCarLocation(
        source: Location?,
        staleTimeoutMs: Long = CarGpsPolicy.DEFAULT_STALE_TIMEOUT_MS,
    ): Boolean {
        if (!available || source == null) return false
        if (!CarLocationHookPolicy.isValidCoordinates(source.latitude, source.longitude)) return false

        val copy = Location(source).apply { isMock = false }
        val nowElapsedMs = SystemClock.elapsedRealtime()
        activeState = ActiveCarLocation(copy, nowElapsedMs, staleTimeoutMs)
        if (providerManagers.isEmpty()) return false

        val timestamps = synchronized(injectLock) {
            val resolved = CarLocationHookPolicy.resolveInjectedTimestamps(
                sourceElapsedNanos = copy.elapsedRealtimeNanos,
                nowMs = System.currentTimeMillis(),
                nowElapsedNanos = SystemClock.elapsedRealtimeNanos(),
                lastInjectedElapsedNanos = lastInjectedElapsedNanos.get(),
            )
            lastInjectedElapsedNanos.set(resolved.elapsedRealtimeNanos)
            resolved
        }

        var injectedAny = false
        val token = Binder.clearCallingIdentity()
        try {
            isInjecting.set(true)
            for ((providerName, manager) in providerManagers) {
                val result = buildLocationResult(providerName, copy, timestamps) ?: continue
                runCatching {
                    onReportLocationMethod?.invoke(manager, result)
                    injectedAny = true
                }.onFailure { error ->
                    log(TAG, "onReportLocation failed for provider=$providerName", error)
                }
            }
        } finally {
            isInjecting.set(false)
            Binder.restoreCallingIdentity(token)
        }
        return injectedAny
    }

    fun clearCarLocation() {
        activeState = null
        synchronized(injectLock) {
            lastInjectedElapsedNanos.set(0L)
        }
    }

    private fun resolveProviderName(manager: Any): String? {
        return runCatching { getNameMethod?.invoke(manager) as? String }.getOrNull()
    }

    private fun buildSystemLocation(
        providerName: String,
        source: Location,
        timestamps: ResolvedLocationTimestamps,
    ): Location {
        return Location(providerName).apply {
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
            if (source.hasBearing()) {
                bearing = source.bearing
                bearingAccuracyDegrees = if (source.hasBearingAccuracy() && source.bearingAccuracyDegrees > 0f) {
                    source.bearingAccuracyDegrees
                } else {
                    CarLocationHookPolicy.DEFAULT_BEARING_ACCURACY_DEGREES
                }
            }
            if (source.hasSpeed()) {
                speed = source.speed
                speedAccuracyMetersPerSecond = if (source.hasSpeedAccuracy() && source.speedAccuracyMetersPerSecond > 0f) {
                    source.speedAccuracyMetersPerSecond
                } else {
                    CarLocationHookPolicy.DEFAULT_SPEED_ACCURACY_MPS
                }
            }
            time = timestamps.timeMs
            elapsedRealtimeNanos = timestamps.elapsedRealtimeNanos
            isMock = false
        }
    }

    private fun buildLocationResult(
        providerName: String,
        source: Location,
        timestamps: ResolvedLocationTimestamps,
    ): Any? {
        val factory = resultFactory ?: return null
        val loc = buildSystemLocation(providerName, source, timestamps)
        val arg: Any = when (factory.kind) {
            LocationResultFactoryKind.ARRAY -> arrayOf(loc)
            LocationResultFactoryKind.LIST -> listOf(loc)
        }
        return runCatching { factory.method.invoke(null, arg) }
            .onFailure { error -> log(TAG, "LocationResult factory invocation failed", error) }
            .getOrNull()
    }
}
