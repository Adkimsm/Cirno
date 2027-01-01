package io.github.adkimsm.cirno.services;

import android.os.Handler;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class OomAdjService {
    private static final int LMK_PROCPRIO = 1;
    private static final Object HANDLER_LOCK = new Object();
    private static volatile Handler handler;
    private static volatile Class<?> processListClass;
    private static volatile Method writeLmkdMethod;

    public static void init(ClassLoader classLoader) {
        Class<?> clazz = CakeReflection.findClassIfExists("com.android.server.am.ProcessList", classLoader);
        processListClass = clazz;
        writeLmkdMethod = clazz == null ? null : CakeReflection.findMethodExactIfExists(
                clazz, "writeLmkd", ByteBuffer.class, ByteBuffer.class);
    }

    public static void stopForHotReload() {
        synchronized (HANDLER_LOCK) {
            handler = null;
        }
        processListClass = null;
        writeLmkdMethod = null;
    }

    private static Handler getHandler() {
        Handler h = handler;
        if (h != null) return h;
        synchronized (HANDLER_LOCK) {
            h = handler;
            if (h == null) {
                h = Handlers.makeHandlerBackgroundIfActive("OomAdj");
                handler = h;
            }
            return h;
        }
    }

    public static void applyForAppAsync(AppRecord appRecord) {
        if (appRecord == null || !AppConfigs.hasAnyBackgroundOomAdj()) {
            return;
        }
        Handler h = getHandler();
        if (h != null) {
            h.post(() -> applyForApp(appRecord));
        }
    }

    public static void applyForProcessAsync(ProcessRecord processRecord) {
        if (processRecord == null || !AppConfigs.hasAnyBackgroundOomAdj()) {
            return;
        }
        Handler h = getHandler();
        if (h != null) {
            h.post(() -> applyForProcess(processRecord));
        }
    }

    public static void applyForPidAsync(int pid) {
        if (pid <= 0 || !AppConfigs.hasAnyBackgroundOomAdj()) {
            return;
        }
        Handler h = getHandler();
        if (h != null) {
            h.post(() -> applyForProcess(ProcessService.getProcessRecordByPid(pid)));
        }
    }

    private static void applyForApp(AppRecord appRecord) {
        if (!shouldApply(appRecord)) {
            return;
        }
        int adj = AppConfigs.getBackgroundOomAdj(appRecord.getPackageName(), appRecord.getUserId());
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            applyAdj(processRecord, adj);
        }
    }

    private static void applyForProcess(ProcessRecord processRecord) {
        if (processRecord == null) {
            return;
        }
        AppRecord appRecord = processRecord.getAppRecord();
        if (!shouldApply(appRecord)) {
            return;
        }
        applyAdj(processRecord, AppConfigs.getBackgroundOomAdj(appRecord.getPackageName(), appRecord.getUserId()));
    }

    private static boolean shouldApply(AppRecord appRecord) {
        return appRecord != null
                && !appRecord.getAppState().isVisible()
                && AppConfigs.hasBackgroundOomAdj(appRecord.getPackageName(), appRecord.getUserId());
    }

    private static void applyAdj(ProcessRecord processRecord, int adj) {
        if (processRecord == null || processRecord.isDeathProcess() || !AppConfigs.isValidBackgroundOomAdj(adj)) {
            return;
        }
        if (writeLmkd(processRecord.getPid(), processRecord.getRunningUid(), adj)) {
            Log.d("OomAdjService: applied adj=" + adj + " to " + processRecord.getProcessName()
                    + " pid=" + processRecord.getPid());
        }
    }

    private static boolean writeLmkd(int pid, int uid, int adj) {
        Class<?> clazz = processListClass;
        if (clazz == null || pid <= 0) {
            return false;
        }
        ByteBuffer buffer = ByteBuffer.allocate(4 * 4);
        buffer.putInt(LMK_PROCPRIO);
        buffer.putInt(pid);
        buffer.putInt(uid);
        buffer.putInt(adj);
        try {
            Method method = writeLmkdMethod;
            Object result = method != null
                    ? method.invoke(null, buffer, null)
                    : CakeReflection.callStaticMethod(
                            clazz,
                            "writeLmkd",
                            new Class[]{ByteBuffer.class, ByteBuffer.class},
                            buffer,
                            null
                    );
            return Boolean.TRUE.equals(result);
        } catch (Throwable e) {
            Log.w("OomAdjService: writeLmkd failed for pid=" + pid + ": " + e.getMessage());
            return false;
        }
    }
}
