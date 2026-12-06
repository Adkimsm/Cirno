package nep.timeline.cirno.binder;

import android.os.SystemClock;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import nep.timeline.cirno.services.AppService;
import nep.timeline.cirno.services.BackgroundStartProtection;
import nep.timeline.cirno.services.FreezerService;
import nep.timeline.cirno.services.ProcessService;
import nep.timeline.cirno.threads.FreezerHandler;
import nep.timeline.cirno.virtuals.ProcessRecord;

/** A short recovery lease is separate from permission to dispatch the prepared operation. */
final class InteractionRecovery {
    record Result(int status, Runnable cancel, BooleanSupplier current) {
        private Result(int status) { this(status, null, null); }
    }
    private record Process(ProcessRecord record, int pid) {}

    private InteractionRecovery() {}

    static Result prepare(InteractionOperations.Target target, long epoch, long deadline) {
        long remaining = deadline - SystemClock.elapsedRealtime();
        if (remaining <= 0) return new Result(InteractionProtocol.TIMEOUT);
        var record = AppService.peek(target.packageName(), target.userId());
        if (record != null && record.getUid() != target.uid()) return new Result(InteractionProtocol.INVALID);
        var state = record == null ? null : record.getAppState();
        var lease = BackgroundStartProtection.acquireForUid(target.packageName(), target.userId(), target.uid(), record, state,
                epoch, BackgroundStartProtection.Kind.ACTIVITY);
        if (lease == null) return new Result(InteractionProtocol.CAPACITY);
        Runnable cancel = () -> BackgroundStartProtection.cancel(lease);
        BooleanSupplier current = () -> BackgroundStartProtection.isCurrent(lease)
                && (record == null || (AppService.peek(target.packageName(), target.userId()) == record
                && record.getAppState() == state));
        if (record == null) return new Result(InteractionProtocol.READY, cancel, current);

        var done = new CountDownLatch(1);
        var recovered = new AtomicBoolean();
        var processes = new ArrayList<Process>();
        try {
            for (ProcessRecord process : record.getProcessRecords()) {
                int pid = process.getPid();
                if (pid > 0) processes.add(new Process(process, pid));
            }
            boolean posted = FreezerHandler.handler.post(() -> {
                try {
                    synchronized (record) {
                        if (SystemClock.elapsedRealtime() >= deadline || !current.getAsBoolean()) return;
                        for (ProcessRecord actual : record.getProcessRecords()) {
                            int pid = actual.getPid();
                            if (pid > 0 && (ProcessService.getProcessRecord(actual.getProcessName(),
                                    actual.getRunningUid()) != actual || processes.stream().noneMatch(
                                    process -> process.record() == actual && process.pid() == pid))) return;
                        }
                        if (record.isFrozen()) {
                            try { FreezerService.thaw(record); }
                            finally {
                                FreezerHandler.sendTemporaryFreezeMessage(record,
                                        lease.expiresAt() - SystemClock.elapsedRealtime());
                            }
                        }
                        recovered.set(record.getProcessRecords().stream().noneMatch(
                                process -> !process.isDeathProcess() && process.isFrozen()));
                    }
                } catch (RuntimeException | LinkageError ignored) {
                    // Recovery failure must neither authorize the dispatch nor kill the freezer worker.
                } finally { done.countDown(); }
            });
            if (!posted) {
                cancel.run();
                return new Result(InteractionProtocol.NOT_READY);
            }
            remaining = deadline - SystemClock.elapsedRealtime();
            if (remaining > 0 && done.await(remaining, TimeUnit.MILLISECONDS) && SystemClock.elapsedRealtime() < deadline) {
                if (recovered.get() && current.getAsBoolean()) return new Result(InteractionProtocol.READY, cancel, current);
                cancel.run();
                return new Result(InteractionProtocol.NOT_READY);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException | LinkageError rejected) {
            cancel.run();
            return new Result(InteractionProtocol.INVALID);
        }
        cancel.run();
        return new Result(InteractionProtocol.TIMEOUT);
    }
}
