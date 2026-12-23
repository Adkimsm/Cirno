package io.github.adkimsm.cirno.log;

import android.os.SystemClock;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;

/** Bounded, per-event diagnostics that cannot replace a platform result or exception. */
public final class Diagnostics {
    private static final DiagnosticLimiter LIMITER = new DiagnosticLimiter();

    private Diagnostics() {}

    public static void warn(String event, Throwable error) {
        warn(event, "", error);
    }

    public static void warn(String event, String context, Throwable error) {
        try {
            if (!LIMITER.allow(event, SystemClock.elapsedRealtime())) return;
            String message = context.isEmpty() ? event : event + " " + context;
            Log.w(message, error);
            if (GlobalVars.globalSettings != null
                    && GlobalSettings.LOG_LEVEL_DEBUG.equals(GlobalVars.globalSettings.logLevel))
                Log.d(message + "\n" + android.util.Log.getStackTraceString(error));
        } catch (Throwable ignored) { /* Even logger initialization must not affect the original call. */ }
    }

    /** ui side cannot write the hook side log directory under /data/system. */
    public static void warnUi(String event, Throwable error) {
        try {
            if (LIMITER.allow(event, SystemClock.elapsedRealtime()))
                android.util.Log.w("CirnoDiagnostics", event, error);
        } catch (Throwable ignored) { /* Reporting an error must not break UI fallback behavior. */ }
    }
}
