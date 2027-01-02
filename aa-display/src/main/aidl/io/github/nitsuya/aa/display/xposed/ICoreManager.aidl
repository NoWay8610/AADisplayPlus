package io.github.nitsuya.aa.display.xposed;

import android.location.Location;
import android.view.Surface;
import android.view.SurfaceControl;
import io.github.nitsuya.aa.display.xposed.IVirtualDisplayCreatedListener;
import io.github.nitsuya.aa.display.model.RecentTask;

interface ICoreManager {

    String getVersionName();
    int getVersionCode();
    int getUid();
    long getBuildTime();

    void onCreateDisplay(int with, int height, int densityDpi, IVirtualDisplayCreatedListener listener);
    void setDisplaySurface(in Surface surface);
    void onDestroyDisplay();

    void startLauncher();
    void startActivity(String packageName, int userId);
    void startTaskId(int taskId, String packageName, int userId);
    void moveTaskId(int taskId, boolean isVirtualDisplay);
    void moveTaskToFront(int taskId);
    void moveSecondTaskToFront();
    void removeTask(int taskId);
    void pressKey(int action);
    void touch(in MotionEvent motionEvent);
    void toggleDisplayPower();
    void displayPower(boolean displayPower);

    void addMirror(in SurfaceControl surfaceControl);
    void removeMirror(in SurfaceControl surfaceControl);

    RecentTask getRecentTask();

    void testCode(String action);
    void toast(String msg);
    void printLog(String tag, String msg);

    boolean updateCarLocation(in Location location, long staleTimeoutMs);
    void clearCarLocation();
    boolean setDisplayImePolicy(int imePolicy);

    void onCreateSecondaryDisplay(int width, int height, int densityDpi, IVirtualDisplayCreatedListener listener);
    void setSecondaryDisplaySurface(in Surface surface);
    void onDestroySecondaryDisplay();
    void touchOnDisplay(int displayId, in MotionEvent motionEvent);
    void pressKeyOnDisplay(int displayId, int action);
    void startActivityOnDisplay(int displayId, String packageName, int userId);
    void moveOrStartPackageOnDisplay(int displayId, String packageName, int userId);
    void startLauncherOnDisplay(int displayId);
    RecentTask getRecentTaskForDisplay(int displayId);
    void moveTaskIdToDisplay(int taskId, int targetDisplayId);
    void moveSecondTaskToFrontOnDisplay(int displayId);
    void updatePhoneNavSubDisplay(in byte[] imageBytes, String fitMode);
    void clearPhoneNavSubDisplay();
    void setPhoneImeActive(boolean active, int imeTopPx);
    void syncLauncherConfig(String launcherPackage, String homePackage);
    void setShowFloatingController(boolean show);
    int[] getControllerState();
    boolean performControllerAction(int action);
}