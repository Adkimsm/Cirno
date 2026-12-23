package io.github.adkimsm.cirno.services;

import org.junit.After;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.entity.RecordingEvidenceSnapshot;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class RecordingOwnedQueryTest {
    private static final Object UNSAFE;
    private static final Method ALLOCATE_INSTANCE, OBJECT_FIELD_OFFSET, PUT_OBJECT, PUT_INT;
    static {
        try {
            Class<?> unsafe = Class.forName("sun.misc.Unsafe");
            Field field = unsafe.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            UNSAFE = field.get(null);
            ALLOCATE_INSTANCE = unsafe.getMethod("allocateInstance", Class.class);
            OBJECT_FIELD_OFFSET = unsafe.getMethod("objectFieldOffset", Field.class);
            PUT_OBJECT = unsafe.getMethod("putObject", Object.class, long.class, Object.class);
            PUT_INT = unsafe.getMethod("putInt", Object.class, long.class, int.class);
        } catch (ReflectiveOperationException error) {
            throw new ExceptionInInitializerError(error);
        }
    }

    private static final class Delayed {
        final long delay;
        final Runnable task;
        Delayed(long delay, Runnable task) { this.delay = delay; this.task = task; }
    }

    private static final class Queue extends RecordingEvidence.QueryScheduler {
        final boolean skipOwnedQueries;
        final ArrayDeque<Runnable> workers = new ArrayDeque<>();
        final List<Delayed> audio = new ArrayList<>();
        final List<RecordingIndex.Row> rows = new ArrayList<>();
        final Map<Integer, String[]> packages = new HashMap<>();
        final List<Integer> queriedUids = new ArrayList<>();
        long time;
        int snapshots, packageQueries;
        Runnable duringSnapshot, duringPackageQuery;

        Queue(boolean skipOwnedQueries) { this.skipOwnedQueries = skipOwnedQueries; }

        @Override long now() { return time; }
        @Override boolean postWorker(Runnable task) { return workers.add(task); }
        @Override void cancelWorker(Runnable task) { workers.remove(task); }
        @Override boolean postAudio(Runnable task, long delay) {
            audio.add(new Delayed(delay, task));
            return true;
        }
        @Override void cancelAudio(Runnable task) { audio.removeIf(item -> item.task == task); }
        @Override List<RecordingIndex.Row> snapshot(RecordingAdapter adapter, Object source) {
            snapshots++;
            Runnable callback = duringSnapshot;
            duringSnapshot = null;
            if (callback != null) callback.run();
            return new ArrayList<>(rows);
        }
        @Override String[] getPackagesForUid(int uid) {
            packageQueries++;
            queriedUids.add(uid);
            Runnable callback = duringPackageQuery;
            duringPackageQuery = null;
            if (callback != null) callback.run();
            return packages.get(uid);
        }

        void worker() {
            assertEquals(1, workers.size());
            workers.remove().run();
        }

        void publish() {
            while (true) {
                Delayed ready = null;
                for (Delayed item : audio) {
                    if (item.delay == 0) { ready = item; break; }
                }
                if (ready == null) return;
                audio.remove(ready);
                ready.task.run();
            }
        }
    }

    private static final class ProcessHolder {
        int mPid;
        ProcessHolder(int pid) { mPid = pid; }
    }

    private Queue queue;
    private final Object monitor = new Object();
    private final RecordingEvidence.QueryScheduler original = RecordingEvidence.scheduler;

    private void begin(boolean skipOwnedQueries) {
        queue = new Queue(skipOwnedQueries);
        RecordingEvidence.scheduler = queue;
        RecordingEvidence.start();
        RecordingEvidence.ready(null, queue.skipOwnedQueries);
    }

    @After public void stop() {
        RecordingEvidence.stopForHotReload();
        RecordingEvidence.scheduler = original;
        AppService.clearRecords();
    }

    private static Object allocate(Class<?> type) {
        try {
            return ALLOCATE_INSTANCE.invoke(UNSAFE, type);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static long offset(Class<?> type, String name) {
        try {
            return (long) OBJECT_FIELD_OFFSET.invoke(UNSAFE, type.getDeclaredField(name));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void putObject(Object target, long offset, Object value) {
        try {
            PUT_OBJECT.invoke(UNSAFE, target, offset, value);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void putInt(Object target, long offset, int value) {
        try {
            PUT_INT.invoke(UNSAFE, target, offset, value);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private AppRecord newRecord(String pkg, int uid) throws Exception {
        int userId = uid / 100_000;
        AppRecord record = (AppRecord) allocate(AppRecord.class);
        putObject(record, offset(AppRecord.class, "packageName"), pkg);
        putInt(record, offset(AppRecord.class, "userId"), userId);
        putInt(record, offset(AppRecord.class, "uid"), uid);
        AppState state = new AppState();
        putObject(record, offset(AppRecord.class, "appState"), state);
        putObject(record, offset(AppRecord.class, "processRecords"),
                new CopyOnWriteArrayList<ProcessRecord>());
        putObject(record, offset(AppRecord.class, "recordingEvidenceSnapshot"),
                RecordingEvidenceSnapshot.inactive());
        Field mapField = AppService.class.getDeclaredField("APP_RECORD_MAP");
        mapField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Integer, Map<String, AppRecord>> map =
                (Map<Integer, Map<String, AppRecord>>) mapField.get(null);
        map.computeIfAbsent(userId, ignored -> new ConcurrentHashMap<>()).put(pkg, record);
        return record;
    }

    private ProcessRecord newProcess(AppRecord record, int uid, int pid) throws Exception {
        ProcessRecord process = (ProcessRecord) allocate(ProcessRecord.class);
        putObject(process, offset(ProcessRecord.class, "instance"), new ProcessHolder(pid));
        putInt(process, offset(ProcessRecord.class, "runningUid"), uid);
        putInt(process, offset(ProcessRecord.class, "uid"), uid);
        putInt(process, offset(ProcessRecord.class, "userId"), record.getUserId());
        putObject(process, offset(ProcessRecord.class, "appRecord"), record);
        record.getProcessRecords().add(process);
        return process;
    }

    private RecordingIndex index() throws Exception {
        Field field = RecordingEvidence.class.getDeclaredField("index");
        field.setAccessible(true);
        return (RecordingIndex) field.get(null);
    }

    private static RecordingIndex.Row row(Object identity, int uid) {
        return new RecordingIndex.Row(identity, 1, null, uid, 1, true, false, true);
    }

    private RecordingIndex.Entry seed(RecordingIndex.Row row, RecordingIndex.Owner owner,
            long time) throws Exception {
        assertTrue(index().configuration(row, owner, true, time));
        return index().get(row.identity());
    }

    private void query() {
        RecordingEvidence.monitorAvailable(monitor);
        queue.worker();
        queue.publish();
    }

    @Test public void trustedPidSkipsPackageQueryAndStillRenewsOnce() throws Exception {
        begin(true);
        queue.time = 100;
        AppRecord record = newRecord("app.one", 10001);
        ProcessRecord process = newProcess(record, 10001, 42);
        RecordingIndex.Owner owner =
                new RecordingIndex.Owner(10001, 42, record, record.getAppState(), process);
        Object identity = new Object();
        RecordingIndex.Row row = row(identity, 10001);
        RecordingIndex.Entry entry = seed(row, owner, queue.time);
        record.setRecordingEvidenceSnapshot(new RecordingEvidenceSnapshot(
                record.getAppState(), BackgroundStartRuntime.currentEpoch(), 0, 5_100));
        queue.rows.add(row);

        queue.time = 1_000;
        query();

        assertEquals(1, queue.snapshots);
        assertEquals(0, queue.packageQueries);
        assertSame(owner, entry.owner);
        assertEquals(6_000, entry.deadline());
        assertEquals(6_000, record.getRecordingEvidenceSnapshot().expiresAt());
    }

    @Test public void twoTrustedInstancesOnSameUidSkipPackageQueryTogether() throws Exception {
        begin(true);
        queue.time = 100;
        AppRecord record = newRecord("app.two", 10001);
        ProcessRecord process = newProcess(record, 10001, 42);
        RecordingIndex.Owner owner =
                new RecordingIndex.Owner(10001, 42, record, record.getAppState(), process);
        RecordingIndex.Row first = row(new Object(), 10001);
        RecordingIndex.Row second = row(new Object(), 10001);
        RecordingIndex.Entry firstEntry = seed(first, owner, queue.time);
        RecordingIndex.Entry secondEntry = seed(second, owner, queue.time);
        record.setRecordingEvidenceSnapshot(new RecordingEvidenceSnapshot(
                record.getAppState(), BackgroundStartRuntime.currentEpoch(), 0, 5_100));
        queue.rows.add(first);
        queue.rows.add(second);

        queue.time = 1_000;
        query();

        assertEquals(1, queue.snapshots);
        assertEquals(0, queue.packageQueries);
        assertEquals(6_000, firstEntry.deadline());
        assertEquals(6_000, secondEntry.deadline());
    }

    @Test public void disabledSamsungBranchKeepsPackageQuery() throws Exception {
        begin(false);
        queue.time = 100;
        AppRecord record = newRecord("app.samsung", 10001);
        ProcessRecord process = newProcess(record, 10001, 42);
        RecordingIndex.Owner owner =
                new RecordingIndex.Owner(10001, 42, record, record.getAppState(), process);
        RecordingIndex.Row row = row(new Object(), 10001);
        RecordingIndex.Entry entry = seed(row, owner, queue.time);
        record.setRecordingEvidenceSnapshot(new RecordingEvidenceSnapshot(
                record.getAppState(), BackgroundStartRuntime.currentEpoch(), 0, 5_100));
        queue.rows.add(row);

        queue.time = 1_000;
        query();

        assertEquals(1, queue.snapshots);
        assertEquals(1, queue.packageQueries);
        assertEquals(6_000, entry.deadline());
    }

    @Test public void mixedUnknownRowQueriesUidOnceAndKeepsTrustedOwner() throws Exception {
        begin(true);
        queue.time = 100;
        AppRecord record = newRecord("app.mixed", 10001);
        ProcessRecord process = newProcess(record, 10001, 42);
        RecordingIndex.Owner owner =
                new RecordingIndex.Owner(10001, 42, record, record.getAppState(), process);
        RecordingIndex.Row trusted = row(new Object(), 10001);
        RecordingIndex.Row unknown = row(new Object(), 10001);
        seed(trusted, owner, queue.time);
        record.setRecordingEvidenceSnapshot(new RecordingEvidenceSnapshot(
                record.getAppState(), BackgroundStartRuntime.currentEpoch(), 0, 5_100));
        queue.rows.add(trusted);
        queue.rows.add(unknown);
        queue.packages.put(10001, new String[]{"app.mixed"});

        queue.time = 1_000;
        query();

        assertEquals(1, queue.packageQueries);
        assertEquals(List.of(10001), queue.queriedUids);
        assertSame(owner, index().get(trusted.identity()).owner);
        RecordingIndex.Owner unknownOwner = index().get(unknown.identity()).owner;
        assertNotNull(unknownOwner);
        assertEquals(-1, unknownOwner.pid());
        assertEquals(6_000, index().get(trusted.identity()).deadline());
    }

    @Test public void uidOnlyOwnerStillQueriesPackages() throws Exception {
        begin(true);
        queue.time = 100;
        AppRecord record = newRecord("app.uidonly", 10001);
        newProcess(record, 10001, 42);
        RecordingIndex.Owner uidOnly =
                new RecordingIndex.Owner(10001, -1, record, record.getAppState(), null);
        RecordingIndex.Row row = row(new Object(), 10001);
        RecordingIndex.Entry entry = seed(row, uidOnly, queue.time);
        record.setRecordingEvidenceSnapshot(new RecordingEvidenceSnapshot(
                record.getAppState(), BackgroundStartRuntime.currentEpoch(), 0, 5_100));
        queue.rows.add(row);
        queue.packages.put(10001, new String[]{"app.uidonly"});

        queue.time = 1_000;
        query();

        assertEquals(1, queue.packageQueries);
        assertSame(uidOnly, entry.owner);
        assertEquals(6_000, entry.deadline());
    }

    @Test public void staleOwnerQueriesPackagesAndCannotRenew() throws Exception {
        begin(true);
        queue.time = 1_000;
        AppRecord record = newRecord("app.stale", 10001);
        ProcessRecord process = newProcess(record, 10001, 42);
        RecordingIndex.Owner owner =
                new RecordingIndex.Owner(10001, 42, record, record.getAppState(), process);
        RecordingIndex.Row row = row(new Object(), 10001);
        RecordingIndex.Entry entry = seed(row, owner, queue.time);
        record.getProcessRecords().remove(process);
        queue.rows.add(row);
        queue.packages.put(10001, new String[]{"app.stale"});

        query();

        assertEquals(1, queue.packageQueries);
        assertEquals(0, entry.deadline());
        assertEquals(0, record.getRecordingEvidenceSnapshot().expiresAt());
    }

    @Test public void uidReplacementQueriesPackagesAndDropsOldEntry() throws Exception {
        begin(true);
        queue.time = 1_000;
        AppRecord record = newRecord("app.uidchange", 10001);
        ProcessRecord process = newProcess(record, 10001, 42);
        RecordingIndex.Owner owner =
                new RecordingIndex.Owner(10001, 42, record, record.getAppState(), process);
        Object identity = new Object();
        RecordingIndex.Row oldRow = row(identity, 10001);
        seed(oldRow, owner, queue.time);
        RecordingIndex.Row changed = row(identity, 20001);
        queue.rows.add(changed);

        query();

        assertEquals(1, queue.packageQueries);
        assertEquals(List.of(20001), queue.queriedUids);
        RecordingIndex.Entry entry = index().get(identity);
        assertNotNull(entry);
        assertEquals(20001, entry.uid);
        assertNull(entry.owner);
    }

    @Test public void deadIdentityAndUnknownUidUseConservativeQueryPath() throws Exception {
        begin(true);
        queue.time = 1_000;
        AppRecord record = newRecord("app.dead", 10001);
        ProcessRecord process = newProcess(record, 10001, 42);
        RecordingIndex.Owner owner =
                new RecordingIndex.Owner(10001, 42, record, record.getAppState(), process);
        RecordingIndex.Row deadRow = row(new Object(), 10001);
        RecordingIndex.Entry deadEntry = seed(deadRow, owner, queue.time);
        index().expire(deadRow.identity());
        deadSet().add(deadRow.identity());
        queue.rows.add(deadRow);

        query();

        assertEquals(1, queue.packageQueries);
        assertEquals(0, deadEntry.deadline());
    }

    @Test public void unknownStateForcesOriginalQueryPath() throws Exception {
        begin(true);
        queue.time = 100;
        AppRecord record = newRecord("app.unknown", 10001);
        ProcessRecord process = newProcess(record, 10001, 42);
        RecordingIndex.Owner owner =
                new RecordingIndex.Owner(10001, 42, record, record.getAppState(), process);
        RecordingIndex.Row row = row(new Object(), 10001);
        RecordingIndex.Entry entry = seed(row, owner, queue.time);
        record.setRecordingEvidenceSnapshot(new RecordingEvidenceSnapshot(
                record.getAppState(), BackgroundStartRuntime.currentEpoch(), 0, 5_100));
        unknownUids().add(10001);
        queue.rows.add(row);

        queue.time = 1_000;
        query();

        assertEquals(1, queue.packageQueries);
        assertEquals(6_000, entry.deadline());
    }

    @Test public void globalUnknownForcesOriginalQueryPath() throws Exception {
        begin(true);
        queue.time = 100;
        AppRecord record = newRecord("app.global", 10001);
        ProcessRecord process = newProcess(record, 10001, 42);
        RecordingIndex.Owner owner =
                new RecordingIndex.Owner(10001, 42, record, record.getAppState(), process);
        RecordingIndex.Row row = row(new Object(), 10001);
        RecordingIndex.Entry entry = seed(row, owner, queue.time);
        record.setRecordingEvidenceSnapshot(new RecordingEvidenceSnapshot(
                record.getAppState(), BackgroundStartRuntime.currentEpoch(), 0, 5_100));
        allUnknown(true);
        queue.rows.add(row);

        queue.time = 1_000;
        query();

        assertEquals(1, queue.packageQueries);
        assertEquals(6_000, entry.deadline());
    }

    @Test public void entryWithoutValidOwnerStillQueriesPackages() throws Exception {
        begin(true);
        queue.time = 100;
        RecordingIndex.Row row = row(new Object(), 10001);
        RecordingIndex.Entry entry = seed(row, null, queue.time);
        queue.rows.add(row);

        queue.time = 1_000;
        query();

        assertEquals(1, queue.packageQueries);
        assertNull(entry.owner);
    }

    @Test public void revisionChangeDuringPackageQueryRejectsOldResult() throws Exception {
        begin(true);
        queue.time = 1_000;
        RecordingIndex.Row row = row(new Object(), 10001);
        queue.rows.add(row);
        queue.duringPackageQuery = () -> RecordingEvidence.changed(new Object());

        query();

        assertEquals(1, queue.snapshots);
        assertEquals(1, queue.packageQueries);
        assertEquals(0, index().size());
        assertEquals(1, queue.workers.size());
    }

    @Test public void processReplacementDuringSnapshotPreventsOldRenewal() throws Exception {
        begin(true);
        queue.time = 1_000;
        AppRecord record = newRecord("app.replace", 10001);
        ProcessRecord process = newProcess(record, 10001, 42);
        RecordingIndex.Owner owner =
                new RecordingIndex.Owner(10001, 42, record, record.getAppState(), process);
        RecordingIndex.Row row = row(new Object(), 10001);
        RecordingIndex.Entry entry = seed(row, owner, queue.time);
        queue.rows.add(row);
        queue.duringSnapshot = () -> {
            record.getProcessRecords().remove(process);
            try {
                newProcess(record, 10001, 42);
            } catch (Exception error) {
                throw new AssertionError(error);
            }
        };

        query();

        assertEquals(1, queue.snapshots);
        assertEquals(1, queue.packageQueries);
        assertEquals(0, entry.deadline());
        assertEquals(0, record.getRecordingEvidenceSnapshot().expiresAt());
    }

    @Test public void skipRevalidationRejectsWhenOwnerBecomesStaleDuringOtherUidQuery()
            throws Exception {
        begin(true);
        queue.time = 100;
        AppRecord trustedRecord = newRecord("app.skip", 10001);
        ProcessRecord trustedProcess = newProcess(trustedRecord, 10001, 42);
        RecordingIndex.Owner trustedOwner = new RecordingIndex.Owner(
                10001, 42, trustedRecord, trustedRecord.getAppState(), trustedProcess);
        RecordingIndex.Row trusted = row(new Object(), 10001);
        RecordingIndex.Entry trustedEntry = seed(trusted, trustedOwner, queue.time);
        trustedRecord.setRecordingEvidenceSnapshot(new RecordingEvidenceSnapshot(
                trustedRecord.getAppState(), BackgroundStartRuntime.currentEpoch(), 0, 5_100));
        RecordingIndex.Row other = row(new Object(), 20002);
        queue.rows.add(trusted);
        queue.rows.add(other);
        queue.duringPackageQuery =
                () -> trustedRecord.getProcessRecords().remove(trustedProcess);

        queue.time = 1_000;
        query();

        assertEquals(1, queue.packageQueries);
        assertEquals(List.of(20002), queue.queriedUids);
        assertEquals(5_100, trustedEntry.deadline());
        assertNull(index().get(other.identity()));
        assertEquals(1, queue.workers.size());
    }

    @Test public void skipRevalidationRejectsReplacedOwnerObjectDuringOtherUidQuery()
            throws Exception {
        begin(true);
        queue.time = 100;
        AppRecord trustedRecord = newRecord("app.owner", 10001);
        ProcessRecord trustedProcess = newProcess(trustedRecord, 10001, 42);
        RecordingIndex.Owner trustedOwner = new RecordingIndex.Owner(
                10001, 42, trustedRecord, trustedRecord.getAppState(), trustedProcess);
        RecordingIndex.Row trusted = row(new Object(), 10001);
        RecordingIndex.Entry trustedEntry = seed(trusted, trustedOwner, queue.time);
        trustedRecord.setRecordingEvidenceSnapshot(new RecordingEvidenceSnapshot(
                trustedRecord.getAppState(), BackgroundStartRuntime.currentEpoch(), 0, 5_100));
        RecordingIndex.Row other = row(new Object(), 20002);
        queue.rows.add(trusted);
        queue.rows.add(other);
        queue.duringPackageQuery = () -> trustedEntry.owner = new RecordingIndex.Owner(
                10001, 42, trustedRecord, trustedRecord.getAppState(), trustedProcess);

        queue.time = 1_000;
        query();

        assertEquals(1, queue.packageQueries);
        assertEquals(5_100, trustedEntry.deadline());
        assertNull(index().get(other.identity()));
        assertEquals(1, queue.workers.size());
    }

    @Test public void timeoutDuringPackageQueryRejectsOldResult() throws Exception {
        begin(true);
        queue.time = 1_000;
        RecordingIndex.Row row = row(new Object(), 10001);
        queue.rows.add(row);
        queue.duringPackageQuery = () -> queue.time = 2_500;

        query();

        assertEquals(1, queue.snapshots);
        assertEquals(1, queue.packageQueries);
        assertEquals(0, index().size());
        assertEquals(1, queue.workers.size());
    }

    @Test public void emptySnapshotLeavesNoFollowUpWork() {
        begin(true);
        queue.time = 1_000;

        query();

        assertEquals(1, queue.snapshots);
        assertEquals(0, queue.packageQueries);
        assertTrue(queue.workers.isEmpty());
        assertTrue(queue.audio.isEmpty());
    }

    @Test public void capacityCountsAllUniqueUidsEvenWhenEveryUidIsSkipped() throws Exception {
        begin(true);
        queue.time = 1_000;
        for (int i = 0; i < 256; i++) {
            int uid = 10001 + i;
            String pkg = "app." + i;
            AppRecord record = newRecord(pkg, uid);
            ProcessRecord process = newProcess(record, uid, 100 + i);
            RecordingIndex.Owner owner =
                    new RecordingIndex.Owner(uid, 100 + i, record, record.getAppState(), process);
            RecordingIndex.Row row = new RecordingIndex.Row(
                    new Object(), 1, null, uid, 1, false, false, false);
            seed(row, owner, queue.time);
            queue.rows.add(row);
        }
        RecordingIndex.Row extra = new RecordingIndex.Row(
                new Object(), 1, null, 20000, 1, false, false, false);
        queue.rows.add(extra);

        RecordingEvidence.monitorAvailable(monitor);
        queue.worker();
        queue.publish();

        assertEquals(1, queue.snapshots);
        assertEquals(0, queue.packageQueries);
        // The 257th unique UID rejects the whole round before any package lookup or merge.
        assertEquals(256, index().size());
        assertNull(index().get(extra.identity()));
    }

    @Test public void capacityAllows256UniqueUids() throws Exception {
        begin(true);
        queue.time = 1_000;
        for (int i = 0; i < 256; i++) {
            RecordingIndex.Row row = new RecordingIndex.Row(
                    new Object(), 1, null, 10001 + i, 1, false, false, false);
            queue.rows.add(row);
        }

        query();

        assertEquals(1, queue.snapshots);
        assertEquals(256, queue.packageQueries);
        assertEquals(256, index().size());
    }

    private static Set<Object> deadSet() throws Exception {
        Field field = RecordingEvidence.class.getDeclaredField("DEAD");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Set<Object> set = (Set<Object>) field.get(null);
        return set;
    }

    private static void allUnknown(boolean value) throws Exception {
        Field field = RecordingEvidence.class.getDeclaredField("allUnknown");
        field.setAccessible(true);
        field.setBoolean(null, value);
    }

    private static Set<Integer> unknownUids() throws Exception {
        Field field = RecordingEvidence.class.getDeclaredField("UNKNOWN_UIDS");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Set<Integer> set = (Set<Integer>) field.get(null);
        return set;
    }
}
