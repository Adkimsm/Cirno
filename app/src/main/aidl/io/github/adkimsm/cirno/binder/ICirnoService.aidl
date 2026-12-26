package io.github.adkimsm.cirno.binder;

import android.os.Bundle;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;

interface ICirnoService {
    String getSignal(String key);
    String getStatusSnapshot();
    boolean isPacketAvailable();
    String getHookVersion();

    List<String> getRunningApplication();
    List<String> getProcessesForApp(String packageName, int userId);
    String getRunningProcessesForApp(String packageName, int userId);
    String getNetworkSpeed(String packageName, int userId);

    String isFrozen(String packageName, int userId);
    List<String> getFrozenStates(in List<String> apps);

    Bundle getMonitorSnapshot();

    int getBatteryOptimizationState(String packageName, int userId);
    boolean isBatteryOptimizationEnabled(String packageName, int userId);
    boolean setBatteryOptimizationEnabled(String packageName, int userId, boolean enabled);
    boolean syncBatteryOptimizationWhitelist();
    void clearBatteryOptimizationPendingSync();

    int[] getBatteryOptimizationStates(in List<String> packageNames, in int[] userIds);

    List<String> getInstalledPackageKeys();
    ApplicationInfo getApplicationInfo(String packageName, int userId);
    PackageInfo getPackageInfoForSignature(String packageName, int userId);
}
