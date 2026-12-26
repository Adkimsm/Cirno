package io.github.adkimsm.cirno.utils;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class FrozenRWTest {
    @Test
    public void uidCandidatesPreferAppsForUserAppsAndSystemForSystemUids() {
        assertEquals(
                List.of(
                        "/sys/fs/cgroup/apps/uid_10123/pid_4567/cgroup.freeze",
                        "/sys/fs/cgroup/system/uid_10123/pid_4567/cgroup.freeze",
                        "/sys/fs/cgroup/uid_10123/pid_4567/cgroup.freeze"
                ),
                FrozenRW.cgroupV2PidFreezePaths(10123, 4567)
        );
        assertEquals(
                List.of(
                        "/sys/fs/cgroup/system/uid_1000/pid_2345/cgroup.freeze",
                        "/sys/fs/cgroup/apps/uid_1000/pid_2345/cgroup.freeze",
                        "/sys/fs/cgroup/uid_1000/pid_2345/cgroup.freeze"
                ),
                FrozenRW.cgroupV2PidFreezePaths(1000, 2345)
        );
    }

    @Test
    public void uidFreezeRecordsMatchedPathAndRejectsRecycledPid() {
        String targetPath = "/sys/fs/cgroup/apps/uid_10123/pid_4567/cgroup.freeze";
        List<String> writes = new ArrayList<>();

        FrozenRW.FreezeResult ok = FrozenRW.freezeUid(
                10123,
                4567,
                100L,
                false,
                pid -> 100L,
                targetPath::equals,
                (path, value, log) -> {
                    writes.add(path + "=" + value);
                    return true;
                }
        );
        assertTrue(ok.succeeded());
        assertEquals(FrozenRW.Mode.UID, ok.mode());
        assertEquals(targetPath, ok.path());
        assertEquals(List.of(targetPath + "=1"), writes);

        writes.clear();
        FrozenRW.FreezeResult recycled = FrozenRW.freezeUid(
                10123,
                4567,
                100L,
                false,
                pid -> 200L,
                targetPath::equals,
                (path, value, log) -> {
                    writes.add(path + "=" + value);
                    return true;
                }
        );
        assertFalse(recycled.succeeded());
        assertTrue(writes.isEmpty());
    }

    @Test
    public void uidThawSkipsAlreadyZeroAndSerializesConcurrentWrites() throws Exception {
        String path = "/sys/fs/cgroup/apps/uid_10123/pid_4567/cgroup.freeze";
        AtomicReference<String> knob = new AtomicReference<>("1");
        AtomicInteger writeCount = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> task = () -> {
                ready.countDown();
                start.await();
                return FrozenRW.writeV2Thaw(path, false, ignored -> knob.get(), (p, value, log) -> {
                    writeCount.incrementAndGet();
                    knob.set(Integer.toString(value));
                    return true;
                });
            };
            Future<Boolean> first = pool.submit(task);
            Future<Boolean> second = pool.submit(task);
            ready.await();
            start.countDown();
            assertTrue(first.get());
            assertTrue(second.get());
            assertEquals(1, writeCount.get());
            assertEquals("0", knob.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void uidThawSkipsWriteWhenPidRecycled() {
        String path = "/sys/fs/cgroup/apps/uid_10123/pid_4567/cgroup.freeze";
        AtomicInteger writes = new AtomicInteger();
        boolean result = FrozenRW.thawUid(
                10123,
                4567,
                100L,
                path,
                false,
                pid -> true,
                pid -> 999L,
                path::equals,
                ignored -> "1",
                (p, value, log) -> {
                    writes.incrementAndGet();
                    return true;
                }
        );
        assertTrue(result);
        assertEquals(0, writes.get());
    }

    @Test
    public void membershipFreezeRepairsFrozenKnobRecordsOriginalGroupAndVerifiesLanding() {
        ConcurrentHashMap<Integer, FrozenRW.FrozenMove> moves = new ConcurrentHashMap<>();
        AtomicReference<String> frozenKnob = new AtomicReference<>("0");
        AtomicReference<String> procCgroup = new AtomicReference<>("/apps/uid_10123/pid_4567");

        FrozenRW.FreezeResult result = FrozenRW.freezeMembership(
                4567,
                555L,
                false,
                moves,
                pid -> true,
                pid -> 555L,
                pid -> procCgroup.get(),
                path -> FrozenRW.cgroupV2FrozenKnob.equals(path) ? frozenKnob.get() : null,
                (path, value, log) -> {
                    if (FrozenRW.cgroupV2FrozenKnob.equals(path)) {
                        frozenKnob.set(Integer.toString(value));
                        return true;
                    }
                    if (FrozenRW.cgroupV2FrozenProcs.equals(path) && value == 4567) {
                        procCgroup.set("/frozen");
                        return true;
                    }
                    return false;
                }
        );

        assertTrue(result.succeeded());
        assertEquals(FrozenRW.Mode.FROZEN, result.mode());
        assertEquals(FrozenRW.cgroupV2FrozenProcs, result.path());
        assertEquals("1", frozenKnob.get());
        assertEquals(new FrozenRW.FrozenMove(555L, "/apps/uid_10123/pid_4567"), moves.get(4567));
    }

    @Test
    public void membershipFreezeFailsAndCleansMoveWhenLandingNotConfirmed() {
        ConcurrentHashMap<Integer, FrozenRW.FrozenMove> moves = new ConcurrentHashMap<>();
        FrozenRW.FreezeResult result = FrozenRW.freezeMembership(
                4567,
                555L,
                false,
                moves,
                pid -> true,
                pid -> 555L,
                pid -> "/apps/uid_10123/pid_4567",
                path -> FrozenRW.cgroupV2FrozenKnob.equals(path) ? "1" : null,
                (path, value, log) -> true
        );

        assertFalse(result.succeeded());
        assertNull(moves.get(4567));
    }

    @Test
    public void membershipThawRestoresOriginalGroupFirst() {
        ConcurrentHashMap<Integer, FrozenRW.FrozenMove> moves = new ConcurrentHashMap<>();
        moves.put(4567, new FrozenRW.FrozenMove(555L, "/apps/uid_10123/pid_4567"));
        AtomicReference<String> procCgroup = new AtomicReference<>("/frozen");
        List<String> writtenPaths = new ArrayList<>();

        boolean ok = FrozenRW.thawMembership(
                10123,
                4567,
                555L,
                false,
                moves,
                pid -> true,
                pid -> 555L,
                pid -> procCgroup.get(),
                path -> "/sys/fs/cgroup/apps/uid_10123/pid_4567/cgroup.freeze".equals(path) ? "0" : null,
                (path, value, log) -> {
                    writtenPaths.add(path);
                    if ("/sys/fs/cgroup/apps/uid_10123/pid_4567/cgroup.procs".equals(path)) {
                        procCgroup.set("/apps/uid_10123/pid_4567");
                        return true;
                    }
                    return false;
                }
        );

        assertTrue(ok);
        assertEquals(List.of("/sys/fs/cgroup/apps/uid_10123/pid_4567/cgroup.procs"), writtenPaths);
        assertNull(moves.get(4567));
    }

    @Test
    public void membershipThawFallsBackAfterHotReloadAndSkipsFrozenDestinations() {
        ConcurrentHashMap<Integer, FrozenRW.FrozenMove> moves = new ConcurrentHashMap<>();
        AtomicReference<String> procCgroup = new AtomicReference<>("/frozen");
        Map<String, String> knobs = new HashMap<>();
        knobs.put("/sys/fs/cgroup/apps/uid_10123/pid_4567/cgroup.freeze", "1");
        knobs.put("/sys/fs/cgroup/unfrozen/cgroup.freeze", "0");
        List<String> writtenPaths = new ArrayList<>();

        boolean ok = FrozenRW.thawMembership(
                10123,
                4567,
                555L,
                false,
                moves,
                pid -> true,
                pid -> 555L,
                pid -> procCgroup.get(),
                knobs::get,
                (path, value, log) -> {
                    writtenPaths.add(path);
                    if (FrozenRW.cgroupV2UnfrozenProcs.equals(path)) {
                        procCgroup.set("/unfrozen");
                        return true;
                    }
                    return false;
                }
        );

        assertTrue(ok);
        assertEquals(List.of(FrozenRW.cgroupV2UnfrozenProcs), writtenPaths);
    }

    @Test
    public void membershipThawRejectsUnsafeOriginalGroupPaths() {
        assertEquals(
                List.of(
                        "/sys/fs/cgroup/apps/uid_10123/pid_4567",
                        "/sys/fs/cgroup/system/uid_10123/pid_4567",
                        "/sys/fs/cgroup/uid_10123/pid_4567",
                        "/sys/fs/cgroup/unfrozen"
                ),
                FrozenRW.v2ThawDestinations(10123, 4567, "/../frozen")
        );
        assertEquals(
                List.of(
                        "/sys/fs/cgroup/apps/uid_10123/pid_4567",
                        "/sys/fs/cgroup/system/uid_10123/pid_4567",
                        "/sys/fs/cgroup/uid_10123/pid_4567",
                        "/sys/fs/cgroup/unfrozen"
                ),
                FrozenRW.v2ThawDestinations(10123, 4567, "/frozen/child")
        );
    }

    @Test
    public void membershipThawNeverWritesToRecycledOrDeadPid() {
        ConcurrentHashMap<Integer, FrozenRW.FrozenMove> moves = new ConcurrentHashMap<>();
        moves.put(4567, new FrozenRW.FrozenMove(555L, "/apps/uid_10123/pid_4567"));
        AtomicInteger writes = new AtomicInteger();

        // PID 已被新进程复用
        boolean recycled = FrozenRW.thawMembership(
                10123,
                4567,
                555L,
                false,
                moves,
                pid -> true,
                pid -> 999L,
                pid -> "/frozen",
                path -> "0",
                (path, value, log) -> {
                    writes.incrementAndGet();
                    return true;
                }
        );
        assertTrue(recycled);
        assertEquals(0, writes.get());
        assertNull(moves.get(4567));

        // 进程已死亡
        moves.put(4567, new FrozenRW.FrozenMove(555L, "/apps/uid_10123/pid_4567"));
        boolean dead = FrozenRW.thawMembership(
                10123,
                4567,
                555L,
                false,
                moves,
                pid -> false,
                pid -> ProcUtils.UNKNOWN_START_TIME,
                pid -> null,
                path -> "0",
                (path, value, log) -> {
                    writes.incrementAndGet();
                    return true;
                }
        );
        assertTrue(dead);
        assertEquals(0, writes.get());
        assertNull(moves.get(4567));
    }

    @Test
    public void observeFrozenDistinguishesFrozenMembershipAndUidKnob() {
        FrozenRW.ObservedFrozen membership = FrozenRW.observeFrozen(
                10123,
                4567,
                pid -> "/frozen",
                path -> FrozenRW.cgroupV2FrozenKnob.equals(path) ? "1" : "0"
        );
        assertTrue(membership.frozen());
        assertEquals(FrozenRW.Mode.FROZEN, membership.mode());
        assertEquals(FrozenRW.cgroupV2FrozenProcs, membership.path());

        String uidPath = "/sys/fs/cgroup/apps/uid_10123/pid_4567/cgroup.freeze";
        FrozenRW.ObservedFrozen uid = FrozenRW.observeFrozen(
                10123,
                4567,
                pid -> "/apps/uid_10123/pid_4567",
                path -> uidPath.equals(path) ? "1" : "0"
        );
        assertTrue(uid.frozen());
        assertEquals(FrozenRW.Mode.UID, uid.mode());
        assertEquals(uidPath, uid.path());

        FrozenRW.ObservedFrozen notFrozen = FrozenRW.observeFrozen(
                10123,
                4567,
                pid -> "/apps/uid_10123/pid_4567",
                path -> "0"
        );
        assertFalse(notFrozen.frozen());
    }
}
