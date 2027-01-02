package io.github.adkimsm.cirno.utils;

import android.os.Process;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;

import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.ActivityManagerService;
import io.github.adkimsm.cirno.threads.Handlers;

/**
 * Frozen 模式下的逃逸子进程救援与 {@code Process.killProcessGroup} 归位逻辑。
 *
 * <p>不主动发送任何查杀信号：
 * <ul>
 *   <li>解冻或受管进程退出时，将滞留在 {@code /sys/fs/cgroup/frozen} 的同 UID 非受管派生子进程
 *       （以及在主进程已退出/死亡时的 {@code PPid=1} 冻结孤儿）迁回原组或 {@code /unfrozen}；</li>
 *   <li>在原生 {@code Process.killProcessGroup(uid, pid)} 执行前，将滞留在 {@code /frozen} 或
 *       {@code /unfrozen} 的主进程及逃逸子进程归位回 {@code [apps/]uid_&lt;uid&gt;/pid_&lt;pid&gt;}，
 *       由 Android 原生 {@code libprocessgroup} 完成查杀与目录清理。</li>
 * </ul>
 */
final class FrozenChildReaper {
    private static final int PER_USER_RANGE = 100_000;
    private static final int MAX_ANCESTOR_DEPTH = 16;

    private static final Set<Integer> TOUCHED_FROZEN_UIDS = ConcurrentHashMap.newKeySet();
    private static final Object SEED_LOCK = new Object();
    private static volatile boolean seededFromCgroups;

    private FrozenChildReaper() {}

    static boolean isAppUid(int uid) {
        return uid >= 0 && (uid % PER_USER_RANGE) >= Process.FIRST_APPLICATION_UID;
    }

    static void markUidTouched(int uid) {
        if (isAppUid(uid)) {
            TOUCHED_FROZEN_UIDS.add(uid);
        }
    }

    static void clearForHotReload() {
        TOUCHED_FROZEN_UIDS.clear();
        synchronized (SEED_LOCK) {
            seededFromCgroups = false;
        }
    }

    private static boolean isUidTouched(int uid) {
        ensureTouchedUidsSeeded();
        return TOUCHED_FROZEN_UIDS.contains(uid);
    }

    private static void ensureTouchedUidsSeeded() {
        if (seededFromCgroups) {
            return;
        }
        synchronized (SEED_LOCK) {
            if (seededFromCgroups) {
                return;
            }
            seedUidsFromProcs(FrozenRW.cgroupV2FrozenProcs);
            seedUidsFromProcs(FrozenRW.cgroupV2UnfrozenProcs);
            seededFromCgroups = true;
        }
    }

    private static void seedUidsFromProcs(String procsPath) {
        for (int pid : readCgroupProcs(procsPath)) {
            int[] info = ProcUtils.readUidAndPpid(pid);
            if (info != null && isAppUid(info[0])) {
                TOUCHED_FROZEN_UIDS.add(info[0]);
            }
        }
    }

    static boolean isPidGroupFor(String group, int uid, int pid) {
        return uid >= 0 && pid > 0
                && FrozenRW.isSafeOriginalGroup(group)
                && !FrozenRW.isUnfrozenMembership(group)
                && group.endsWith("/uid_" + uid + "/pid_" + pid);
    }

    static void rescueFrozenChildrenAsync(int uid, int leaderPid, boolean leaderRemoved) {
        if (!isAppUid(uid) || leaderPid <= 0) {
            return;
        }
        if (!isUidTouched(uid) && !FrozenRW.hasRecordedMove(leaderPid)) {
            return;
        }
        Handlers.postCgroup(() -> {
            try {
                int rescued = rescueFrozenChildren(
                        uid,
                        leaderPid,
                        leaderRemoved,
                        () -> readCgroupProcs(FrozenRW.cgroupV2FrozenProcs),
                        FrozenChildReaper::snapshotManagedPids,
                        ProcUtils::readUidAndPpid,
                        ProcUtils::readCgroupV2Path,
                        ProcUtils::isProcessDeadOrZombie,
                        RWUtils::readText,
                        path -> Files.isWritable(Paths.get(path)),
                        RWUtils::writeFrozen
                );
                if (rescued > 0) {
                    Log.d("Frozen 模式解冻滞留子进程 uid=" + uid + " leaderPid=" + leaderPid
                            + " (" + rescued + "个进程)");
                }
            } catch (Throwable e) {
                Log.w("Frozen 模式解冻滞留子进程异常 uid=" + uid + " leaderPid=" + leaderPid, e);
            }
        });
    }

    static int rescueFrozenChildren(
            int uid,
            int leaderPid,
            boolean leaderRemoved,
            Supplier<Set<Integer>> frozenPidsReader,
            Supplier<Set<Integer>> managedPidsReader,
            IntFunction<int[]> uidPpidReader,
            IntFunction<String> cgroupReader,
            IntPredicate deadOrZombieChecker,
            Function<String, String> textReader,
            Predicate<String> writableChecker,
            FrozenRW.IntWriter writer
    ) {
        if (!isAppUid(uid) || leaderPid <= 0) {
            return 0;
        }

        String leaderCurrentCgroup = leaderRemoved ? null : cgroupReader.apply(leaderPid);
        // 若存活 leader 在异步救援排队期间已被重新冻结，立即中止，避免破坏刚完成的冻结
        if (!leaderRemoved && FrozenRW.isFrozenMembership(leaderCurrentCgroup)) {
            return 0;
        }

        Set<Integer> frozenPids = frozenPidsReader.get();
        if (frozenPids == null || frozenPids.isEmpty()) {
            return 0;
        }
        Set<Integer> managedPids = managedPidsReader.get();
        if (managedPids == null) {
            return 0;
        }
        Map<Integer, int[]> candidates = readUnmanagedCandidates(
                frozenPids, Collections.emptySet(), leaderPid, managedPids, uidPpidReader);
        if (candidates.isEmpty()) {
            return 0;
        }

        boolean includeOrphans = leaderRemoved || deadOrZombieChecker.test(leaderPid);
        List<Integer> matched = selectEscapedChildren(
                uid, leaderPid, includeOrphans, managedPids, candidates,
                p -> candidates.containsKey(p) ? candidates.get(p) : uidPpidReader.apply(p));
        if (matched.isEmpty()) {
            return 0;
        }

        String leaderNativeDir = null;
        if (!leaderRemoved && isPidGroupFor(leaderCurrentCgroup, uid, leaderPid)) {
            String candidateDir = FrozenRW.cgroupV2 + leaderCurrentCgroup;
            if ("0".equals(textReader.apply(candidateDir + "/cgroup.freeze"))
                    && writableChecker.test(candidateDir + "/cgroup.procs")) {
                leaderNativeDir = candidateDir;
            }
        }

        int rescued = 0;
        for (int childPid : matched) {
            int[] info = uidPpidReader.apply(childPid);
            if (info == null || info[0] != uid) {
                continue;
            }
            boolean moved = false;
            if (info[1] != 1 && leaderNativeDir != null) {
                moved = writer.write(leaderNativeDir + "/cgroup.procs", childPid, false);
            }
            if (!moved) {
                moved = writer.write(FrozenRW.cgroupV2UnfrozenProcs, childPid, false);
            }
            if (moved) {
                rescued++;
            }
        }
        return rescued;
    }

    static void restoreProcessGroupBeforeKill(int uid, int pid) {
        if (pid <= 0 || !isAppUid(uid)) {
            return;
        }
        if (!isUidTouched(uid) && !FrozenRW.hasRecordedMove(pid)) {
            return;
        }
        try {
            FrozenRW.FrozenMove recordedMove = FrozenRW.peekFrozenMove(pid);
            Set<Integer> frozenPids = readCgroupProcs(FrozenRW.cgroupV2FrozenProcs);
            Set<Integer> unfrozenPids = readCgroupProcs(FrozenRW.cgroupV2UnfrozenProcs);
            if (frozenPids.isEmpty() && unfrozenPids.isEmpty()) {
                return;
            }

            boolean leaderInCirnoGroup = frozenPids.contains(pid) || unfrozenPids.contains(pid);
            boolean checkChildren = hasOtherCandidates(frozenPids, unfrozenPids, pid);
            Set<Integer> managedPids = checkChildren ? snapshotManagedPids() : null;
            if (managedPids == null && !leaderInCirnoGroup) {
                return;
            }

            List<Integer> pidsToRestore = new ArrayList<>();
            if (leaderInCirnoGroup) {
                int[] leaderInfo = ProcUtils.readUidAndPpid(pid);
                if (leaderInfo != null && leaderInfo[0] == uid) {
                    pidsToRestore.add(pid);
                }
            }

            if (managedPids != null) {
                Map<Integer, int[]> candidates = readUnmanagedCandidates(
                        frozenPids, unfrozenPids, pid, managedPids, ProcUtils::readUidAndPpid);
                if (!candidates.isEmpty()) {
                    boolean leaderDeadOrZombie = !leaderInCirnoGroup && ProcUtils.isProcessDeadOrZombie(pid);
                    List<Integer> escaped = selectEscapedChildren(
                            uid, pid, leaderDeadOrZombie, managedPids, candidates,
                            p -> candidates.containsKey(p) ? candidates.get(p) : ProcUtils.readUidAndPpid(p));
                    pidsToRestore.addAll(escaped);
                }
            }

            if (pidsToRestore.isEmpty()) {
                return;
            }

            boolean[] created = new boolean[1];
            String targetDir = resolveOrCreatePidGroupDir(uid, pid, recordedMove, created);
            if (targetDir != null) {
                if ("1".equals(RWUtils.readText(targetDir + "/cgroup.freeze"))) {
                    RWUtils.writeFrozen(targetDir + "/cgroup.freeze", 0, false);
                }
                int restored = 0;
                String targetProcs = targetDir + "/cgroup.procs";
                for (int targetPid : pidsToRestore) {
                    int[] verify = ProcUtils.readUidAndPpid(targetPid);
                    if (verify == null || verify[0] != uid) {
                        continue;
                    }
                    if (RWUtils.writeFrozen(targetProcs, targetPid, false)) {
                        restored++;
                        if (targetPid == pid && recordedMove != null) {
                            FrozenRW.forgetFrozenMove(pid, recordedMove);
                        }
                    }
                }
                if (restored == 0 && created[0]) {
                    try {
                        Files.deleteIfExists(Paths.get(targetDir));
                    } catch (IOException | SecurityException ignored) {
                    }
                } else if (restored > 0) {
                    Log.d("Frozen 模式 killProcessGroup 归位进程组 uid=" + uid + " pid=" + pid
                            + " -> " + targetDir + " (" + restored + "个进程)");
                }
                return;
            }

            int evicted = 0;
            for (int targetPid : pidsToRestore) {
                if (!frozenPids.contains(targetPid)) {
                    continue;
                }
                int[] verify = ProcUtils.readUidAndPpid(targetPid);
                if (verify != null && verify[0] == uid
                        && RWUtils.writeFrozen(FrozenRW.cgroupV2UnfrozenProcs, targetPid, false)) {
                    evicted++;
                    if (targetPid == pid && recordedMove != null) {
                        FrozenRW.forgetFrozenMove(pid, recordedMove);
                    }
                }
            }
            if (evicted > 0) {
                Log.w("Frozen 模式 killProcessGroup 原组不可用，已移出 /frozen uid=" + uid + " pid=" + pid
                        + " (" + evicted + "个进程)");
            }
        } catch (Throwable e) {
            Log.w("Frozen 模式 killProcessGroup 归位异常 uid=" + uid + " pid=" + pid, e);
        }
    }

    static boolean hasOtherCandidates(Set<Integer> firstSet, Set<Integer> secondSet, int leaderPid) {
        return containsOtherPositivePid(firstSet, leaderPid)
                || containsOtherPositivePid(secondSet, leaderPid);
    }

    private static boolean containsOtherPositivePid(Set<Integer> pids, int leaderPid) {
        if (pids == null || pids.isEmpty()) {
            return false;
        }
        for (int candidate : pids) {
            if (candidate > 0 && candidate != leaderPid) {
                return true;
            }
        }
        return false;
    }

    static List<Integer> selectEscapedChildren(
            int targetUid,
            int deadPid,
            boolean includeOrphans,
            Set<Integer> managedPids,
            Map<Integer, int[]> candidateUidPpid
    ) {
        return selectEscapedChildren(targetUid, deadPid, includeOrphans, managedPids, candidateUidPpid, candidateUidPpid::get);
    }

    static List<Integer> selectEscapedChildren(
            int targetUid,
            int deadPid,
            boolean includeOrphans,
            Set<Integer> managedPids,
            Map<Integer, int[]> candidateUidPpid,
            IntFunction<int[]> parentLookup
    ) {
        if (deadPid <= 0 || managedPids == null || candidateUidPpid == null || candidateUidPpid.isEmpty()) {
            return Collections.emptyList();
        }
        List<Integer> selected = new ArrayList<>();
        for (Map.Entry<Integer, int[]> entry : candidateUidPpid.entrySet()) {
            int cPid = entry.getKey();
            int[] uidPpid = entry.getValue();
            if (cPid <= 0 || cPid == deadPid || managedPids.contains(cPid)) {
                continue;
            }
            if (uidPpid == null || uidPpid.length < 2 || uidPpid[0] != targetUid) {
                continue;
            }
            if (belongsToDeadProcessOrOrphan(targetUid, deadPid, includeOrphans, managedPids, cPid, uidPpid[1], parentLookup)) {
                selected.add(cPid);
            }
        }
        return selected;
    }

    private static boolean belongsToDeadProcessOrOrphan(
            int targetUid,
            int deadPid,
            boolean includeOrphans,
            Set<Integer> managedPids,
            int childPid,
            int initialPpid,
            IntFunction<int[]> parentLookup
    ) {
        int cur = initialPpid;
        Set<Integer> visited = new HashSet<>();
        visited.add(childPid);
        for (int depth = 0; depth < MAX_ANCESTOR_DEPTH; depth++) {
            if (cur == deadPid) {
                return true;
            }
            if (cur == 1) {
                return includeOrphans;
            }
            if (cur <= 0 || managedPids.contains(cur) || !visited.add(cur)) {
                return false;
            }
            int[] parentInfo = parentLookup.apply(cur);
            if (parentInfo == null || parentInfo.length < 2 || parentInfo[0] != targetUid) {
                return false;
            }
            cur = parentInfo[1];
        }
        return false;
    }

    private static Set<Integer> readCgroupProcs(String procsPath) {
        String text = RWUtils.readText(procsPath);
        if (text == null || text.isEmpty()) {
            return Collections.emptySet();
        }
        Set<Integer> pids = new HashSet<>();
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                int pid = Integer.parseInt(trimmed);
                if (pid > 0) {
                    pids.add(pid);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return pids;
    }

    private static Set<Integer> snapshotManagedPids() {
        try {
            Object mPidsSelfLocked = ActivityManagerService.getPidsSelfLocked();
            if (mPidsSelfLocked == null) {
                return null;
            }
            Set<Integer> managedPids = new HashSet<>();
            synchronized (mPidsSelfLocked) {
                int size = ActivityManagerService.getPidMapSizeLocked(mPidsSelfLocked);
                for (int i = 0; i < size; i++) {
                    Object record = CakeReflection.callMethod(mPidsSelfLocked, "valueAt", i);
                    if (record == null) {
                        continue;
                    }
                    int pid = CakeReflection.getIntField(record, "mPid");
                    if (pid > 0) {
                        managedPids.add(pid);
                    }
                }
            }
            return managedPids;
        } catch (Throwable e) {
            Log.w("Frozen 模式快照 AMS.mPidsSelfLocked 失败", e);
            return null;
        }
    }

    private static Map<Integer, int[]> readUnmanagedCandidates(
            Set<Integer> firstSet,
            Set<Integer> secondSet,
            int leaderPid,
            Set<Integer> managedPids,
            IntFunction<int[]> uidPpidReader
    ) {
        Map<Integer, int[]> candidates = new HashMap<>();
        collectUnmanagedCandidates(firstSet, leaderPid, managedPids, uidPpidReader, candidates);
        collectUnmanagedCandidates(secondSet, leaderPid, managedPids, uidPpidReader, candidates);
        return candidates;
    }

    private static void collectUnmanagedCandidates(
            Set<Integer> pids,
            int leaderPid,
            Set<Integer> managedPids,
            IntFunction<int[]> uidPpidReader,
            Map<Integer, int[]> out
    ) {
        for (int cPid : pids) {
            if (cPid <= 0 || cPid == leaderPid || managedPids.contains(cPid) || out.containsKey(cPid)) {
                continue;
            }
            int[] info = uidPpidReader.apply(cPid);
            if (info != null) {
                out.put(cPid, info);
            }
        }
    }

    private static String resolveOrCreatePidGroupDir(
            int uid,
            int pid,
            FrozenRW.FrozenMove recordedMove,
            boolean[] createdOut
    ) {
        String recordedGroup = recordedMove == null ? null : recordedMove.originalGroup();
        boolean validRecordedPidGroup = isPidGroupFor(recordedGroup, uid, pid);
        if (validRecordedPidGroup) {
            Path recordedPath = Paths.get(FrozenRW.cgroupV2 + recordedGroup);
            if (Files.isDirectory(recordedPath) && Files.isWritable(recordedPath.resolve("cgroup.procs"))) {
                return recordedPath.toString();
            }
        }

        for (String dir : FrozenRW.cgroupV2PidDirs(uid, pid)) {
            Path path = Paths.get(dir);
            if (Files.isDirectory(path) && Files.isWritable(path.resolve("cgroup.procs"))) {
                return dir;
            }
        }

        List<String> parentCandidates = new ArrayList<>(4);
        if (validRecordedPidGroup) {
            Path parent = Paths.get(FrozenRW.cgroupV2 + recordedGroup).getParent();
            if (parent != null) {
                parentCandidates.add(parent.toString());
            }
        }
        for (String uidDir : FrozenRW.cgroupV2UidDirs(uid)) {
            if (!parentCandidates.contains(uidDir)) {
                parentCandidates.add(uidDir);
            }
        }

        for (String uidDir : parentCandidates) {
            Path parent = Paths.get(uidDir);
            if (!Files.isDirectory(parent)) {
                continue;
            }
            Path pidDir = parent.resolve("pid_" + pid);
            boolean newlyCreated = false;
            try {
                Files.createDirectory(pidDir);
                newlyCreated = true;
            } catch (FileAlreadyExistsException ignored) {
            } catch (IOException | SecurityException ignored) {
                continue;
            }
            if (Files.isWritable(pidDir.resolve("cgroup.procs"))) {
                createdOut[0] = newlyCreated;
                return pidDir.toString();
            }
            if (newlyCreated) {
                try {
                    Files.deleteIfExists(pidDir);
                } catch (IOException | SecurityException ignored) {
                }
            }
        }
        return null;
    }
}
