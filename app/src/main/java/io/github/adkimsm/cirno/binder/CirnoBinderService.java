package io.github.adkimsm.cirno.binder;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Binder;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.provide.ApplicationBinderFacade;
import io.github.adkimsm.cirno.provide.FrozenStateBinderFacade;
import io.github.adkimsm.cirno.services.BatteryOptimizationService;
import io.github.adkimsm.cirno.services.ActivityManagerService;
import io.github.adkimsm.cirno.services.MonitorBinderHub;
import io.github.adkimsm.cirno.services.StatusBinderHub;

public final class CirnoBinderService {
    private static final String MANAGER_PACKAGE = "io.github.adkimsm.cirno";
    private static final String KEY_RUNNING = "running";
    private static final String KEY_FROZEN_STATES = "frozenStates";

    private static final ICirnoService.Stub SERVICE = new ICirnoService.Stub() {
        @Override
        public String getSignal(String key) {
            enforceUiCaller();
            try {
                return StatusBinderHub.getSignal(key);
            } catch (Exception e) {
                Log.w("CirnoBinderService getSignal failed", e);
                return "";
            }
        }

        @Override
        public String getStatusSnapshot() {
            enforceUiCaller();
            try {
                return StatusBinderHub.statusBinder.getStatusSnapshot();
            } catch (Exception e) {
                Log.w("CirnoBinderService getStatusSnapshot failed", e);
                return null;
            }
        }

        @Override
        public boolean isPacketAvailable() {
            enforceUiCaller();
            try {
                return StatusBinderHub.statusBinder.isPacketAvailable();
            } catch (Exception e) {
                Log.w("CirnoBinderService isPacketAvailable failed", e);
                return false;
            }
        }

        @Override
        public String getHookVersion() {
            enforceUiCaller();
            try {
                return StatusBinderHub.statusBinder.getHookVersion();
            } catch (Exception e) {
                Log.w("CirnoBinderService getHookVersion failed", e);
                return null;
            }
        }

        @Override
        public List<String> getInstalledPackageKeys() {
            enforceUiCaller();
            long identity = Binder.clearCallingIdentity();
            try {
                return new ArrayList<>(ActivityManagerService.getInstalledPackageKeys());
            } catch (Throwable e) {
                Log.w("CirnoBinderService getInstalledPackageKeys failed", e);
                throw new IllegalStateException("getInstalledPackageKeys failed", e);
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        }

        @Override
        public ApplicationInfo getApplicationInfo(String packageName, int userId) {
            enforceUiCaller();
            long identity = Binder.clearCallingIdentity();
            try {
                return ActivityManagerService.getApplicationInfoForList(packageName, userId);
            } catch (Throwable e) {
                Log.w("CirnoBinderService getApplicationInfo failed: " + packageName + "#" + userId, e);
                throw new IllegalStateException("getApplicationInfo failed", e);
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        }

        @Override
        public PackageInfo getPackageInfoForSignature(String packageName, int userId) {
            enforceUiCaller();
            long identity = Binder.clearCallingIdentity();
            try {
                return ActivityManagerService.getPackageInfoForSignature(packageName, userId);
            } catch (Throwable e) {
                Log.w("CirnoBinderService getPackageInfoForSignature failed: " + packageName + "#" + userId, e);
                throw new IllegalStateException("getPackageInfoForSignature failed", e);
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        }

        @Override
        public List<String> getRunningApplication() {
            enforceUiCaller();
            try {
                return new ArrayList<>(MonitorBinderHub.getApplicationBinderFacade().getRunningApplication());
            } catch (Exception e) {
                Log.w("CirnoBinderService getRunningApplication failed", e);
                return Collections.emptyList();
            }
        }

        @Override
        public List<String> getProcessesForApp(String packageName, int userId) {
            enforceUiCaller();
            long identity = Binder.clearCallingIdentity();
            try {
                return new ArrayList<>(MonitorBinderHub.getApplicationBinderFacade().getProcessesForApp(packageName, userId));
            } catch (Exception e) {
                Log.w("CirnoBinderService getProcessesForApp failed", e);
                return Collections.emptyList();
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        }

        @Override
        public String getRunningProcessesForApp(String packageName, int userId) {
            enforceUiCaller();
            try {
                return MonitorBinderHub.getApplicationBinderFacade().getRunningProcessesForApp(packageName, userId);
            } catch (Exception e) {
                Log.w("CirnoBinderService getRunningProcessesForApp failed", e);
                return "{}";
            }
        }

        @Override
        public String getNetworkSpeed(String packageName, int userId) {
            enforceUiCaller();
            try {
                return MonitorBinderHub.getApplicationBinderFacade().getNetworkSpeed(packageName, userId);
            } catch (Exception e) {
                Log.w("CirnoBinderService getNetworkSpeed failed", e);
                return "{\"rx\":0,\"tx\":0}";
            }
        }

        @Override
        public String isFrozen(String packageName, int userId) {
            enforceUiCaller();
            try {
                return MonitorBinderHub.getFrozenStateBinderFacade().isFrozen(packageName, userId);
            } catch (Exception e) {
                Log.w("CirnoBinderService isFrozen failed", e);
                return "NOT_FROZEN[UNKNOWN]";
            }
        }

        @Override
        public List<String> getFrozenStates(List<String> apps) {
            enforceUiCaller();
            try {
                return new ArrayList<>(MonitorBinderHub.getFrozenStateBinderFacade().getFrozenStates(apps));
            } catch (Exception e) {
                Log.w("CirnoBinderService getFrozenStates failed", e);
                return Collections.emptyList();
            }
        }

        @Override
        public Bundle getMonitorSnapshot() {
            enforceUiCaller();
            Bundle bundle = new Bundle();
            try {
                ApplicationBinderFacade applicationBinder = MonitorBinderHub.getApplicationBinderFacade();
                FrozenStateBinderFacade frozenStateBinder = MonitorBinderHub.getFrozenStateBinderFacade();
                List<String> running = new ArrayList<>(applicationBinder.getRunningApplication());
                List<String> frozenStates = new ArrayList<>(frozenStateBinder.getFrozenStates(new ArrayList<>(running)));
                bundle.putStringArrayList(KEY_RUNNING, new ArrayList<>(running));
                bundle.putStringArrayList(KEY_FROZEN_STATES, new ArrayList<>(frozenStates));
            } catch (Exception e) {
                Log.w("CirnoBinderService getMonitorSnapshot failed", e);
                bundle.putStringArrayList(KEY_RUNNING, new ArrayList<>());
                bundle.putStringArrayList(KEY_FROZEN_STATES, new ArrayList<>());
            }
            return bundle;
        }

        @Override
        public int getBatteryOptimizationState(String packageName, int userId) {
            enforceUiCaller();
            long identity = Binder.clearCallingIdentity();
            try {
                return switch (BatteryOptimizationService.getBatteryOptimizationState(packageName, userId)) {
                    case ENABLED -> 1;
                    case DISABLED -> 0;
                    case UNKNOWN -> -1;
                };
            } catch (Exception e) {
                Log.w("CirnoBinderService getBatteryOptimizationState failed", e);
                return -1;
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        }

        @Override
        public boolean isBatteryOptimizationEnabled(String packageName, int userId) {
            enforceUiCaller();
            long identity = Binder.clearCallingIdentity();
            try {
                return BatteryOptimizationService.isBatteryOptimizationEnabled(packageName, userId);
            } catch (Exception e) {
                Log.w("CirnoBinderService isBatteryOptimizationEnabled failed", e);
                return true;
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        }

        @Override
        public boolean setBatteryOptimizationEnabled(String packageName, int userId, boolean enabled) {
            enforceUiCaller();
            long identity = Binder.clearCallingIdentity();
            try {
                BatteryOptimizationService.refreshTakeoverModeFromDisk();
                return BatteryOptimizationService.setBatteryOptimizationEnabled(packageName, userId, enabled);
            } catch (Exception e) {
                Log.w("CirnoBinderService setBatteryOptimizationEnabled failed", e);
                return false;
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        }

        @Override
        public boolean syncBatteryOptimizationWhitelist() {
            enforceUiCaller();
            long identity = Binder.clearCallingIdentity();
            try {
                BatteryOptimizationService.refreshTakeoverModeFromDisk();
                return BatteryOptimizationService.sync();
            } catch (Exception e) {
                Log.w("CirnoBinderService syncBatteryOptimizationWhitelist failed", e);
                return false;
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        }

        @Override
        public void clearBatteryOptimizationPendingSync() {
            enforceUiCaller();
            long identity = Binder.clearCallingIdentity();
            try {
                BatteryOptimizationService.refreshTakeoverModeFromDisk();
                BatteryOptimizationService.clearPendingSync();
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        }

        @Override
        public int[] getBatteryOptimizationStates(List<String> packageNames, int[] userIds) {
            enforceUiCaller();
            long identity = Binder.clearCallingIdentity();
            try {
                return BatteryOptimizationService.getBatteryOptimizationStates(packageNames, userIds);
            } catch (Exception e) {
                Log.w("CirnoBinderService getBatteryOptimizationStates failed", e);
                int[] states = new int[packageNames != null ? packageNames.size() : 0];
                java.util.Arrays.fill(states, -1);
                return states;
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        }
    };

    private CirnoBinderService() {
    }

    public static ICirnoService getService() {
        return SERVICE;
    }

    private static void enforceUiCaller() {
        int uid = Binder.getCallingUid();
        String[] packages = ActivityManagerService.getPackagesForUid(uid);
        if (packages == null) {
            throw new SecurityException("unauthorized caller uid=" + uid);
        }
        for (String packageName : packages) {
            if (MANAGER_PACKAGE.equals(packageName)) {
                return;
            }
        }
        throw new SecurityException("unauthorized caller uid=" + uid);
    }
}
