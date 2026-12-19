package nep.timeline.cirno.rekernel;

import java.util.ArrayList;
import java.util.List;

import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.threads.Handlers;

/**
 * 暂存 ReKernel Kernel/eBPF 的启动失败警告，等本轮回退的实际结果明确后再决定是否写出。
 */
public final class ReKernelFailureWarnings {
    public static final int ASYNC_VIVO = 1;
    public static final int ASYNC_NKBINDER = 2;
    private static final long ASYNC_GRACE_MS = 10_000L;

    private static final List<String> pending = new ArrayList<>();
    private static boolean roundActive;
    private static boolean backendAvailable;
    private static boolean finishObserved;
    private static int awaitingAsync;
    private static long currentRound;

    private ReKernelFailureWarnings() {}

    public static synchronized long beginRound() {
        currentRound++;
        pending.clear();
        roundActive = true;
        backendAvailable = false;
        finishObserved = false;
        awaitingAsync = 0;
        return currentRound;
    }

    /** @return true 表示已由当前轮次接管，false 时调用方按原样立即输出。 */
    public static synchronized boolean recordFailure(String warning) {
        if (!roundActive) return false;
        if (!backendAvailable) pending.add(warning);
        return true;
    }

    public static synchronized void onBackendAvailable() {
        backendAvailable = true;
        awaitingAsync = 0;
        pending.clear();
        if (finishObserved) {
            closeRoundLocked();
        }
    }

    public static synchronized void onBackendAvailable(long round) {
        if (!roundActive || round != currentRound) return;
        onBackendAvailable();
    }

    /** @return 当前轮次标识，未处于启动轮次时为 -1。 */
    public static synchronized long awaitAsync(int backend) {
        if (!roundActive || backendAvailable) return -1;
        awaitingAsync |= backend;
        return currentRound;
    }

    public static synchronized void connectionAbandoned(int backend, long round) {
        if (round != currentRound) return;
        awaitingAsync &= ~backend;
        if (roundActive && finishObserved && !backendAvailable && awaitingAsync == 0) {
            closeRoundLocked();
        }
    }

    public static synchronized void finishRound() {
        if (!roundActive) return;
        finishObserved = true;
        if (awaitingAsync != 0) {
            long round = currentRound;
            boolean scheduled = false;
            try {
                scheduled = Handlers.rekernel.postDelayed(() -> onAsyncDeadline(round), ASYNC_GRACE_MS);
            } catch (Throwable ignored) {
                // 无法等待时按本轮未连接处理，不能吞掉失败警告。
            }
            if (!scheduled && roundActive && round == currentRound && finishObserved) {
                awaitingAsync = 0;
                closeRoundLocked();
            }
            return;
        }
        closeRoundLocked();
    }

    private static synchronized void onAsyncDeadline(long round) {
        if (!roundActive || round != currentRound || !finishObserved || backendAvailable) return;
        awaitingAsync = 0;
        closeRoundLocked();
    }

    private static void closeRoundLocked() {
        roundActive = false;
        finishObserved = false;
        if (backendAvailable) {
            backendAvailable = false;
            pending.clear();
            return;
        }
        for (String warning : pending) {
            Log.w(warning);
        }
        pending.clear();
    }
}
