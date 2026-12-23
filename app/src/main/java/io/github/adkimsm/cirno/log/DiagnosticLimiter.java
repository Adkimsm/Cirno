package io.github.adkimsm.cirno.log;

import java.util.LinkedHashMap;

/** Fixed event names only; target package names must not become limiter keys. */
final class DiagnosticLimiter {
    private final LinkedHashMap<String, Long> lastWarnings = new LinkedHashMap<>(16, 0.75f, true);

    synchronized boolean allow(String event, long now) {
        Long last = lastWarnings.get(event);
        if (last != null && now >= last && now - last < 5_000L) return false;
        if (last == null && lastWarnings.size() >= 64)
            lastWarnings.remove(lastWarnings.keySet().iterator().next());
        lastWarnings.put(event, now);
        return true;
    }
}
