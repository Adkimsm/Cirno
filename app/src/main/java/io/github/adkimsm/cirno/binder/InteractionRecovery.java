package io.github.adkimsm.cirno.binder;

import android.os.SystemClock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.BackgroundStartProtection;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

/** A short recovery lease is separate from permission to dispatch the prepared operation. */
final class InteractionRecovery {
    record Result(int status, Runnable cancel, BooleanSupplier current) {
        private Result(int status) { this(status, null, null); }
    }
    private record Process(ProcessRecord record, int pid) {}
    private record Owner(String packageName, int userId) {}
    private record Recovery(InteractionOperations.Target target, AppRecord record, AppState state,
                            BackgroundStartProtection.Lease lease, List<Process> processes) {
        boolean current() {
            return BackgroundStartProtection.isCurrent(lease) && (record == null
                    || (AppService.peek(target.packageName(), target.userId()) == record && record.getAppState() == state));
        }

        boolean operationCurrent() {
            return BackgroundStartProtection.isOperationCurrent(lease) && (record == null
                    || (AppService.peek(target.packageName(), target.userId()) == record && record.getAppState() == state));
        }

        void cancel() {
            try { io.github.adkimsm.cirno.services.ComponentStartRecovery.cancel(lease); }
            catch (Throwable error) {
                Diagnostics.warn("交互恢复取消失败", target.packageName() + " user=" + target.userId(), error);
            }
        }
    }

    static final class Cancellation implements Runnable {
        private final List<Recovery> recoveries;

        Cancellation(List<Recovery> recoveries) { this.recoveries = recoveries; }

        @Override public void run() { recoveries.forEach(Recovery::cancel); }

        void owner(String pkg, int user) {
            for (var recovery : recoveries)
                if (recovery.target().userId() == user && recovery.target().packageName().equals(pkg)) recovery.cancel();
        }
    }

    private static long lastPostWarning;

    private InteractionRecovery() {}

    static Result prepare(List<InteractionOperations.Target> targets, long epoch, long deadline) {
        return prepare(targets, epoch, deadline, BackgroundStartProtection.Kind.ACTIVITY);
    }

    static Result prepare(List<InteractionOperations.Target> targets, long epoch, long deadline,
            BackgroundStartProtection.Kind kind) {
        long remaining = deadline - SystemClock.elapsedRealtime();
        if (remaining <= 0) return new Result(InteractionProtocol.TIMEOUT);
        if (targets.isEmpty() || targets.size() > InteractionOperations.MAX_STEPS) return new Result(InteractionProtocol.INVALID);
        var owners = new LinkedHashMap<Owner, InteractionOperations.Target>();
        for (var target : targets) {
            var previous = owners.putIfAbsent(new Owner(target.packageName(), target.userId()), target);
            if (previous != null && (previous.uid() != target.uid() || previous.version() != target.version()))
                return new Result(InteractionProtocol.INVALID);
        }
        var recoveries = new ArrayList<Recovery>();
        Runnable cancel = new Cancellation(recoveries);
        BooleanSupplier current = () -> recoveries.stream().allMatch(Recovery::current);
        var done = new CountDownLatch(1);
        var recovered = new AtomicBoolean();
        try {
            // Acquire once per owner: repeated Activities in a stack must not replace their own lease.
            for (var target : owners.values()) {
                var record = AppService.peek(target.packageName(), target.userId());
                if (record != null && record.getUid() != target.uid()) {
                    cancel.run();
                    return new Result(InteractionProtocol.INVALID);
                }
                var state = record == null ? null : record.getAppState();
                var lease = BackgroundStartProtection.acquireForUid(target.packageName(), target.userId(), target.uid(), record, state,
                        epoch, kind);
                if (lease == null) {
                    cancel.run();
                    return new Result(InteractionProtocol.CAPACITY);
                }
                var processes = new ArrayList<Process>();
                recoveries.add(new Recovery(target, record, state, lease, processes));
                if (record != null) for (ProcessRecord process : record.getProcessRecords()) {
                    int pid = process.getPid();
                    if (pid > 0) processes.add(new Process(process, pid));
                }
            }
            // One worker task and one total deadline for the complete ordered operation.
            boolean posted = FreezerHandler.handler.post(() -> {
                String targetContext = "";
                try {
                    for (var recovery : recoveries) {
                        targetContext = recovery.target().packageName() + " user=" + recovery.target().userId();
                        var record = recovery.record();
                        if (record == null) continue;
                        synchronized (record) {
                            if (SystemClock.elapsedRealtime() >= deadline || !current.getAsBoolean()) return;
                            for (ProcessRecord actual : record.getProcessRecords()) {
                                int pid = actual.getPid();
                                if (pid > 0 && (ProcessService.getProcessRecord(actual.getProcessName(),
                                        actual.getRunningUid()) != actual || recovery.processes().stream().noneMatch(
                                        process -> process.record() == actual && process.pid() == pid))) return;
                            }
                            if (record.getProcessRecords().stream().anyMatch(process -> !process.isDeathProcess() && process.isFrozen())) {
                                record.setFrozen(true);
                                try { FreezerService.thaw(record, "用户交互(" + kind + ")"); }
                                finally {
                                    FreezerHandler.sendTemporaryFreezeMessage(record,
                                            recovery.lease().expiresAt() - SystemClock.elapsedRealtime(),
                                            "交互保护到期(" + kind + ")");
                                }
                            }
                            if (record.getProcessRecords().stream().anyMatch(
                                    process -> !process.isDeathProcess() && process.isFrozen())) return;
                        }
                    }
                    recovered.set(current.getAsBoolean());
                } catch (Throwable error) {
                    // Recovery failure must neither authorize the dispatch nor kill the freezer worker.
                    Diagnostics.warn("交互解冻恢复失败", targetContext, error);
                } finally { done.countDown(); }
            });
            if (!posted) {
                cancel.run();
                warnPostRejected(kind);
                return new Result(InteractionProtocol.NOT_READY);
            }
            remaining = deadline - SystemClock.elapsedRealtime();
            if (remaining > 0 && done.await(remaining, TimeUnit.MILLISECONDS) && SystemClock.elapsedRealtime() < deadline) {
                if (recovered.get() && current.getAsBoolean()) return new Result(InteractionProtocol.READY, cancel,
                        () -> recoveries.stream().allMatch(Recovery::operationCurrent));
                cancel.run();
                return new Result(InteractionProtocol.NOT_READY);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Throwable rejected) {
            cancel.run();
            Diagnostics.warn("交互恢复准备失败", "kind=" + kind, rejected);
            return new Result(InteractionProtocol.INVALID);
        }
        cancel.run();
        return new Result(InteractionProtocol.TIMEOUT);
    }

    private static synchronized void warnPostRejected(BackgroundStartProtection.Kind kind) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastPostWarning < 5_000L) return;
        lastPostWarning = now;
        Log.w("交互恢复投递失败 kind=" + kind);
    }
}
