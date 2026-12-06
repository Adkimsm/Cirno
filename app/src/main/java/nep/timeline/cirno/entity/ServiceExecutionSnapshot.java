package nep.timeline.cirno.entity;

/** Platform deadlines and freezer delays use uptime; the local query budget uses elapsed time. */
public record ServiceExecutionSnapshot(AppState state, long epoch, long revision,
        long deadlineUptime, long pendingUntil, long freezeAfter, long queryUntil,
        boolean dirty, boolean overflow) {
    public static final ServiceExecutionSnapshot EMPTY =
            new ServiceExecutionSnapshot(null, -1, 0, 0, 0, 0, 0, false, false);

    public boolean matches(AppState current, long currentEpoch) {
        return state == current && epoch == currentEpoch;
    }

    public long remaining(long uptime, long elapsed) {
        long uptimeEnd = Math.max(deadlineUptime, Math.max(pendingUntil, freezeAfter));
        return Math.max(Math.max(0, uptimeEnd - uptime), Math.max(0, queryUntil - elapsed));
    }

    public boolean needsQuery(long uptime) {
        return queryUntil == 0 && (dirty || (deadlineUptime > 0 && uptime >= deadlineUptime)
                || (pendingUntil > 0 && uptime >= pendingUntil));
    }
}
