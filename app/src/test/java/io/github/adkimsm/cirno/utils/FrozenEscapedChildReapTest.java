package io.github.adkimsm.cirno.utils;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class FrozenEscapedChildReapTest {
    @Test
    public void isAppUidAcceptsPrimaryAndSecondaryUserAppsOnly() {
        assertFalse(FrozenChildReaper.isAppUid(-1));
        assertFalse(FrozenChildReaper.isAppUid(0));
        assertFalse(FrozenChildReaper.isAppUid(1000));
        assertFalse(FrozenChildReaper.isAppUid(9999));
        assertFalse(FrozenChildReaper.isAppUid(100_000));
        assertFalse(FrozenChildReaper.isAppUid(999 * 100_000 + 1000));

        assertTrue(FrozenChildReaper.isAppUid(10_000));
        assertTrue(FrozenChildReaper.isAppUid(10_390));
        assertTrue(FrozenChildReaper.isAppUid(10_402));
        assertTrue(FrozenChildReaper.isAppUid(999 * 100_000 + 10_390));
    }

    @Test
    public void cgroupV2UidDirsPreferAppsForUserAppsAndSystemForSystemUids() {
        assertEquals(
                List.of(
                        "/sys/fs/cgroup/apps/uid_10335",
                        "/sys/fs/cgroup/system/uid_10335",
                        "/sys/fs/cgroup/uid_10335"
                ),
                FrozenRW.cgroupV2UidDirs(10_335)
        );
        assertEquals(
                List.of(
                        "/sys/fs/cgroup/system/uid_1000",
                        "/sys/fs/cgroup/apps/uid_1000",
                        "/sys/fs/cgroup/uid_1000"
                ),
                FrozenRW.cgroupV2UidDirs(1000)
        );
    }

    @Test
    public void isPidGroupForValidatesExactUidPidSuffixAndSafety() {
        assertTrue(FrozenChildReaper.isPidGroupFor("/apps/uid_10335/pid_1569", 10_335, 1569));
        assertTrue(FrozenChildReaper.isPidGroupFor("/uid_10335/pid_1569", 10_335, 1569));
        assertTrue(FrozenChildReaper.isPidGroupFor("/system/uid_10335/pid_1569", 10_335, 1569));

        // Reject parent uid directory, cross-UID, wrong PID, frozen/unfrozen, and traversal paths
        assertFalse(FrozenChildReaper.isPidGroupFor("/apps/uid_10335", 10_335, 1569));
        assertFalse(FrozenChildReaper.isPidGroupFor("/apps/uid_10999/pid_1569", 10_335, 1569));
        assertFalse(FrozenChildReaper.isPidGroupFor("/apps/uid_10335/pid_9999", 10_335, 1569));
        assertFalse(FrozenChildReaper.isPidGroupFor("/frozen/uid_10335/pid_1569", 10_335, 1569));
        assertFalse(FrozenChildReaper.isPidGroupFor("/unfrozen/uid_10335/pid_1569", 10_335, 1569));
        assertFalse(FrozenChildReaper.isPidGroupFor("/apps/../uid_10335/pid_1569", 10_335, 1569));
        assertFalse(FrozenChildReaper.isPidGroupFor(null, 10_335, 1569));
    }

    @Test
    public void selectEscapedChildrenWithAliveLeaderMatchesDescendantsAndProtectsSiblings() {
        int targetUid = 10_405;
        int deadMainPid = 1063;
        int siblingHeraPid = 11030;
        int siblingPushPid = 11290;

        Set<Integer> managedPids = Set.of(deadMainPid, siblingHeraPid, siblingPushPid);

        Map<Integer, int[]> candidates = new HashMap<>();
        candidates.put(2001, new int[]{targetUid, deadMainPid});      // direct child of deadMainPid -> match
        candidates.put(2002, new int[]{targetUid, 2001});             // grandchild of deadMainPid -> match
        candidates.put(2003, new int[]{targetUid, siblingHeraPid});   // child of managed sibling -> protect
        candidates.put(2004, new int[]{targetUid, 2003});             // grandchild of managed sibling -> protect
        candidates.put(2005, new int[]{targetUid, 1});                // orphan while leader still alive -> skip
        candidates.put(2006, new int[]{10_999, deadMainPid});         // cross-UID -> skip
        candidates.put(siblingPushPid, new int[]{targetUid, 1});      // managed sibling itself -> protect

        List<Integer> selected = FrozenChildReaper.selectEscapedChildren(
                targetUid, deadMainPid, false, managedPids, candidates);

        assertEquals(Set.of(2001, 2002), new HashSet<>(selected));
    }

    @Test
    public void selectEscapedChildrenIncludesReparentedOrphansWhenRequested() {
        int targetUid = 10_402;
        int deadMainPid = 9599;
        int siblingPid = 11030;

        Set<Integer> managedPids = Set.of(siblingPid);

        Map<Integer, int[]> candidates = new HashMap<>();
        candidates.put(27140, new int[]{targetUid, 1});          // TIM beacon-thread-1 orphan -> match
        candidates.put(27141, new int[]{targetUid, 27140});      // child of orphan -> match
        candidates.put(27142, new int[]{targetUid, siblingPid}); // child of managed sibling -> protect
        candidates.put(27143, new int[]{10_500, 1});             // other UID orphan -> skip

        List<Integer> selected = FrozenChildReaper.selectEscapedChildren(
                targetUid, deadMainPid, true, managedPids, candidates);

        assertEquals(Set.of(27140, 27141), new HashSet<>(selected));
    }

    @Test
    public void selectEscapedChildrenGuardsAgainstCyclesAndDeepChains() {
        int targetUid = 10_390;
        int deadMainPid = 500;
        Set<Integer> managedPids = Set.of();

        Map<Integer, int[]> candidates = new HashMap<>();
        candidates.put(3001, new int[]{targetUid, 3002});
        candidates.put(3002, new int[]{targetUid, 3001});
        int prev = deadMainPid;
        for (int pid = 4000; pid < 4020; pid++) {
            candidates.put(pid, new int[]{targetUid, prev});
            prev = pid;
        }

        List<Integer> selected = FrozenChildReaper.selectEscapedChildren(
                targetUid, deadMainPid, false, managedPids, candidates);

        assertFalse(selected.contains(3001));
        assertFalse(selected.contains(3002));
        assertTrue(selected.contains(4000));
        assertTrue(selected.contains(4015));
        assertFalse(selected.contains(4016));
        assertFalse(selected.contains(4019));
    }

    @Test
    public void rescueFrozenChildrenAbortsWhenAliveLeaderWasRefrozen() {
        int uid = 10_402;
        int leaderPid = 1000;
        List<String> writes = new ArrayList<>();

        int rescued = FrozenChildReaper.rescueFrozenChildren(
                uid,
                leaderPid,
                false,
                () -> Set.of(leaderPid, 2001, 27140),
                () -> Set.of(leaderPid),
                pid -> pid == 2001 ? new int[]{uid, leaderPid} : new int[]{uid, 1},
                pid -> "/frozen", // leader already re-frozen before async rescue ran
                pid -> false,
                path -> "0",
                path -> true,
                (path, value, log) -> {
                    writes.add(path + "=" + value);
                    return true;
                }
        );

        assertEquals(0, rescued);
        assertTrue(writes.isEmpty());
    }

    @Test
    public void rescueFrozenChildrenMovesDirectChildToLeaderGroupWithoutUnfreezingOrphansForAliveLeader() {
        int uid = 10_402;
        int leaderPid = 1000;
        int directChild = 2001;
        int frozenSiblingOrphan = 27140;
        List<String> writes = new ArrayList<>();

        int rescued = FrozenChildReaper.rescueFrozenChildren(
                uid,
                leaderPid,
                false,
                () -> Set.of(directChild, frozenSiblingOrphan),
                () -> Set.of(leaderPid),
                pid -> pid == directChild ? new int[]{uid, leaderPid} : new int[]{uid, 1},
                pid -> "/apps/uid_10402/pid_1000",
                pid -> false,
                path -> "/sys/fs/cgroup/apps/uid_10402/pid_1000/cgroup.freeze".equals(path) ? "0" : null,
                path -> "/sys/fs/cgroup/apps/uid_10402/pid_1000/cgroup.procs".equals(path),
                (path, value, log) -> {
                    writes.add(path + "=" + value);
                    return true;
                }
        );

        assertEquals(1, rescued);
        assertEquals(List.of("/sys/fs/cgroup/apps/uid_10402/pid_1000/cgroup.procs=" + directChild), writes);
    }

    @Test
    public void rescueFrozenChildrenUnfreezesOrphansWhenLeaderRemoved() {
        int uid = 10_402;
        int deadLeaderPid = 1000;
        int directChild = 2001;
        int orphan = 27140;
        List<String> writes = new ArrayList<>();

        int rescued = FrozenChildReaper.rescueFrozenChildren(
                uid,
                deadLeaderPid,
                true,
                () -> Set.of(directChild, orphan),
                Set::of,
                pid -> pid == directChild ? new int[]{uid, deadLeaderPid} : new int[]{uid, 1},
                pid -> null,
                pid -> true,
                path -> "0",
                path -> false,
                (path, value, log) -> {
                    writes.add(path + "=" + value);
                    return true;
                }
        );

        assertEquals(2, rescued);
        assertEquals(
                Set.of(
                        FrozenRW.cgroupV2UnfrozenProcs + "=" + directChild,
                        FrozenRW.cgroupV2UnfrozenProcs + "=" + orphan
                ),
                new HashSet<>(writes)
        );
    }

    @Test
    public void parseStatStateHandlesSpacesAndParenthesesInComm() {
        assertEquals('S', ProcUtils.parseStatState("27140 (beacon-thread-1) S 1 2 3"));
        assertEquals('Z', ProcUtils.parseStatState("9599 (my (weird) app) Z 1 2 3"));
        assertEquals('X', ProcUtils.parseStatState("1063 (xhs)  X 1 2"));
        assertEquals('R', ProcUtils.parseStatState("1569 (AlipayGphone:pu) R 900 900"));
        assertEquals('\0', ProcUtils.parseStatState(null));
        assertEquals('\0', ProcUtils.parseStatState(""));
        assertEquals('\0', ProcUtils.parseStatState("123 (broken"));
        assertEquals('\0', ProcUtils.parseStatState("123 (no-state)   "));
    }

    @Test
    public void parseStatusUidAndPpidExtractsRealUidAndPpid() {
        String status = "Name:\tbeacon-thread-1\n"
                + "Umask:\t0077\n"
                + "State:\tS (sleeping)\n"
                + "Tgid:\t27140\n"
                + "Pid:\t27140\n"
                + "PPid:\t1\n"
                + "TracerPid:\t0\n"
                + "Uid:\t10402\t10402\t10402\t10402\n"
                + "Gid:\t10402\t10402\t10402\t10402\n";
        assertArrayEquals(new int[]{10402, 1}, ProcUtils.parseStatusUidAndPpid(status));
        assertNull(ProcUtils.parseStatusUidAndPpid("Name:\tbroken\nPPid:\t1\n"));
        assertNull(ProcUtils.parseStatusUidAndPpid("Name:\tbroken\nUid:\t10402\n"));
        assertNull(ProcUtils.parseStatusUidAndPpid("Uid:\tNaN\nPPid:\t1\n"));
        assertNull(ProcUtils.parseStatusUidAndPpid(null));
    }

    @Test
    public void hasOtherCandidatesDetectsNonLeaderPositivePidsOnly() {
        assertFalse(FrozenChildReaper.hasOtherCandidates(Set.of(), Set.of(), 1000));
        assertFalse(FrozenChildReaper.hasOtherCandidates(Set.of(1000), Set.of(), 1000));
        assertFalse(FrozenChildReaper.hasOtherCandidates(Set.of(), Set.of(1000), 1000));
        assertFalse(FrozenChildReaper.hasOtherCandidates(Set.of(1000), Set.of(1000), 1000));
        assertFalse(FrozenChildReaper.hasOtherCandidates(Set.of(0, -1), Set.of(1000), 1000));
        assertTrue(FrozenChildReaper.hasOtherCandidates(Set.of(1000, 2001), Set.of(), 1000));
        assertTrue(FrozenChildReaper.hasOtherCandidates(Set.of(), Set.of(2001), 1000));
    }
}
