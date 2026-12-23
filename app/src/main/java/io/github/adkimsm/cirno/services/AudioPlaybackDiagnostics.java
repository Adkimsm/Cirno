package io.github.adkimsm.cirno.services;

import java.util.EnumMap;
import java.util.Map;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;
import io.github.adkimsm.cirno.log.Log;

/**
 * Aggregate-only audio diagnostics. Disabled by default; when disabled no strings are built and
 * counters are not touched. No periodic output or unbounded history is kept.
 */
public final class AudioPlaybackDiagnostics {
    public enum Counter {
        EVENT_PLAYER, EVENT_SESSION, EVENT_SYSTEM, EVENT_MUTE, EVENT_ROUTE,
        ENQUEUE_EVENT, ENQUEUE_TIMER, ENQUEUE_FREEZE, ENQUEUE_RESTORE,
        QUERY_BATCH, QUERY_TARGET, QUERY_PLAYER_ROW, QUERY_SESSION_ROW, QUERY_CONTROLLER,
        QUERY_UID_LOOKUP, QUERY_DEVICE_PARSE, QUERY_MUSIC_LOCAL, QUERY_MUSIC_REMOTE,
        QUERY_TIMEOUT, POST_REJECTED, STALE_RESULT_DROPPED,
        THAW_POSTED, THAW_EXECUTED, THAW_ACTUAL,
        FREEZE_RETRY_SCHEDULED, FREEZE_RETRY_CANCELLED, FREEZE_RETRY_EXECUTED,
        ACTUAL_FREEZE, DECISION_ACTIVE, DECISION_INACTIVE, DECISION_UNKNOWN,
        DEFER_REQUESTED, DEFER_ACCEPTED, DEFER_EXPIRED, STOP_DEADLINE_SET
    }

    private static final Object LOCK = new Object();
    private static final EnumMap<Counter, Long> COUNTS = new EnumMap<>(Counter.class);
    private static volatile boolean testEnabled;

    private AudioPlaybackDiagnostics() {
    }

    public static boolean enabled() {
        if (testEnabled)
            return true;
        try {
            return GlobalVars.globalSettings != null
                    && GlobalSettings.LOG_LEVEL_DEBUG.equals(GlobalVars.globalSettings.logLevel);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void setTestEnabled(boolean enabled) {
        testEnabled = enabled;
        if (!enabled) {
            synchronized (LOCK) {
                COUNTS.clear();
            }
        }
    }

    public static void count(Counter counter) {
        if (!enabled() || counter == null)
            return;
        synchronized (LOCK) {
            COUNTS.merge(counter, 1L, Long::sum);
        }
    }

    public static void add(Counter counter, long amount) {
        if (!enabled() || counter == null || amount <= 0)
            return;
        synchronized (LOCK) {
            COUNTS.merge(counter, amount, Long::sum);
        }
    }

    static long get(Counter counter) {
        synchronized (LOCK) {
            return COUNTS.getOrDefault(counter, 0L);
        }
    }

    static Map<Counter, Long> snapshot() {
        synchronized (LOCK) {
            return new EnumMap<>(COUNTS);
        }
    }

    static void reset() {
        synchronized (LOCK) {
            COUNTS.clear();
        }
    }

    /** Called only at lifecycle boundaries, never from a timer. */
    public static void flush(String context) {
        if (!enabled())
            return;
        Map<Counter, Long> copy = snapshot();
        if (copy.isEmpty())
            return;
        StringBuilder builder = new StringBuilder("音频诊断[").append(context).append("]");
        for (Map.Entry<Counter, Long> entry : copy.entrySet()) {
            builder.append(' ').append(entry.getKey().name()).append('=').append(entry.getValue());
        }
        Log.d(builder.toString());
    }
}
