package io.github.nitsuya.aa.display.xposed

import android.location.Location
import android.os.IBinder.DeathRecipient
import android.os.Parcel
import android.os.RemoteException
import android.os.ServiceManager
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceControl
import io.github.nitsuya.aa.display.model.RecentTask
import io.github.nitsuya.template.bases.runIO
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

object CoreManager : ICoreManager, DeathRecipient {
    private const val TAG = "CoreManager"

    private class ServiceProxy(private val obj: ICoreManager) : InvocationHandler {
        override fun invoke(proxy: Any?, method: Method, args: Array<out Any?>?): Any? {
            val result = method.invoke(obj, *args.orEmpty())
            if (method.name != "updateCarLocation" &&
                method.name != "clearCarLocation" &&
                method.name != "updatePhoneNavSubDisplay" &&
                method.name != "clearPhoneNavSubDisplay" &&
                method.name != "getControllerState"
            ) {
                if (result == null) Log.i(TAG, "Call service method ${method.name}")
                else Log.i(TAG, "Call service method ${method.name} with result " + result.toString().take(20))
            }
            return result
        }
    }

    @Volatile
    private var service: ICoreManager? = null

    override fun binderDied() {
        service = null
        Log.e(TAG, "Binder died")
    }

    override fun asBinder() = service?.asBinder()

    override fun getVersionName(): String? {
        return getService()?.versionName
    }

    override fun getVersionCode() = getService()?.versionCode ?: 0

    override fun getUid() = getService()?.uid ?: -1

    override fun getBuildTime(): Long {
        return getService()?.buildTime ?: 0
    }

    override fun onCreateDisplay(with: Int, height: Int, densityDpi: Int, listener: IVirtualDisplayCreatedListener) {
        getService()?.onCreateDisplay(with, height, densityDpi, listener)
    }

    override fun setDisplaySurface(surface: Surface?) {
        getService()?.setDisplaySurface(surface)
    }

    override fun onDestroyDisplay() {
        getService()?.onDestroyDisplay()
    }

    override fun startLauncher() {
        getService()?.startLauncher()
    }

    override fun startActivity(packageName: String, userId: Int) {
        getService()?.startActivity(packageName, userId)
    }

    override fun startTaskId(taskId: Int, packageName: String, userId: Int) {
        getService()?.startTaskId(taskId, packageName, userId)
    }

    override fun moveTaskId(taskId: Int, isVirtualDisplay: Boolean) {
        getService()?.moveTaskId(taskId, isVirtualDisplay)
    }

    override fun moveTaskToFront(taskId: Int) {
        getService()?.moveTaskToFront(taskId)
    }

    override fun moveSecondTaskToFront() {
        getService()?.moveSecondTaskToFront()
    }

    override fun removeTask(taskId: Int){
        getService()?.removeTask(taskId)
    }

    override fun pressKey(action: Int) {
        getService()?.pressKey(action)
    }

    override fun touch(motionEvent: MotionEvent) {
        Log.i(TAG, "CoreManager.touch: action=${motionEvent.action}, " +
            "x=${motionEvent.x}, y=${motionEvent.y}, pointerCount=${motionEvent.pointerCount}")
        val svc = getService()
        if (svc == null) {
            Log.e(TAG, "CoreManager.touch: service is null")
            return
        }
        svc.touch(motionEvent)
    }

    override fun toggleDisplayPower() {
        getService()?.toggleDisplayPower()
    }

    override fun displayPower(displayPower: Boolean) {
        getService()?.displayPower(displayPower)
    }

    override fun addMirror(surfaceControl: SurfaceControl) {
        getService()?.addMirror(surfaceControl)
    }

    override fun removeMirror(surfaceControl: SurfaceControl){
        getService()?.removeMirror(surfaceControl)
    }

    override fun getRecentTask(): RecentTask? {
        return getService()?.recentTask
    }

    override fun testCode(action: String){
        getService()?.testCode(action)
    }

    override fun toast(msg: String){
        getService()?.toast(msg)
    }

    override fun printLog(tag: String, msg: String){
        getService()?.printLog(tag, msg)
    }

    override fun updateCarLocation(location: Location?, staleTimeoutMs: Long): Boolean {
        return runCatching { getService()?.updateCarLocation(location, staleTimeoutMs) ?: false }.getOrDefault(false)
    }

    override fun clearCarLocation() {
        runCatching { getService()?.clearCarLocation() }
    }

    override fun setDisplayImePolicy(imePolicy: Int): Boolean {
        return runCatching { getService()?.setDisplayImePolicy(imePolicy) ?: false }.getOrDefault(false)
    }

    override fun onCreateSecondaryDisplay(width: Int, height: Int, densityDpi: Int, listener: IVirtualDisplayCreatedListener) {
        getService()?.onCreateSecondaryDisplay(width, height, densityDpi, listener)
    }

    override fun setSecondaryDisplaySurface(surface: Surface?) {
        getService()?.setSecondaryDisplaySurface(surface)
    }

    override fun onDestroySecondaryDisplay() {
        getService()?.onDestroySecondaryDisplay()
    }

    override fun touchOnDisplay(displayId: Int, motionEvent: MotionEvent) {
        val svc = getService()
        if (svc == null) {
            Log.e(TAG, "CoreManager.touchOnDisplay: service is null")
            return
        }
        svc.touchOnDisplay(displayId, motionEvent)
    }

    override fun pressKeyOnDisplay(displayId: Int, action: Int) {
        getService()?.pressKeyOnDisplay(displayId, action)
    }

    override fun startActivityOnDisplay(displayId: Int, packageName: String, userId: Int) {
        getService()?.startActivityOnDisplay(displayId, packageName, userId)
    }

    override fun moveOrStartPackageOnDisplay(displayId: Int, packageName: String, userId: Int) {
        getService()?.moveOrStartPackageOnDisplay(displayId, packageName, userId)
    }

    override fun startLauncherOnDisplay(displayId: Int) {
        getService()?.startLauncherOnDisplay(displayId)
    }

    override fun getRecentTaskForDisplay(displayId: Int): RecentTask? {
        return getService()?.getRecentTaskForDisplay(displayId)
    }

    override fun moveTaskIdToDisplay(taskId: Int, targetDisplayId: Int) {
        getService()?.moveTaskIdToDisplay(taskId, targetDisplayId)
    }

    override fun moveSecondTaskToFrontOnDisplay(displayId: Int) {
        getService()?.moveSecondTaskToFrontOnDisplay(displayId)
    }

    override fun updatePhoneNavSubDisplay(imageBytes: ByteArray?, fitMode: String?) {
        runCatching { getService()?.updatePhoneNavSubDisplay(imageBytes, fitMode) }
    }

    override fun clearPhoneNavSubDisplay() {
        runCatching { getService()?.clearPhoneNavSubDisplay() }
    }

    override fun setPhoneImeActive(active: Boolean, imeTopPx: Int) {
        runCatching { getService()?.setPhoneImeActive(active, imeTopPx) }
    }

    override fun syncLauncherConfig(launcherPackage: String?, homePackage: String?) {
        runCatching { getService()?.syncLauncherConfig(launcherPackage, homePackage) }
    }

    override fun setShowFloatingController(show: Boolean) {
        runCatching { getService()?.setShowFloatingController(show) }
    }

    override fun getControllerState(): IntArray {
        return runCatching { getService()?.controllerState ?: IntArray(0) }.getOrDefault(IntArray(0))
    }

    override fun performControllerAction(action: Int): Boolean {
        return runCatching { getService()?.performControllerAction(action) ?: false }.getOrDefault(false)
    }

    private fun getService(): ICoreManager? {
        if (service != null) return service
        val pm = ServiceManager.getService("package")
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        val remote = try {
            data.writeInterfaceToken(BridgeService.DESCRIPTOR)
            data.writeInt(BridgeService.ACTION_GET_BINDER)
            pm.transact(BridgeService.TRANSACTION, data, reply, 0)
            reply.readException()
            val binder = reply.readStrongBinder()
            ICoreManager.Stub.asInterface(binder)
        } catch (e: RemoteException) {
            Log.d(TAG, "Failed to get binder")
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
        if (remote != null) {
            Log.i(TAG, "Binder acquired")
            remote.asBinder().linkToDeath(this, 0)
            service = Proxy.newProxyInstance(
                javaClass.classLoader,
                arrayOf(ICoreManager::class.java),
                ServiceProxy(remote)
            ) as ICoreManager
        }
        return service
    }
}