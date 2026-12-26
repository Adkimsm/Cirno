package io.github.adkimsm.cirno.binder;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;

import java.util.Collections;
import java.util.List;

import io.github.adkimsm.cirno.provide.StatusBinderFacade;
import io.github.adkimsm.cirno.provide.ApplicationBinderFacade;
import io.github.adkimsm.cirno.provide.FrozenStateBinderFacade;
import io.github.adkimsm.cirno.provide.BatteryOptimizationBinderFacade;
import io.github.adkimsm.cirno.log.Log;

public class BinderService {
    private static final String KEY_RUNNING = "running";
    private static final String KEY_FROZEN_STATES = "frozenStates";

    private static final Object lock = new Object();
    // refreshFromProvider() 的单飞锁：防止多线程并发 refresh 重复 linkToDeath
    // 导致 DeathRecipient 泄漏。与 lock 不互斥，快速路径只走 lock。
    private static final Object refreshLock = new Object();
    private static ICirnoService hookService;
    private static IBinder hookBinder;
    private static IBinder.DeathRecipient hookDeathRecipient;
    private static volatile String lastConnectError;
    private static volatile IBinder unsupportedBatteryBatchBinder;

    public static StatusBinderFacade getStatusBinder() {
        return statusFacade;
    }

    public static ApplicationBinderFacade getApplicationBinder() {
        return applicationFacade;
    }

    public static FrozenStateBinderFacade getFrozenStateBinder() {
        return frozenStateFacade;
    }

    public static BatteryOptimizationBinderFacade getBatteryOptimizationBinder() {
        return batteryOptimizationFacade;
    }

    public static boolean isConnected() {
        synchronized (lock) {
            if (hookService != null && hookBinder != null && hookBinder.isBinderAlive()) {
                return true;
            }
        }
        return refreshFromProvider();
    }

    public static String getLastConnectError() {
        return lastConnectError;
    }

    public static boolean waitForConnection(long timeoutMs) {
        long deadline = SystemClock.uptimeMillis() + Math.max(0L, timeoutMs);
        do {
            ICirnoService remote = getRemoteService();
            if (remote != null) {
                return true;
            }
            if (SystemClock.uptimeMillis() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(250L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                rememberConnectError("wait for binder interrupted");
                return false;
            }
        } while (true);
    }

    public static MonitorSnapshot getMonitorSnapshot() {
        ICirnoService remote = getRemoteService();
        if (remote == null) {
            return null;
        }
        try {
            Bundle bundle = remote.getMonitorSnapshot();
            if (bundle == null) {
                return null;
            }
            List<String> running = bundle.getStringArrayList(KEY_RUNNING);
            List<String> frozenStates = bundle.getStringArrayList(KEY_FROZEN_STATES);
            return new MonitorSnapshot(
                    running != null ? running : Collections.emptyList(),
                    frozenStates != null ? frozenStates : Collections.emptyList());
        } catch (Throwable e) {
            rememberConnectError("get monitor snapshot failed: " + formatThrowable(e));
            Log.w("BinderService: getMonitorSnapshot failed", e);
            clearHookService();
            return null;
        }
    }

    public static List<String> getInstalledPackageKeys() {
        ICirnoService remote = getRemoteService();
        if (remote == null) {
            throw new IllegalStateException("hook service unavailable");
        }
        try {
            List<String> keys = remote.getInstalledPackageKeys();
            if (keys == null) {
                throw new IllegalStateException("installed package query returned null");
            }
            return keys;
        } catch (Throwable e) {
            rememberConnectError("getInstalledPackageKeys failed: " + formatThrowable(e));
            Log.w("BinderService: getInstalledPackageKeys failed", e);
            clearHookService();
            throw new IllegalStateException("getInstalledPackageKeys failed", e);
        }
    }

    /** Returns null when the provided package is not installed for the user. */
    public static ApplicationInfo getApplicationInfo(String packageName, int userId) {
        ICirnoService remote = getRemoteService();
        if (remote == null) {
            throw new IllegalStateException("hook service unavailable");
        }
        try {
            return remote.getApplicationInfo(packageName, userId);
        } catch (Throwable e) {
            rememberConnectError("getApplicationInfo failed: " + formatThrowable(e));
            Log.w("BinderService: getApplicationInfo failed", e);
            clearHookService();
            throw new IllegalStateException("getApplicationInfo failed", e);
        }
    }

    public static PackageInfo getPackageInfoForSignature(String packageName, int userId) {
        ICirnoService remote = getRemoteService();
        if (remote == null) {
            throw new IllegalStateException("hook service unavailable");
        }
        try {
            return remote.getPackageInfoForSignature(packageName, userId);
        } catch (Throwable e) {
            rememberConnectError("getPackageInfoForSignature failed: " + formatThrowable(e));
            Log.w("BinderService: getPackageInfoForSignature failed", e);
            clearHookService();
            throw new IllegalStateException("getPackageInfoForSignature failed", e);
        }
    }

    public static final class MonitorSnapshot {
        public final List<String> running;
        public final List<String> frozenStates;

        public MonitorSnapshot(List<String> running, List<String> frozenStates) {
            this.running = running;
            this.frozenStates = frozenStates;
        }
    }

    private static final StatusBinderFacade statusFacade = new StatusBinderFacade() {
        @Override
        public String getSignal(String key) {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                return "";
            }
            try {
                return remote.getSignal(key);
            } catch (Throwable e) {
                rememberConnectError("getSignal failed: " + formatThrowable(e));
                Log.w("BinderService: getSignal failed", e);
                clearHookService();
                return "";
            }
        }

        @Override
        public String getStatusSnapshot() {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                String cached = CirnoBinderProvider.getCachedStatusSnapshot();
                return cached != null ? cached : null;
            }
            try {
                return remote.getStatusSnapshot();
            } catch (Throwable e) {
                rememberConnectError("getStatusSnapshot failed: " + formatThrowable(e));
                Log.w("BinderService: getStatusSnapshot failed", e);
                clearHookService();
                String cached = CirnoBinderProvider.getCachedStatusSnapshot();
                return cached != null ? cached : null;
            }
        }

        @Override
        public boolean isPacketAvailable() {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                return false;
            }
            try {
                return remote.isPacketAvailable();
            } catch (Throwable e) {
                rememberConnectError("isPacketAvailable failed: " + formatThrowable(e));
                Log.w("BinderService: isPacketAvailable failed", e);
                clearHookService();
                return false;
            }
        }

        @Override
        public String getHookVersion() {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                return null;
            }
            try {
                return remote.getHookVersion();
            } catch (Throwable e) {
                rememberConnectError("getHookVersion failed: " + formatThrowable(e));
                Log.w("BinderService: getHookVersion failed", e);
                clearHookService();
                return null;
            }
        }
    };

    private static final ApplicationBinderFacade applicationFacade = new ApplicationBinderFacade() {
        @Override
        public List<String> getRunningApplication() {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                return Collections.emptyList();
            }
            try {
                List<String> result = remote.getRunningApplication();
                return result != null ? result : Collections.emptyList();
            } catch (Throwable e) {
                rememberConnectError("getRunningApplication failed: " + formatThrowable(e));
                Log.w("BinderService: getRunningApplication failed", e);
                clearHookService();
                return Collections.emptyList();
            }
        }

        @Override
        public List<String> getProcessesForApp(String packageName, int userId) {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                return Collections.emptyList();
            }
            try {
                List<String> result = remote.getProcessesForApp(packageName, userId);
                return result != null ? result : Collections.emptyList();
            } catch (Throwable e) {
                rememberConnectError("getProcessesForApp failed: " + formatThrowable(e));
                Log.w("BinderService: getProcessesForApp failed", e);
                clearHookService();
                return Collections.emptyList();
            }
        }

        @Override
        public String getRunningProcessesForApp(String packageName, int userId) {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                return "{}";
            }
            try {
                String result = remote.getRunningProcessesForApp(packageName, userId);
                return result != null ? result : "{}";
            } catch (Throwable e) {
                rememberConnectError("getRunningProcessesForApp failed: " + formatThrowable(e));
                Log.w("BinderService: getRunningProcessesForApp failed", e);
                clearHookService();
                return "{}";
            }
        }

        @Override
        public String getNetworkSpeed(String packageName, int userId) {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                return "{\"rx\":0,\"tx\":0}";
            }
            try {
                String result = remote.getNetworkSpeed(packageName, userId);
                return result != null ? result : "{\"rx\":0,\"tx\":0}";
            } catch (Throwable e) {
                rememberConnectError("getNetworkSpeed failed: " + formatThrowable(e));
                Log.w("BinderService: getNetworkSpeed failed", e);
                clearHookService();
                return "{\"rx\":0,\"tx\":0}";
            }
        }
    };

    private static final FrozenStateBinderFacade frozenStateFacade = new FrozenStateBinderFacade() {
        @Override
        public String isFrozen(String packageName, int userId) {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                return "NOT_FROZEN[UNKNOWN]";
            }
            try {
                String result = remote.isFrozen(packageName, userId);
                return result != null ? result : "NOT_FROZEN[UNKNOWN]";
            } catch (Throwable e) {
                rememberConnectError("isFrozen failed: " + formatThrowable(e));
                Log.w("BinderService: isFrozen failed", e);
                clearHookService();
                return "NOT_FROZEN[UNKNOWN]";
            }
        }

        @Override
        public List<String> getFrozenStates(List<String> apps) {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                return Collections.emptyList();
            }
            try {
                List<String> result = remote.getFrozenStates(apps);
                return result != null ? result : Collections.emptyList();
            } catch (Throwable e) {
                rememberConnectError("getFrozenStates failed: " + formatThrowable(e));
                Log.w("BinderService: getFrozenStates failed", e);
                clearHookService();
                return Collections.emptyList();
            }
        }
    };

    private static final BatteryOptimizationBinderFacade batteryOptimizationFacade = new BatteryOptimizationBinderFacade() {
        @Override
        public int[] getBatteryOptimizationStates(List<String> packageNames, int[] userIds) {
            if (packageNames.size() != userIds.length) {
                throw new IllegalArgumentException("Package and user counts differ");
            }
            int[] states = new int[packageNames.size()];
            java.util.Arrays.fill(states, BatteryOptimizationBinderFacade.BATTERY_OPTIMIZATION_UNKNOWN);
            if (states.length == 0) return states;
            ICirnoService remote = getRemoteService();
            if (remote == null) return states;
            if (unsupportedBatteryBatchBinder != remote.asBinder()) {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(ICirnoService.DESCRIPTOR);
                    data.writeStringList(packageNames);
                    data.writeIntArray(userIds);
                    // The generated Java proxy does not check transact()'s return value.
                    // Check it explicitly before reading a reply from an old hook side.
                    boolean implemented = remote.asBinder().transact(
                            ICirnoService.Stub.TRANSACTION_getBatteryOptimizationStates, data, reply, 0);
                    if (implemented) {
                        reply.readException();
                        int[] result = reply.createIntArray();
                        return result != null && result.length == states.length ? result : states;
                    }
                    unsupportedBatteryBatchBinder = remote.asBinder();
                } catch (RemoteException e) {
                    Log.w("BatteryOptimizationBinder: batch query failed", e);
                    clearHookService();
                    return states;
                } catch (RuntimeException e) {
                    Log.w("BatteryOptimizationBinder: batch query failed", e);
                    return states;
                } finally {
                    data.recycle();
                    reply.recycle();
                }
            }
            try {
                for (int i = 0; i < states.length; i++) {
                    states[i] = remote.getBatteryOptimizationState(packageNames.get(i), userIds[i]);
                }
            } catch (RemoteException e) {
                Log.w("BatteryOptimizationBinder: legacy query failed", e);
                clearHookService();
            } catch (RuntimeException e) {
                Log.w("BatteryOptimizationBinder: legacy query failed", e);
            }
            return states;
        }

        @Override
        public int getBatteryOptimizationState(String packageName, int userId) {
            ICirnoService remote = getRemoteService();
            if (remote == null) return BatteryOptimizationBinderFacade.BATTERY_OPTIMIZATION_UNKNOWN;
            try {
                return remote.getBatteryOptimizationState(packageName, userId);
            } catch (Throwable e) {
                Log.w("BatteryOptimizationBinder: state query failed package=" + packageName
                        + " userId=" + userId, e);
                clearHookService();
                return BatteryOptimizationBinderFacade.BATTERY_OPTIMIZATION_UNKNOWN;
            }
        }

        @Override
        public boolean isBatteryOptimizationEnabled(String packageName, int userId) {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                Log.w("BatteryOptimizationBinder: remote unavailable while querying package="
                        + packageName + " userId=" + userId);
                return true;
            }
            try {
                return remote.isBatteryOptimizationEnabled(packageName, userId);
            } catch (Throwable e) {
                Log.w("BatteryOptimizationBinder: query failed package=" + packageName
                        + " userId=" + userId, e);
                clearHookService();
                return true;
            }
        }

        @Override
        public boolean setBatteryOptimizationEnabled(String packageName, int userId, boolean enabled) {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                Log.w("BatteryOptimizationBinder: remote unavailable while updating package="
                        + packageName + " userId=" + userId + " enabled=" + enabled);
                return false;
            }
            try {
                boolean result = remote.setBatteryOptimizationEnabled(packageName, userId, enabled);
                if (!result) {
                    Log.w("BatteryOptimizationBinder: remote returned false package=" + packageName
                            + " userId=" + userId + " enabled=" + enabled);
                }
                return result;
            } catch (Throwable e) {
                Log.w("BatteryOptimizationBinder: update failed package=" + packageName
                        + " userId=" + userId + " enabled=" + enabled, e);
                clearHookService();
                return false;
            }
        }

        @Override
        public boolean syncBatteryOptimizationWhitelist() {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                Log.w("BatteryOptimizationBinder: remote unavailable while syncing whitelist");
                return false;
            }
            try {
                boolean result = remote.syncBatteryOptimizationWhitelist();
                if (!result) {
                    Log.w("BatteryOptimizationBinder: remote returned false while syncing whitelist");
                }
                return result;
            } catch (Throwable e) {
                Log.w("BatteryOptimizationBinder: whitelist sync failed", e);
                clearHookService();
                return false;
            }
        }

        @Override
        public void clearBatteryOptimizationPendingSync() {
            ICirnoService remote = getRemoteService();
            if (remote == null) {
                Log.w("BatteryOptimizationBinder: remote unavailable while clearing pending sync");
                return;
            }
            try {
                remote.clearBatteryOptimizationPendingSync();
            } catch (Throwable e) {
                Log.w("BatteryOptimizationBinder: failed to clear pending sync", e);
                clearHookService();
            }
        }
    };

    private static ICirnoService getRemoteService() {
        ICirnoService cached = getCachedIfFresh();
        if (cached != null) {
            return cached;
        }
        // 单飞执行 refresh：等待 refreshLock 的线程通过双重检查直接复用结果，
        // 避免并发 refresh 重复 linkToDeath 导致 DeathRecipient 泄漏
        synchronized (refreshLock) {
            ICirnoService rechecked = getCachedIfFresh();
            if (rechecked != null) {
                return rechecked;
            }
            refreshFromProvider();
        }
        synchronized (lock) {
            return hookService;
        }
    }

    // 缓存可复用时返回之，否则返回 null 表示需要 refresh
    private static ICirnoService getCachedIfFresh() {
        ICirnoService providerService = CirnoBinderProvider.getHookService();
        IBinder providerBinder = providerService != null ? providerService.asBinder() : null;
        synchronized (lock) {
            // Only reuse the cache when it points to the binder currently
            // published by the provider. After a hot reload the process is
            // not killed, so the old binder may still report isBinderAlive()
            // == true while the provider already holds the freshly published
            // one; reusing the stale binder would return the old version.
            if (hookService == null || hookBinder == null || !hookBinder.isBinderAlive()) {
                return null;
            }
            if (providerBinder != null && hookBinder != providerBinder) {
                return null;
            }
            return hookService;
        }
    }

    private static boolean refreshFromProvider() {
        ICirnoService service = CirnoBinderProvider.getHookService();
        if (service == null) {
            rememberConnectError("hook binder not available from provider");
            return false;
        }
        IBinder binder = service.asBinder();
        synchronized (lock) {
            if (hookBinder == binder && hookService != null && binder.isBinderAlive()) {
                rememberConnectError(null);
                return true;
            }
        }
        try {
            IBinder.DeathRecipient dr = BinderService::clearHookService;
            binder.linkToDeath(dr, 0);
            synchronized (lock) {
                if (hookBinder != null && hookDeathRecipient != null && hookBinder != binder) {
                    hookBinder.unlinkToDeath(hookDeathRecipient, 0);
                }
                hookService = service;
                hookBinder = binder;
                hookDeathRecipient = dr;
            }
            rememberConnectError(null);
            return true;
        } catch (RemoteException e) {
            rememberConnectError("hook binder died before linkToDeath");
            clearHookService();
            return false;
        }
    }

    private static void clearHookService() {
        synchronized (lock) {
            if (hookBinder != null && hookDeathRecipient != null) {
                hookBinder.unlinkToDeath(hookDeathRecipient, 0);
            }
            hookService = null;
            hookBinder = null;
            hookDeathRecipient = null;
        }
    }

    private static void rememberConnectError(String message) {
        lastConnectError = message;
    }

    private static String formatThrowable(Throwable throwable) {
        String message = throwable.getMessage();
        if (message == null || message.isBlank()) {
            return throwable.getClass().getSimpleName();
        }
        return throwable.getClass().getSimpleName() + ": " + message;
    }
}
