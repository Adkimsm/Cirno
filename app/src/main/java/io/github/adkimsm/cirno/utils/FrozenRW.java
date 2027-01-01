package io.github.adkimsm.cirno.utils;

import android.os.Process;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntToLongFunction;
import java.util.function.Predicate;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;
import io.github.adkimsm.cirno.log.Log;

public class FrozenRW {
    public static final String cgroupV2 = "/sys/fs/cgroup";
    static final String cgroupV2FrozenDir = cgroupV2 + "/frozen";
    static final String cgroupV2UnfrozenDir = cgroupV2 + "/unfrozen";
    static final String cgroupV2FrozenProcs = cgroupV2FrozenDir + "/cgroup.procs";
    static final String cgroupV2UnfrozenProcs = cgroupV2UnfrozenDir + "/cgroup.procs";
    static final String cgroupV2FrozenKnob = cgroupV2FrozenDir + "/cgroup.freeze";
    static final String cgroupV2UnfrozenKnob = cgroupV2UnfrozenDir + "/cgroup.freeze";

    public enum Mode {
        UID,
        FROZEN
    }

    public record FreezeResult(boolean succeeded, Mode mode, String path) {
        static FreezeResult failed(Mode mode) {
            return new FreezeResult(false, mode, null);
        }
    }

    public record ObservedFrozen(Mode mode, String path) {
        public boolean frozen() {
            return mode != null;
        }
    }

    record FrozenMove(long startTime, String originalGroup) {}

    @FunctionalInterface
    interface IntWriter {
        boolean write(String path, int value, boolean logFailure);
    }

    private static final ConcurrentHashMap<Integer, FrozenMove> FROZEN_MOVES = new ConcurrentHashMap<>();
    private static final Object[] V2_THAW_LOCKS = new Object[32];

    static {
        Arrays.setAll(V2_THAW_LOCKS, index -> new Object());
    }

    public static boolean isFrozenModeEnabled() {
        return useFrozenMode();
    }

    public static void clearForHotReload() {
        FROZEN_MOVES.clear();
        FrozenChildReaper.clearForHotReload();
    }

    private static boolean useFrozenMode() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings != null && GlobalSettings.FREEZER_MODE_FROZEN.equals(settings.freezerMode);
    }

    public static boolean ensureFrozenCgroups() {
        boolean initFailed = false;
        try {
            if (!Files.exists(Paths.get(cgroupV2FrozenDir)))
                Files.createDirectory(Paths.get(cgroupV2FrozenDir));
            if (!Files.exists(Paths.get(cgroupV2UnfrozenDir)))
                Files.createDirectory(Paths.get(cgroupV2UnfrozenDir));

            // 初始化 frozen cgroup 为冻结状态
            if (!RWUtils.writeFrozen(cgroupV2FrozenKnob, 1, false)) {
                Log.w("初始化 frozen/cgroup.freeze=1 失败");
                initFailed = true;
            }

            // 初始化 unfrozen cgroup 为解冻状态
            if (!RWUtils.writeFrozen(cgroupV2UnfrozenKnob, 0, false)) {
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
                && Files.isReadable(Paths.get(cgroupV2FrozenKnob))
                && Files.isWritable(Paths.get(cgroupV2FrozenKnob))
                && Files.isReadable(Paths.get(cgroupV2UnfrozenProcs))
                && Files.isWritable(Paths.get(cgroupV2UnfrozenProcs))
                && Files.isReadable(Paths.get(cgroupV2UnfrozenKnob))
                && Files.isWritable(Paths.get(cgroupV2UnfrozenKnob));
    }

    public static boolean frozen(int uid, int pid) {
        return frozenWithResult(uid, pid, ProcUtils.UNKNOWN_START_TIME).succeeded();
    }

    public static FreezeResult frozenWithResult(int uid, int pid, long startTime) {
        if (useFrozenMode()) {
            FreezeResult result = freezeMembership(
                    pid,
                    startTime,
                    true,
                    FROZEN_MOVES,
                    ignored -> true,
                    ProcUtils::readStartTime,
                    ProcUtils::readCgroupV2Path,
                    RWUtils::readText,
                    RWUtils::writeFrozen
            );
            if (result.succeeded()) {
                FrozenChildReaper.markUidTouched(uid);
            }
            return result;
        }
        return freezeUid(
                uid,
                pid,
                startTime,
                true,
                ProcUtils::readStartTime,
                FrozenRW::pathExists,
                RWUtils::writeFrozen
        );
    }

    public static boolean thaw(int uid, int pid) {
        return thaw(uid, pid, ProcUtils.UNKNOWN_START_TIME, null, null, true, false);
    }

    public static boolean thawQuietly(int uid, int pid) {
        return thaw(uid, pid, ProcUtils.UNKNOWN_START_TIME, null, null, false, false);
    }

    public static boolean thaw(int uid, int pid, long startTime, Mode recordedMode, String recordedPath) {
        return thaw(uid, pid, startTime, recordedMode, recordedPath, true, false);
    }

    public static boolean thawQuietly(int uid, int pid, long startTime, Mode recordedMode, String recordedPath) {
        return thaw(uid, pid, startTime, recordedMode, recordedPath, false, false);
    }

    public static boolean thawForRemoval(int uid, int pid, long startTime, Mode recordedMode, String recordedPath, boolean logFailure) {
        return thaw(uid, pid, startTime, recordedMode, recordedPath, logFailure, true);
    }

    private static boolean thaw(
            int uid,
            int pid,
            long startTime,
            Mode recordedMode,
            String recordedPath,
            boolean logFailure,
            boolean leaderRemoved
    ) {
        Mode targetMode = recordedMode;
        boolean observedFrozen = false;
        if (targetMode == null) {
            String currentGroup = ProcUtils.readCgroupV2Path(pid);
            if (isFrozenMembership(currentGroup)) {
                observedFrozen = true;
                targetMode = Mode.FROZEN;
            } else {
                targetMode = useFrozenMode() ? Mode.FROZEN : Mode.UID;
            }
        }
        if (targetMode == Mode.FROZEN) {
            if (recordedMode == Mode.FROZEN || observedFrozen) {
                FrozenChildReaper.markUidTouched(uid);
            }
            boolean thawed = thawMembership(
                    uid,
                    pid,
                    startTime,
                    logFailure,
                    FROZEN_MOVES,
                    ProcUtils::isAlive,
                    ProcUtils::readStartTime,
                    ProcUtils::readCgroupV2Path,
                    RWUtils::readText,
                    RWUtils::writeFrozen
            );
            if (thawed || leaderRemoved) {
                FrozenChildReaper.rescueFrozenChildrenAsync(uid, pid, leaderRemoved);
            }
            return thawed;
        }
        return thawUid(
                uid,
                pid,
                startTime,
                recordedPath,
                logFailure,
                ProcUtils::isAlive,
                ProcUtils::readStartTime,
                FrozenRW::pathExists,
                RWUtils::readText,
                RWUtils::writeFrozen
        );
    }

    public static ObservedFrozen observeFrozen(int uid, int pid) {
        return observeFrozen(uid, pid, ProcUtils::readCgroupV2Path, RWUtils::readText);
    }

    public static void forgetFrozenMove(int pid, long startTime) {
        forgetFrozenMove(FROZEN_MOVES, pid, startTime);
    }

    static FrozenMove peekFrozenMove(int pid) {
        return pid > 0 ? FROZEN_MOVES.get(pid) : null;
    }

    static boolean hasRecordedMove(int pid) {
        return pid > 0 && FROZEN_MOVES.containsKey(pid);
    }

    static void forgetFrozenMove(int pid, FrozenMove expected) {
        if (pid > 0 && expected != null) {
            FROZEN_MOVES.remove(pid, expected);
        }
    }

    static void forgetFrozenMove(ConcurrentHashMap<Integer, FrozenMove> moves, int pid, long startTime) {
        FrozenMove move = moves.get(pid);
        if (move != null && (startTime < 0L || move.startTime() == startTime)) {
            moves.remove(pid, move);
        }
    }

    static List<String> cgroupV2UidDirs(int uid) {
        List<String> dirs = new ArrayList<>(3);
        if (uid < Process.FIRST_APPLICATION_UID) {
            dirs.add(cgroupV2 + "/system/uid_" + uid);
            dirs.add(cgroupV2 + "/apps/uid_" + uid);
        } else {
            dirs.add(cgroupV2 + "/apps/uid_" + uid);
            dirs.add(cgroupV2 + "/system/uid_" + uid);
        }
        dirs.add(cgroupV2 + "/uid_" + uid);
        return dirs;
    }

    static List<String> cgroupV2PidDirs(int uid, int pid) {
        List<String> dirs = new ArrayList<>(3);
        if (uid < Process.FIRST_APPLICATION_UID) {
            dirs.add(cgroupV2 + "/system/uid_" + uid + "/pid_" + pid);
            dirs.add(cgroupV2 + "/apps/uid_" + uid + "/pid_" + pid);
        } else {
            dirs.add(cgroupV2 + "/apps/uid_" + uid + "/pid_" + pid);
            dirs.add(cgroupV2 + "/system/uid_" + uid + "/pid_" + pid);
        }
        dirs.add(cgroupV2 + "/uid_" + uid + "/pid_" + pid);
        return dirs;
    }

    static List<String> cgroupV2PidFreezePaths(int uid, int pid) {
        List<String> dirs = cgroupV2PidDirs(uid, pid);
        List<String> paths = new ArrayList<>(dirs.size());
        for (String dir : dirs) {
            paths.add(dir + "/cgroup.freeze");
        }
        return paths;
    }

    static boolean isFrozenMembership(String cgroupPath) {
        return cgroupPath != null && ("/frozen".equals(cgroupPath) || cgroupPath.startsWith("/frozen/"));
    }

    static boolean isUnfrozenMembership(String cgroupPath) {
        return cgroupPath != null && ("/unfrozen".equals(cgroupPath) || cgroupPath.startsWith("/unfrozen/"));
    }

    static boolean isSafeOriginalGroup(String group) {
        return group != null
                && group.startsWith("/")
                && !"/".equals(group)
                && !isFrozenMembership(group)
                && !group.contains("//")
                && !group.endsWith("/..")
                && !group.contains("/../")
                && !group.endsWith("/.")
                && !group.contains("/./");
    }

    static List<String> v2ThawDestinations(int uid, int pid, String originalGroup) {
        List<String> destinations = new ArrayList<>(5);
        if (isSafeOriginalGroup(originalGroup)) {
            addUnique(destinations, cgroupV2 + originalGroup);
        }
        if (uid >= 0 && pid > 0) {
            for (String dir : cgroupV2PidDirs(uid, pid)) {
                addUnique(destinations, dir);
            }
        }
        addUnique(destinations, cgroupV2UnfrozenDir);
        return destinations;
    }

    static FreezeResult freezeUid(
            int uid,
            int pid,
            long startTime,
            boolean logFailure,
            IntToLongFunction startTimeReader,
            Predicate<String> existsChecker,
            IntWriter writer
    ) {
        if (pid <= 0) {
            return FreezeResult.failed(Mode.UID);
        }
        if (startTime >= 0L && !ProcUtils.sameInstance(startTime, startTimeReader.applyAsLong(pid))) {
            return FreezeResult.failed(Mode.UID);
        }
        List<String> candidates = cgroupV2PidFreezePaths(uid, pid);
        for (String path : candidates) {
            if (!existsChecker.test(path)) {
                continue;
            }
            if (startTime >= 0L && !ProcUtils.sameInstance(startTime, startTimeReader.applyAsLong(pid))) {
                return FreezeResult.failed(Mode.UID);
            }
            if (writer.write(path, 1, logFailure)) {
                return new FreezeResult(true, Mode.UID, path);
            }
        }
        if (logFailure) {
            Log.w("UID 模式未找到可用 cgroup.freeze 路径 -> uid=" + uid + " pid=" + pid);
        }
        return FreezeResult.failed(Mode.UID);
    }

    static boolean thawUid(
            int uid,
            int pid,
            long startTime,
            String recordedPath,
            boolean logFailure,
            IntPredicate aliveChecker,
            IntToLongFunction startTimeReader,
            Predicate<String> existsChecker,
            Function<String, String> textReader,
            IntWriter writer
    ) {
        if (pid <= 0) {
            return false;
        }
        if (startTime >= 0L) {
            long observedStartTime = startTimeReader.applyAsLong(pid);
            if (!ProcUtils.sameInstance(startTime, observedStartTime)) {
                return isRecordedInstanceGone(pid, startTime, observedStartTime, aliveChecker);
            }
        }
        if (recordedPath != null && !recordedPath.isEmpty()) {
            if (existsChecker.test(recordedPath)) {
                return writeV2Thaw(recordedPath, logFailure, textReader, writer);
            }
            if (!aliveChecker.test(pid)) {
                return true;
            }
        }
        boolean matchedAny = false;
        boolean success = false;
        for (String path : cgroupV2PidFreezePaths(uid, pid)) {
            if (!existsChecker.test(path)) {
                continue;
            }
            matchedAny = true;
            if (writeV2Thaw(path, logFailure, textReader, writer)) {
                success = true;
            }
        }
        return success || (!matchedAny && !aliveChecker.test(pid));
    }

    static boolean writeV2Thaw(
            String path,
            boolean logFailure,
            Function<String, String> textReader,
            IntWriter writer
    ) {
        Object lock = V2_THAW_LOCKS[path.hashCode() & (V2_THAW_LOCKS.length - 1)];
        synchronized (lock) {
            if ("0".equals(textReader.apply(path))) {
                return true;
            }
            return writer.write(path, 0, logFailure);
        }
    }

    static FreezeResult freezeMembership(
            int pid,
            long startTime,
            boolean logFailure,
            ConcurrentHashMap<Integer, FrozenMove> moves,
            IntPredicate aliveChecker,
            IntToLongFunction startTimeReader,
            IntFunction<String> cgroupReader,
            Function<String, String> textReader,
            IntWriter writer
    ) {
        if (pid <= 0 || !aliveChecker.test(pid)) {
            return FreezeResult.failed(Mode.FROZEN);
        }
        long observedStartTime = startTimeReader.applyAsLong(pid);
        if (observedStartTime < 0L) {
            return FreezeResult.failed(Mode.FROZEN);
        }
        if (startTime >= 0L && !ProcUtils.sameInstance(startTime, observedStartTime)) {
            return FreezeResult.failed(Mode.FROZEN);
        }
        if (!"1".equals(textReader.apply(cgroupV2FrozenKnob))) {
            writer.write(cgroupV2FrozenKnob, 1, false);
            if (!"1".equals(textReader.apply(cgroupV2FrozenKnob))) {
                if (logFailure) {
                    Log.w("Frozen 模式冻结失败: frozen/cgroup.freeze 不为 1 -> pid=" + pid);
                }
                return FreezeResult.failed(Mode.FROZEN);
            }
        }
        String originalGroup = cgroupReader.apply(pid);
        if (originalGroup == null) {
            return FreezeResult.failed(Mode.FROZEN);
        }
        if (isFrozenMembership(originalGroup)) {
            return new FreezeResult(true, Mode.FROZEN, cgroupV2FrozenProcs);
        }
        FrozenMove move = isSafeOriginalGroup(originalGroup)
                ? new FrozenMove(observedStartTime, originalGroup)
                : null;
        if (move != null) {
            moves.put(pid, move);
        }
        if (!ProcUtils.sameInstance(observedStartTime, startTimeReader.applyAsLong(pid))) {
            if (move != null) {
                moves.remove(pid, move);
            }
            return FreezeResult.failed(Mode.FROZEN);
        }
        if (!writer.write(cgroupV2FrozenProcs, pid, logFailure)) {
            if (move != null) {
                moves.remove(pid, move);
            }
            return FreezeResult.failed(Mode.FROZEN);
        }
        String afterGroup = cgroupReader.apply(pid);
        if (isFrozenMembership(afterGroup)) {
            return new FreezeResult(true, Mode.FROZEN, cgroupV2FrozenProcs);
        }
        if (move != null) {
            moves.remove(pid, move);
        }
        if (logFailure) {
            Log.w("Frozen 模式冻结未确认落位 -> pid=" + pid + " cgroup=" + afterGroup);
        }
        return FreezeResult.failed(Mode.FROZEN);
    }

    static boolean thawMembership(
            int uid,
            int pid,
            long startTime,
            boolean logFailure,
            ConcurrentHashMap<Integer, FrozenMove> moves,
            IntPredicate aliveChecker,
            IntToLongFunction startTimeReader,
            IntFunction<String> cgroupReader,
            Function<String, String> textReader,
            IntWriter writer
    ) {
        if (pid <= 0) {
            return false;
        }
        FrozenMove move = moves.get(pid);
        long observedStartTime = startTimeReader.applyAsLong(pid);
        if (move != null && !ProcUtils.sameInstance(move.startTime(), observedStartTime)) {
            if (observedStartTime != ProcUtils.UNKNOWN_START_TIME || !aliveChecker.test(pid)) {
                moves.remove(pid, move);
            }
            long staleMoveStart = move.startTime();
            move = null;
            if (startTime < 0L) {
                return isRecordedInstanceGone(pid, staleMoveStart, observedStartTime, aliveChecker);
            }
        }
        if (startTime >= 0L && !ProcUtils.sameInstance(startTime, observedStartTime)) {
            return isRecordedInstanceGone(pid, startTime, observedStartTime, aliveChecker);
        }
        if (observedStartTime == ProcUtils.UNKNOWN_START_TIME) {
            return !aliveChecker.test(pid);
        }
        String currentGroup = cgroupReader.apply(pid);
        if (currentGroup == null) {
            if (move != null) {
                moves.remove(pid, move);
            }
            return !aliveChecker.test(pid);
        }
        if (!isFrozenMembership(currentGroup)) {
            if (move != null) {
                moves.remove(pid, move);
            }
            return true;
        }
        List<String> destinations = v2ThawDestinations(uid, pid, move == null ? null : move.originalGroup());
        for (String destination : destinations) {
            if (!"0".equals(textReader.apply(destination + "/cgroup.freeze"))) {
                continue;
            }
            long currentStartTime = startTimeReader.applyAsLong(pid);
            if (!ProcUtils.sameInstance(observedStartTime, currentStartTime)) {
                if (move != null) {
                    moves.remove(pid, move);
                }
                return isRecordedInstanceGone(pid, observedStartTime, currentStartTime, aliveChecker);
            }
            if (!writer.write(destination + "/cgroup.procs", pid, false)) {
                continue;
            }
            String afterGroup = cgroupReader.apply(pid);
            if (afterGroup != null && !isFrozenMembership(afterGroup)) {
                if (move != null) {
                    moves.remove(pid, move);
                }
                return true;
            }
            if (afterGroup == null) {
                if (move != null) {
                    moves.remove(pid, move);
                }
                return !aliveChecker.test(pid);
            }
        }
        if (logFailure) {
            Log.w("Frozen 模式解冻未确认 -> pid=" + pid + " cgroup=" + currentGroup);
        }
        return false;
    }

    static ObservedFrozen observeFrozen(
            int uid,
            int pid,
            IntFunction<String> cgroupReader,
            Function<String, String> textReader
    ) {
        if (pid <= 0) {
            return new ObservedFrozen(null, null);
        }
        if (isFrozenMembership(cgroupReader.apply(pid)) && "1".equals(textReader.apply(cgroupV2FrozenKnob))) {
            return new ObservedFrozen(Mode.FROZEN, cgroupV2FrozenProcs);
        }
        if (uid >= 0) {
            for (String path : cgroupV2PidFreezePaths(uid, pid)) {
                if ("1".equals(textReader.apply(path))) {
                    return new ObservedFrozen(Mode.UID, path);
                }
            }
        }
        return new ObservedFrozen(null, null);
    }

    public static void rescueFrozenChildrenAsync(int uid, int leaderPid, boolean leaderRemoved) {
        FrozenChildReaper.rescueFrozenChildrenAsync(uid, leaderPid, leaderRemoved);
    }

    public static void restoreProcessGroupBeforeKill(int uid, int pid) {
        FrozenChildReaper.restoreProcessGroupBeforeKill(uid, pid);
    }

    private static boolean isRecordedInstanceGone(
            int pid,
            long recordedStartTime,
            long observedStartTime,
            IntPredicate aliveChecker
    ) {
        if (observedStartTime == ProcUtils.UNKNOWN_START_TIME) {
            return !aliveChecker.test(pid);
        }
        return recordedStartTime >= 0L && recordedStartTime != observedStartTime;
    }

    private static boolean pathExists(String path) {
        return RWUtils.pathExists(path);
    }

    private static void addUnique(List<String> list, String value) {
        if (!list.contains(value)) {
            list.add(value);
        }
    }
}
