package io.github.adkimsm.cirno.services;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.hooks.android.broadcast.InteractionBroadcastHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.utils.FrozenRW;
import io.github.adkimsm.cirno.utils.ProcUtils;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class ProcessService {
    private static final String WCHAN_V2_FROZEN = "do_freezer_trap";
    private static final Map<String, Map<Integer, ProcessRecord>> PROCESS_NAME_MAP = new ConcurrentHashMap<>();
    private static final Map<Integer, ProcessRecord> PID_MAP = new ConcurrentHashMap<>();
    private static final Object lock = new Object();
    private static volatile Field processNameField;
    private static volatile Field uidField;

    public static ProcessRecord addProcessRecord(Object record) {
        return addProcessRecord(record, true);
    }

    private static ProcessRecord addProcessRecord(Object record, boolean scheduleFreeze) {
        if (record == null)
            return null;

        ProcessRecord processRecord = new ProcessRecord(record);
        AppRecord appRecord = processRecord.getAppRecord();
        if (appRecord == null)
            return null;

        ProcessRecord oldRecord;
        synchronized (lock) {
            Map<Integer, ProcessRecord> records = PROCESS_NAME_MAP.computeIfAbsent(processRecord.getProcessName(), k -> new ConcurrentHashMap<>());
            oldRecord = records.put(processRecord.getRunningUid(), processRecord);
            if (oldRecord != null) {
                int oldPid = oldRecord.getLastKnownPid();
                if (oldPid > 0) {
                    PID_MAP.remove(oldPid, oldRecord);
                }
                AppRecord oldAppRecord = oldRecord.getAppRecord();
                if (oldAppRecord != null)
                    oldAppRecord.getProcessRecords().remove(oldRecord);
            }
            appRecord.getProcessRecords().add(processRecord);
            int pid = processRecord.getPid();
            if (pid > 0) {
                PID_MAP.put(pid, processRecord);
            }
        }

        attachStartProtection(processRecord);
        if (scheduleFreeze) {
            if (oldRecord != null && oldRecord.peekAppRecord() != appRecord)
                NetworkSpeedMonitor.onProcessesChanged(oldRecord.peekAppRecord());
            NetworkSpeedMonitor.onProcessesChanged(appRecord);
        }

        // 被替换的旧记录若仍处于冻结状态且是不同 pid，解冻旧进程避免其永久卡死
        if (oldRecord != null) RecordingEvidence.onProcessRemoved(oldRecord);
        if (oldRecord != null) ServiceExecutionEvidence.onProcessRemoved(oldRecord);
        if (oldRecord != null && oldRecord.getSystemRecord() != record)
            InteractionBroadcastHook.onProcessRemoved(oldRecord.getSystemRecord());
        if (oldRecord != null) {
            int oldPid = oldRecord.getLastKnownPid();
            if (oldPid > 0 && oldPid != processRecord.getPid()) {
                if (oldRecord.isFrozen()) {
                    FrozenRW.thawForRemoval(
                            oldRecord.getRunningUid(),
                            oldPid,
                            oldRecord.getStartTime(),
                            oldRecord.getFrozenMode(),
                            oldRecord.getFrozenPath(),
                            false);
                } else {
                    FrozenRW.forgetFrozenMove(oldPid, oldRecord.getStartTime());
                    if (FrozenRW.isFrozenModeEnabled()) {
                        FrozenRW.rescueFrozenChildrenAsync(oldRecord.getRunningUid(), oldPid, true);
                    }
                }
            }
        }

        if (scheduleFreeze)
            AudioPlaybackEvidence.onProcessAdded(appRecord);
        if (scheduleFreeze)
            FreezerHandler.sendFreezeMessage(appRecord, "进程启动");

        if (scheduleFreeze)
            LocationEvidence.onProcessAdded();
        if (scheduleFreeze)
            RecordingEvidence.onSystemReady();

        return processRecord;
    }

    public static void onPidMapped(Object record) {
        ProcessRecord process = getProcessRecord(record);
        if (process != null && process.getSystemRecord() == record) {
            int pid = process.getPid();
            if (pid > 0) {
                PID_MAP.put(pid, process);
                process.onPidAssigned();
            }
            process.ensureStartTime();
            attachStartProtection(process);
            NetworkSpeedMonitor.onProcessesChanged(process.peekAppRecord());
        }
    }

    public static void indexPid(Object record, int pid) {
        if (record == null || pid <= 0) {
            return;
        }
        ProcessRecord process = getProcessRecord(record);
        if (process != null && process.getSystemRecord() == record) {
            PID_MAP.put(pid, process);
            process.onPidAssigned();
        }
    }

    private static void attachStartProtection(ProcessRecord process) {
        AppRecord owner = process.peekAppRecord();
        if (owner != null && process.getPid() > 0 && process.getRunningUid() == owner.getUid()
                && AppService.peek(owner.getPackageName(), owner.getUserId()) == owner) {
            BackgroundStartProtection.attach(owner.getPackageName(), owner.getUserId(), owner);
        }
    }

    public static boolean rebuildFromSystem() {
        try {
            Object ams = ActivityManagerService.getInstance();
            if (ams == null) {
                Log.w("ProcessService rebuild skipped: ActivityManagerService is null");
                return false;
            }

            Object mPidsSelfLocked = ActivityManagerService.getPidsSelfLocked();
            if (mPidsSelfLocked == null) {
                Log.w("ProcessService rebuild skipped: mPidsSelfLocked is null");
                return false;
            }

            synchronized (lock) {
                PROCESS_NAME_MAP.clear();
                PID_MAP.clear();
                AppService.clearRecords();
            }

            // 只在持有 AMS 热锁期间做引用拷贝，反射解析 / PMS 查询 / 读 /proc 全部移到锁外
            java.util.ArrayList<Object> rawRecords = new java.util.ArrayList<>();
            synchronized (mPidsSelfLocked) {
                int size = ActivityManagerService.getPidMapSizeLocked(mPidsSelfLocked);
                for (int i = 0; i < size; i++) {
                    Object systemProcessRecord = CakeReflection.callMethod(mPidsSelfLocked, "valueAt", i);
                    if (systemProcessRecord != null)
                        rawRecords.add(systemProcessRecord);
                }
            }

            int rebuiltProcesses = 0;
            int frozenProcesses = 0;
            for (Object systemProcessRecord : rawRecords) {
                ProcessRecord processRecord = addProcessRecord(systemProcessRecord, false);
                if (processRecord == null)
                    continue;

                rebuiltProcesses++;
                int pid = processRecord.getPid();
                if (pid > 0) {
                    processRecord.ensureStartTime();
                    FrozenRW.ObservedFrozen observed = FrozenRW.observeFrozen(processRecord.getRunningUid(), pid);
                    if (observed.frozen()) {
                        processRecord.markFrozen(observed.mode(), observed.path());
                        AppRecord appRecord = processRecord.getAppRecord();
                        if (appRecord != null)
                            appRecord.setFrozen(true);
                        frozenProcesses++;
                    } else if (WCHAN_V2_FROZEN.equals(ProcUtils.readWchan(pid))) {
                        processRecord.setFrozen(true);
                        AppRecord appRecord = processRecord.getAppRecord();
                        if (appRecord != null)
                            appRecord.setFrozen(true);
                        frozenProcesses++;
                    }
                }
            }

            Log.i("ProcessService rebuilt from system: processes=" + rebuiltProcesses + ", frozen=" + frozenProcesses);
            return true;
        } catch (Throwable e) {
            Log.w("ProcessService rebuild failed", e);
            return false;
        }
    }

    public static AppRecord removeProcessRecord(ProcessRecord processRecord) {
        return removeProcessRecord(processRecord.getProcessName(), processRecord.getRunningUid(), true, null);
    }

    public static AppRecord removeProcessRecordWithoutThaw(ProcessRecord processRecord, String path) {
        return removeProcessRecord(processRecord.getProcessName(), processRecord.getRunningUid(), false, path);
    }

    public static AppRecord removeProcessRecordWithoutThawIfCurrent(ProcessRecord processRecord, String path) {
        if (processRecord == null) return null;
        return removeProcessRecord(processRecord.getProcessName(), processRecord.getRunningUid(), false, path, processRecord, null);
    }

    public static AppRecord removeProcessRecord(String name, int uid) {
        return removeProcessRecord(name, uid, true, null);
    }

    public static AppRecord removeProcessRecord(String name, int uid, Object expectedSystemRecord) {
        return removeProcessRecord(name, uid, true, null, null, expectedSystemRecord);
    }

    private static AppRecord removeProcessRecord(String name, int uid, boolean thawOnRemove, String path) {
        return removeProcessRecord(name, uid, thawOnRemove, path, null, null);
    }

    static boolean matchesExpected(Object actualRecord, Object actualSystemRecord,
                                   Object expectedRecord, Object expectedSystemRecord) {
        if (expectedRecord != null && actualRecord != expectedRecord) {
            return false;
        }
        return expectedSystemRecord == null || actualSystemRecord == expectedSystemRecord;
    }

    private static AppRecord removeProcessRecord(String name, int uid, boolean thawOnRemove, String path,
                                                 ProcessRecord expected, Object expectedSystemRecord) {
        ProcessRecord processRecord;
        AppRecord appRecord;
        boolean shouldThaw;
        int thawUid;
        int thawPid;
        long thawStartTime;
        FrozenRW.Mode thawMode;
        String thawPath;
        String processName;
        boolean cancelManagerPublish = false;
        synchronized (lock) {
            Map<Integer, ProcessRecord> records = PROCESS_NAME_MAP.get(name);
            if (records == null)
                return null;
            processRecord = records.remove(uid);
            if (processRecord == null)
                return null;
            if (!matchesExpected(processRecord, processRecord.getSystemRecord(), expected, expectedSystemRecord)) {
                records.put(uid, processRecord);
                return null;
            }
            if (records.isEmpty())
                PROCESS_NAME_MAP.remove(name, records);
            shouldThaw = processRecord.isFrozen();
            thawUid = processRecord.getRunningUid();
            thawPid = processRecord.getLastKnownPid();
            if (thawPid > 0) {
                PID_MAP.remove(thawPid, processRecord);
            }
            thawStartTime = processRecord.getStartTime();
            thawMode = processRecord.getFrozenMode();
            thawPath = processRecord.getFrozenPath();
            processName = processRecord.getProcessName();
            appRecord = processRecord.getAppRecord();
            if (appRecord != null) {
                appRecord.getProcessRecords().remove(processRecord);
                MediaControlRecovery.onProcessRemoved(appRecord, processRecord);
                LocationEvidence.onProcessRemoved(processRecord);
                RecordingEvidence.onProcessRemoved(processRecord);
                ServiceExecutionEvidence.onProcessRemoved(processRecord);
                if (appRecord.getProcessRecords().isEmpty()) {
                    if (appRecord.getUserId() == 0 && GlobalVars.PACKAGE_NAME.equals(appRecord.getPackageName())) {
                        cancelManagerPublish = true;
                    }
                    BackgroundStartProtection.onLastProcessRemoved(appRecord, appRecord.getAppState());
                    // The queue token survives reset. Serialize with old-state posts, not the AppRecord lock.
                    synchronized (appRecord.getAppState()) {
                        FreezerHandler.removeAppMessage(appRecord);
                        FreezerHandler.cancelNotificationWait(appRecord.getAppState());
                        appRecord.reset();
                    }
                    io.github.adkimsm.cirno.hooks.android.activity.ActivityStatsHook.clearForApp(
                            appRecord.getPackageName(), appRecord.getUserId());
                    AudioPlaybackEvidence.forget(appRecord);
                } else {
                    appRecord.setFrozen(hasFrozenProcess(appRecord));
                }
            }
        }
        NetworkSpeedMonitor.onProcessesChanged(appRecord);
        InteractionBroadcastHook.onProcessRemoved(processRecord.getSystemRecord());
        if (cancelManagerPublish) {
            MonitorBinderHub.cancelPendingManagerPublish();
        }
        if (thawOnRemove && shouldThaw) {
            FrozenRW.thawForRemoval(thawUid, thawPid, thawStartTime, thawMode, thawPath, true);
        } else if (!thawOnRemove && thawPid > 0) {
            FrozenRW.thawForRemoval(thawUid, thawPid, thawStartTime, thawMode, thawPath, false);
        } else if (thawPid > 0) {
            FrozenRW.forgetFrozenMove(thawPid, thawStartTime);
            if (FrozenRW.isFrozenModeEnabled()) {
                FrozenRW.rescueFrozenChildrenAsync(thawUid, thawPid, true);
            }
        }
        if (!thawOnRemove && (appRecord == null || FreezerService.shouldLogApp(appRecord))) {
            String packageName = appRecord == null ? processRecord.getPackageName() : appRecord.getPackageNameWithUser();
            Log.d(packageName + " 进程 " + processName + "(pid=" + thawPid + ") 被取消管理，路径: " + path);
        }
        return appRecord;
    }

    private static boolean hasFrozenProcess(AppRecord appRecord) {
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (processRecord != null && !processRecord.isDeathProcess() && processRecord.isFrozen())
                return true;
        }
        return false;
    }

    public static void clearForHotReload() {
        synchronized (lock) {
            PROCESS_NAME_MAP.clear();
            PID_MAP.clear();
            processNameField = null;
            uidField = null;
        }
    }

    public static ProcessRecord getProcessRecord(Object record) {
        if (record == null)
            return null;
        // 广播分发等热路径高频调用：直接用缓存 Field 读两个字段做 map 查询，
        // 不再构造完整 ProcessRecord 包装（旧实现每次 4 次反射 + AppService 查询）
        try {
            Field nameField = processNameField;
            Field idField = uidField;
            if (nameField == null || idField == null) {
                Class<?> clazz = record.getClass();
                nameField = CakeReflection.findField(clazz, "processName");
                idField = CakeReflection.findField(clazz, "uid");
                processNameField = nameField;
                uidField = idField;
            }
            String processName = (String) nameField.get(record);
            int uid = idField.getInt(record);
            return getProcessRecord(processName, uid);
        } catch (Throwable e) {
            Diagnostics.warn("进程缓存身份读取失败", e);
            return null;
        }
    }

    public static ProcessRecord getProcessRecord(String processName, int uid) {
        if (processName == null || processName.isEmpty())
            return null;
        Map<Integer, ProcessRecord> map = PROCESS_NAME_MAP.get(processName);
        if (map == null)
            return null;
        return map.get(uid);
    }

    public static ProcessRecord getProcessRecordByPid(int pid) {
        if (pid <= 0) {
            return null;
        }
        ProcessRecord cached = PID_MAP.get(pid);
        if (cached != null) {
            if (cached.getPid() == pid) {
                return cached;
            }
            PID_MAP.remove(pid, cached);
        }
        ProcessRecord processRecord;
        Object mPidsSelfLocked = ActivityManagerService.getPidsSelfLocked();
        if (mPidsSelfLocked == null)
            return null;
        synchronized (mPidsSelfLocked) {
            processRecord = getProcessRecord(CakeReflection.callMethod(mPidsSelfLocked, "get", pid));
        }
        if (processRecord != null && processRecord.getPid() == pid) {
            PID_MAP.put(pid, processRecord);
        }
        return processRecord;
    }
}
