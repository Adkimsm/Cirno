package io.github.adkimsm.cirno.services;

import android.content.pm.ApplicationInfo;
import android.os.Process;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.utils.PKGUtils;

public class AppService {
    private static final Map<Integer, Map<String, AppRecord>> APP_RECORD_MAP = new ConcurrentHashMap<>();
    private static final Map<Integer, List<AppRecord>> UID_RECORD_MAP = new ConcurrentHashMap<>();

    static void putRecordForTest(int userId, String packageName, AppRecord record) {
        APP_RECORD_MAP.computeIfAbsent(userId, ignored -> new ConcurrentHashMap<>()).put(packageName, record);
    }

    public static AppRecord get(ApplicationInfo applicationInfo, int userId) {
        if (applicationInfo == null)
            return null;
        String packageName = applicationInfo.packageName;
        if (packageName == null || packageName.equals("android"))
            return null;
        if (PKGUtils.getUserId(applicationInfo.uid) != userId)
            return get(packageName, userId);

        Map<String, AppRecord> appRecords = APP_RECORD_MAP.computeIfAbsent(userId, k -> new ConcurrentHashMap<>());
        return appRecords.computeIfAbsent(packageName, pkg -> new AppRecord(applicationInfo));
    }

    public static AppRecord get(String packageName, int userId) {
        if (packageName == null || packageName.equals("android"))
            return null;

        Map<String, AppRecord> appRecords = APP_RECORD_MAP.computeIfAbsent(userId, k -> new ConcurrentHashMap<>());

        return appRecords.computeIfAbsent(packageName, pkg -> {
            ApplicationInfo applicationInfo = ActivityManagerService.getApplicationInfo(pkg, userId);
            if (applicationInfo == null)
                return null;
            return new AppRecord(applicationInfo);
        });
    }

    /** Returns an existing cache entry without querying PackageManager or creating a record. */
    public static AppRecord peek(String packageName, int userId) {
        if (packageName == null || packageName.equals("android"))
            return null;

        Map<String, AppRecord> appRecords = APP_RECORD_MAP.get(userId);
        return appRecords == null ? null : appRecords.get(packageName);
    }

    public static List<AppRecord> getByUid(int uid) {
        if (uid <= Process.SYSTEM_UID)
            return Collections.emptyList();
        try {
            List<AppRecord> records = UID_RECORD_MAP.get(uid);
            if (records != null)
                return records;
            putAppToCacheByUid(uid);
            records = UID_RECORD_MAP.get(uid);
            if (records == null)
                return Collections.emptyList();
            return records;
        } catch (Throwable e) {
            Log.d("AppService getByUid uid=" + uid, e);
        }
        return Collections.emptyList();
    }

    /** Returns only records already indexed for this UID; never performs a package lookup. */
    public static List<AppRecord> peekByUid(int uid) {
        List<AppRecord> cached = new ArrayList<>();
        for (Map<String, AppRecord> appRecords : APP_RECORD_MAP.values()) {
            if (appRecords == null)
                continue;
            for (AppRecord record : appRecords.values()) {
                if (record != null && record.getUid() == uid)
                    cached.add(record);
            }
        }
        return List.copyOf(cached);
    }

    private static synchronized void putAppToCacheByUid(int uid) {
        if (uid <= Process.SYSTEM_UID) {
            return;
        }

        String[] keys = ActivityManagerService.getPackagesForUid(uid);
        if (keys == null || keys.length == 0) {
            UID_RECORD_MAP.put(uid, Collections.emptyList());
            return;
        }

        List<AppRecord> appRecords = new ArrayList<>();
        for (String key : keys) {
            String[] split = key.split(":");
            int userId = split.length == 1 ? PKGUtils.getUserId(uid) : Integer.parseInt(split[1].trim());
            AppRecord appRecord = get(split[0], userId);
            if (appRecord != null)
                appRecords.add(appRecord);
        }

        UID_RECORD_MAP.put(uid, appRecords);
    }

    public static List<AppRecord> getAllRecordsSnapshot() {
        LinkedHashSet<AppRecord> records = new LinkedHashSet<>();
        for (Map<String, AppRecord> appRecords : APP_RECORD_MAP.values()) {
            if (appRecords == null || appRecords.isEmpty()) {
                continue;
            }
            records.addAll(appRecords.values());
        }
        return List.copyOf(records);
    }

    public static void evictPackage(String packageName, int userId) {
        if (packageName == null || packageName.isEmpty())
            return;
        Map<String, AppRecord> appRecords = APP_RECORD_MAP.get(userId);
        if (appRecords == null)
            return;
        appRecords.computeIfPresent(packageName, (pkg, existing) -> {
            if (!existing.getProcessRecords().isEmpty())
                return existing;
            UID_RECORD_MAP.remove(existing.getUid());
            return null;
        });
    }

    public static void evictUid(int uid) {
        if (uid > Process.SYSTEM_UID) {
            UID_RECORD_MAP.remove(uid);
        }
    }

    public static void evictUser(int userId) {
        Map<String, AppRecord> appRecords = APP_RECORD_MAP.get(userId);
        if (appRecords != null) {
            for (String pkg : new ArrayList<>(appRecords.keySet())) {
                evictPackage(pkg, userId);
            }
            if (appRecords.isEmpty()) {
                APP_RECORD_MAP.remove(userId, appRecords);
            }
        }
        UID_RECORD_MAP.keySet().removeIf(uid -> PKGUtils.getUserId(uid) == userId);
    }

    public static void clearRecords() {
        APP_RECORD_MAP.clear();
        UID_RECORD_MAP.clear();
    }

    public static List<Map<String, Object>> saveAppStates() {
        List<Map<String, Object>> states = new ArrayList<>();
        for (AppRecord appRecord : getAllRecordsSnapshot()) {
            if (appRecord == null)
                continue;
            HashMap<String, Object> state = new HashMap<>();
            state.put("packageName", appRecord.getPackageName());
            state.put("userId", appRecord.getUserId());
            state.put("appState", appRecord.getAppState().saveState());
            states.add(state);
        }
        return states;
    }

    public static void restoreAppStates(Object savedStates) {
        if (!(savedStates instanceof List<?> states))
            return;

        int restored = 0;
        for (Object value : states) {
            if (!(value instanceof Map<?, ?> state))
                continue;
            Object packageName = state.get("packageName");
            Object userId = state.get("userId");
            if (!(packageName instanceof String) || !(userId instanceof Integer))
                continue;

            AppRecord appRecord = get((String) packageName, (Integer) userId);
            if (appRecord == null)
                continue;
            appRecord.getAppState().restoreState(state.get("appState"));
            restored++;
        }
        Log.i("AppService restored app states: " + restored);
    }
}
