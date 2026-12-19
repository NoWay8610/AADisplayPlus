package io.github.nitsuya.aa.display.ui.aa

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.IBinder
import android.os.IInterface
import android.os.Looper
import android.os.Parcel
import android.util.Log
import java.io.ByteArrayOutputStream
import java.lang.reflect.Modifier
import java.util.ArrayDeque
import java.util.IdentityHashMap

/**
 * Sends Android Auto v2 cluster navigation messages (`NavigationState` / `NavigationCurrentPosition`)
 * directly over `com.google.android.gms.car.ICarNavigationStatus` using GMS SafeParcelable wire format.
 *
 * Protocol versions >= 1.6 (e.g. modern head units such as Honda 3A0 / 4.2) require v2 messages
 * (GAL 32774 / 32775); legacy `CarNavigationStatusManager` v1 calls only emit 32772 / 32773.
 */
object CarNavigationV2Transporter {
    private const val TAG = "AADisplay_CarNavV2"
    const val INTERFACE_DESCRIPTOR = "com.google.android.gms.car.ICarNavigationStatus"
    const val TRANSACTION_SEND_NAVIGATION_STATE = IBinder.FIRST_CALL_TRANSACTION + 9 // 10
    const val TRANSACTION_SEND_NAVIGATION_CURRENT_POSITION = IBinder.FIRST_CALL_TRANSACTION + 10 // 11
    private const val SAFE_PARCEL_OBJECT_MAGIC = 20293 // 0x4F45
    private const val MAX_BFS_DEPTH = 4

    /**
     * Traverses the `CarNavigationStatusManager` object graph to locate the underlying
     * `com.google.android.gms.car.ICarNavigationStatus` [IBinder] without relying on
     * obfuscated field names from `sdk_impl.jar`.
     */
    fun extractNavigationStatusBinder(navStatusManager: Any): IBinder? {
        val visited = IdentityHashMap<Any, Boolean>()
        val queue = ArrayDeque<Pair<Any, Int>>()
        queue.add(navStatusManager to 0)
        visited[navStatusManager] = true

        while (queue.isNotEmpty()) {
            val (current, depth) = queue.removeFirst()

            val candidateBinder: IBinder? = when (current) {
                is IBinder -> current
                is IInterface -> runCatching { current.asBinder() }.getOrNull()
                else -> null
            }
            if (candidateBinder != null) {
                val descriptor = runCatching { candidateBinder.interfaceDescriptor }.getOrNull()
                if (descriptor == INTERFACE_DESCRIPTOR) {
                    return candidateBinder
                }
            }

            if (depth >= MAX_BFS_DEPTH || shouldSkipTraversal(current)) continue

            var clazz: Class<*>? = current.javaClass
            while (clazz != null && clazz != Any::class.java) {
                val fields = runCatching { clazz.declaredFields }.getOrNull() ?: emptyArray()
                for (field in fields) {
                    if (Modifier.isStatic(field.modifiers)) continue
                    val fieldType = field.type
                    if (fieldType.isPrimitive || fieldType.isArray) continue
                    val value = runCatching {
                        field.isAccessible = true
                        field.get(current)
                    }.getOrNull() ?: continue
                    if (shouldSkipTraversal(value)) continue
                    if (visited.put(value, true) == null) {
                        queue.add(value to (depth + 1))
                    }
                }
                clazz = clazz.superclass
            }
        }
        return null
    }

    /**
     * Best-effort extraction of head unit protocol major/minor version from `CarInfoManager`'s
     * internal `CarInfo` graph without depending on obfuscated class names.
     */
    fun extractHeadunitProtocolVersion(carInfoManager: Any): Pair<Int, Int>? {
        val visited = IdentityHashMap<Any, Boolean>()
        val queue = ArrayDeque<Pair<Any, Int>>()
        queue.add(carInfoManager to 0)
        visited[carInfoManager] = true

        while (queue.isNotEmpty()) {
            val (current, depth) = queue.removeFirst()
            readProtocolVersionPair(current)?.let { return it }

            if (depth >= 3 || shouldSkipTraversal(current)) continue
            var clazz: Class<*>? = current.javaClass
            while (clazz != null && clazz != Any::class.java) {
                val fields = runCatching { clazz.declaredFields }.getOrNull() ?: emptyArray()
                for (field in fields) {
                    if (Modifier.isStatic(field.modifiers)) continue
                    val fieldType = field.type
                    if (fieldType.isPrimitive || fieldType.isArray) continue
                    val value = runCatching {
                        field.isAccessible = true
                        field.get(current)
                    }.getOrNull() ?: continue
                    if (shouldSkipTraversal(value)) continue
                    if (visited.put(value, true) == null) {
                        queue.add(value to (depth + 1))
                    }
                }
                clazz = clazz.superclass
            }
        }
        return null
    }

    private fun readProtocolVersionPair(target: Any): Pair<Int, Int>? {
        var major: Int? = null
        var minor: Int? = null
        var clazz: Class<*>? = target.javaClass
        while (clazz != null && clazz != Any::class.java) {
            val fields = runCatching { clazz.declaredFields }.getOrNull() ?: emptyArray()
            for (field in fields) {
                if (Modifier.isStatic(field.modifiers)) continue
                if (field.type != Int::class.javaPrimitiveType && field.type != Int::class.javaObjectType) continue
                val name = field.name.lowercase()
                if (major == null && name.contains("protocolmajor")) {
                    major = runCatching {
                        field.isAccessible = true
                        field.get(target) as? Int
                    }.getOrNull()
                } else if (minor == null && name.contains("protocolminor")) {
                    minor = runCatching {
                        field.isAccessible = true
                        field.get(target) as? Int
                    }.getOrNull()
                }
            }
            val methods = runCatching { clazz.declaredMethods }.getOrNull() ?: emptyArray()
            for (method in methods) {
                if (Modifier.isStatic(method.modifiers) || method.parameterCount != 0) continue
                if (method.returnType != Int::class.javaPrimitiveType && method.returnType != Int::class.javaObjectType) continue
                val name = method.name.lowercase()
                if (major == null && name.contains("protocolmajor")) {
                    major = runCatching {
                        method.isAccessible = true
                        method.invoke(target) as? Int
                    }.getOrNull()
                } else if (minor == null && name.contains("protocolminor")) {
                    minor = runCatching {
                        method.isAccessible = true
                        method.invoke(target) as? Int
                    }.getOrNull()
                }
            }
            if (major != null && minor != null) {
                return if (major > 0 && minor >= 0) major to minor else null
            }
            clazz = clazz.superclass
        }
        return null
    }

    private fun shouldSkipTraversal(obj: Any): Boolean {
        val c = obj.javaClass
        return c.isPrimitive ||
            c.isArray ||
            c.isEnum ||
            obj is String ||
            obj is Number ||
            obj is Boolean ||
            obj is Char ||
            obj is Class<*> ||
            obj is Context ||
            obj is Handler ||
            obj is Looper ||
            obj is Thread
    }

    fun encodeBitmapPng(bitmap: Bitmap): ByteArray? {
        return runCatching {
            ByteArrayOutputStream().use { out ->
                if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    out.toByteArray()
                } else {
                    null
                }
            }
        }.onFailure { e ->
            Log.w(TAG, "encodeBitmapPng failed", e)
        }.getOrNull()
    }

    fun sendNavigationState(
        binder: IBinder,
        maneuverType: Int,
        roundaboutExitNumber: Int,
        roundaboutExitAngle: Int,
        road: String,
        iconPng: ByteArray?,
    ): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(INTERFACE_DESCRIPTOR)
            data.writeInt(1)
            writeNavigationState(
                p = data,
                maneuverType = maneuverType,
                roundaboutExitNumber = roundaboutExitNumber,
                roundaboutExitAngle = roundaboutExitAngle,
                road = road,
                iconPng = iconPng,
            )
            val ok = binder.transact(TRANSACTION_SEND_NAVIGATION_STATE, data, reply, 0)
            if (ok) {
                reply.readException()
            }
            ok
        } catch (t: Throwable) {
            Log.w(TAG, "sendNavigationState failed", t)
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun sendNavigationCurrentPosition(
        binder: IBinder,
        distanceMeters: Int,
        displayValue: String,
        displayUnits: Int,
        displayDistanceE3: Long,
        timeSeconds: Long,
    ): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(INTERFACE_DESCRIPTOR)
            data.writeInt(1)
            writeNavigationCurrentPosition(
                p = data,
                distanceMeters = distanceMeters,
                displayValue = displayValue,
                displayUnits = displayUnits,
                displayDistanceE3 = displayDistanceE3,
                timeSeconds = timeSeconds,
            )
            val ok = binder.transact(TRANSACTION_SEND_NAVIGATION_CURRENT_POSITION, data, reply, 0)
            if (ok) {
                reply.readException()
            }
            ok
        } catch (t: Throwable) {
            Log.w(TAG, "sendNavigationCurrentPosition failed", t)
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun writeNavigationState(
        p: Parcel,
        maneuverType: Int,
        roundaboutExitNumber: Int,
        roundaboutExitAngle: Int,
        road: String,
        iconPng: ByteArray?,
    ) {
        val stateStart = beginObject(p)
        // Field 1: steps (List<NavigationStep>)
        writeTypedListField(
            p,
            1,
            listOf { stepParcel ->
                val stepStart = beginObject(stepParcel)
                // Field 1: maneuver (Maneuver)
                writeParcelableField(stepParcel, 1) { mParcel ->
                    val mStart = beginObject(mParcel)
                    writeIntField(mParcel, 1, maneuverType)
                    writeIntField(mParcel, 2, roundaboutExitNumber)
                    writeIntField(mParcel, 3, roundaboutExitAngle)
                    endField(mParcel, mStart)
                }
                // Field 2: cue (String)
                writeStringField(stepParcel, 2, road)
                // Field 3: lanes (List<Lane>)
                writeTypedListField(stepParcel, 3, emptyList())
                // Field 4: cueAlternateTexts (List<String>)
                writeStringListField(stepParcel, 4, emptyList())
                // Field 5: maneuverIcon (byte[])
                if (iconPng != null) {
                    writeByteArrayField(stepParcel, 5, iconPng)
                }
                endField(stepParcel, stepStart)
            },
        )
        // Field 2: destinations (List<String>)
        writeStringListField(p, 2, emptyList())
        // Field 3: destinationDetails (List<DestinationDetails>)
        writeTypedListField(p, 3, emptyList())
        endField(p, stateStart)
    }

    private fun writeNavigationCurrentPosition(
        p: Parcel,
        distanceMeters: Int,
        displayValue: String,
        displayUnits: Int,
        displayDistanceE3: Long,
        timeSeconds: Long,
    ) {
        val posStart = beginObject(p)
        // Field 1: stepDistance (StepDistance)
        writeParcelableField(p, 1) { sdParcel ->
            val sdStart = beginObject(sdParcel)
            // Field 1: distance (Distance)
            writeParcelableField(sdParcel, 1) { dParcel ->
                val dStart = beginObject(dParcel)
                writeIntField(dParcel, 1, distanceMeters.coerceAtLeast(0))
                writeStringField(dParcel, 2, displayValue)
                writeIntField(dParcel, 3, displayUnits)
                writeLongField(dParcel, 4, displayDistanceE3.coerceAtLeast(0L))
                endField(dParcel, dStart)
            }
            // Field 2: timeToStepSeconds (long)
            writeLongField(sdParcel, 2, timeSeconds)
            endField(sdParcel, sdStart)
        }
        // Field 2: destinationDistances (List<DestinationDistance>)
        writeTypedListField(p, 2, emptyList())
        // Field 3: currentRoad (String) omitted when null
        endField(p, posStart)
    }

    private fun beginObject(p: Parcel): Int = beginField(p, SAFE_PARCEL_OBJECT_MAGIC)

    private fun beginField(p: Parcel, fieldId: Int): Int {
        p.writeInt(fieldId or -0x10000)
        p.writeInt(0)
        return p.dataPosition()
    }

    private fun endField(p: Parcel, startPos: Int) {
        val endPos = p.dataPosition()
        p.setDataPosition(startPos - 4)
        p.writeInt(endPos - startPos)
        p.setDataPosition(endPos)
    }

    private fun writeIntField(p: Parcel, fieldId: Int, value: Int) {
        p.writeInt(fieldId or 0x00040000)
        p.writeInt(value)
    }

    private fun writeLongField(p: Parcel, fieldId: Int, value: Long) {
        p.writeInt(fieldId or 0x00080000)
        p.writeLong(value)
    }

    private fun writeStringField(p: Parcel, fieldId: Int, value: String?) {
        if (value == null) return
        val start = beginField(p, fieldId)
        p.writeString(value)
        endField(p, start)
    }

    private fun writeByteArrayField(p: Parcel, fieldId: Int, value: ByteArray?) {
        if (value == null) return
        val start = beginField(p, fieldId)
        p.writeByteArray(value)
        endField(p, start)
    }

    private fun writeParcelableField(p: Parcel, fieldId: Int, writer: (Parcel) -> Unit) {
        val start = beginField(p, fieldId)
        writer(p)
        endField(p, start)
    }

    private fun writeTypedListField(p: Parcel, fieldId: Int, writers: List<(Parcel) -> Unit>) {
        val start = beginField(p, fieldId)
        p.writeInt(writers.size)
        for (writer in writers) {
            val lenPos = p.dataPosition()
            p.writeInt(1)
            val itemStart = p.dataPosition()
            writer(p)
            val itemEnd = p.dataPosition()
            p.setDataPosition(lenPos)
            p.writeInt(itemEnd - itemStart)
            p.setDataPosition(itemEnd)
        }
        endField(p, start)
    }

    private fun writeStringListField(p: Parcel, fieldId: Int, values: List<String>) {
        val start = beginField(p, fieldId)
        p.writeStringList(values)
        endField(p, start)
    }
}
