package io.github.adkimsm.cirno.utils;

import android.os.Process;

import java.nio.file.Files;
import java.nio.file.Paths;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;
import io.github.adkimsm.cirno.log.Log;

public class FrozenRW {
    public static final String cgroupV2 = "/sys/fs/cgroup";
    private static final String cgroupV2FrozenDir = cgroupV2 + "/frozen";
    private static final String cgroupV2UnfrozenDir = cgroupV2 + "/unfrozen";
    private static final String cgroupV2FrozenProcs = cgroupV2FrozenDir + "/cgroup.procs";
    private static final String cgroupV2UnfrozenProcs = cgroupV2UnfrozenDir + "/cgroup.procs";
    private static final boolean cgroupV2SysAppIsolated;

    static {
        String path = "/sys/fs/cgroup/uid_1000/cgroup.freeze";
        cgroupV2SysAppIsolated = !Files.exists(Paths.get(path));
    }

    private static boolean useFrozenMode() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings != null && GlobalSettings.FREEZER_MODE_FROZEN.equals(settings.freezerMode);
    }

    private static boolean writeFrozen(int uid, int pid, int frozenState) {
        return writeFrozen(uid, pid, frozenState, true);
    }

    private static boolean writeFrozen(int uid, int pid, int frozenState, boolean logFailure) {
        if (useFrozenMode()) {
            String path = frozenState == 1 ? cgroupV2FrozenProcs : cgroupV2UnfrozenProcs;
            return RWUtils.writeFrozen(path, pid, logFailure);
        }

        if (!cgroupV2SysAppIsolated) {
            return RWUtils.writeFrozen(cgroupV2 + "/uid_" + uid + "/pid_" + pid + "/cgroup.freeze", frozenState, logFailure);
        }

        if (uid < Process.FIRST_APPLICATION_UID)
            return RWUtils.writeFrozen(cgroupV2 + "/system/uid_" + uid + "/pid_" + pid + "/cgroup.freeze", frozenState, logFailure);
        else
            return RWUtils.writeFrozen(cgroupV2 + "/apps/uid_" + uid + "/pid_" + pid + "/cgroup.freeze", frozenState, logFailure);
    }

    public static boolean ensureFrozenCgroups() {
        boolean initFailed = false;
        try {
            if (!Files.exists(Paths.get(cgroupV2FrozenDir)))
                Files.createDirectory(Paths.get(cgroupV2FrozenDir));
            if (!Files.exists(Paths.get(cgroupV2UnfrozenDir)))
                Files.createDirectory(Paths.get(cgroupV2UnfrozenDir));

            // 初始化 frozen cgroup 为冻结状态
            if (!RWUtils.writeFrozen(cgroupV2FrozenDir + "/cgroup.freeze", 1, false)) {
                Log.w("初始化 frozen/cgroup.freeze=1 失败");
                initFailed = true;
            }

            // 初始化 unfrozen cgroup 为解冻状态
            if (!RWUtils.writeFrozen(cgroupV2UnfrozenDir + "/cgroup.freeze", 0, false)) {
                Log.w("初始化 unfrozen/cgroup.freeze=0 失败");
                initFailed = true;
            }
        } catch (Throwable e) {
            Log.w("创建 frozen/unfrozen cgroup 失败", e);
            initFailed = true;
        }

        // 目录创建与初始化保持无条件执行：用户可能在开机后把冻结模式从 UID 切到 Frozen，
        // 若仅按当前模式初始化，UID 模式下开机将导致运行时切换 Frozen 后无法冻结。
        // 失败信号仅在用户选择了 frozen 模式时上报，供管理器展示对应警告；
        // UID 模式不依赖 frozen 目录，不报避免误报
        boolean ok = !initFailed && isFrozenCgroupsAvailable();
        if (useFrozenMode()) {
            io.github.adkimsm.cirno.services.StatusBinderHub.setSignal("frozen_init_failed", initFailed ? "1" : "");
            io.github.adkimsm.cirno.services.StatusBinderHub.setSignal("frozen_cgroup_failed", ok ? "" : "1");
        } else {
            io.github.adkimsm.cirno.services.StatusBinderHub.setSignal("frozen_init_failed", "");
            io.github.adkimsm.cirno.services.StatusBinderHub.setSignal("frozen_cgroup_failed", "");
        }
        return ok;
    }

    public static boolean isFrozenCgroupsAvailable() {
        return Files.isReadable(Paths.get(cgroupV2FrozenProcs))
                && Files.isWritable(Paths.get(cgroupV2FrozenProcs))
                && Files.isReadable(Paths.get(cgroupV2FrozenDir + "/cgroup.freeze"))
                && Files.isWritable(Paths.get(cgroupV2FrozenDir + "/cgroup.freeze"))
                && Files.isReadable(Paths.get(cgroupV2UnfrozenProcs))
                && Files.isWritable(Paths.get(cgroupV2UnfrozenProcs))
                && Files.isReadable(Paths.get(cgroupV2UnfrozenDir + "/cgroup.freeze"))
                && Files.isWritable(Paths.get(cgroupV2UnfrozenDir + "/cgroup.freeze"));
    }

    public static boolean frozen(int uid, int pid) {
        return writeFrozen(uid, pid, 1);
    }

    public static boolean thaw(int uid, int pid) {
        return writeFrozen(uid, pid, 0);
    }

    public static boolean thawQuietly(int uid, int pid) {
        return writeFrozen(uid, pid, 0, false);
    }
}
