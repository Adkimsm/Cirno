package io.github.adkimsm.cirno.services;

/** Pure policy for the additional background Activity/ordinary Service gate. */
public final class BackgroundStartPolicy {
    public enum CallerState {
        FOREGROUND,
        BACKGROUND,
        UNKNOWN
    }

    public enum Decision {
        ALLOW,
        BLOCK,
        UNKNOWN
    }

    public enum Reason {
        FOREGROUND,
        AUTHORIZED_OPERATION,
        FROZEN,
        AUTOSTART_BLOCKED,
        FROZEN_AND_AUTOSTART_BLOCKED,
        NO_RESTRICTION,
        INCOMPLETE_EVIDENCE
    }

    public record Result(Decision decision, Reason reason) {
    }

    private BackgroundStartPolicy() {
    }

    /**
     * Null restriction inputs mean that evidence is unavailable, not that the restriction is
     * absent. A known positive restriction remains decisive even when other evidence is unknown.
     */
    public static Result evaluate(CallerState callerState, boolean authorizedOperation,
            Boolean frozen, Boolean autostartBlocked) {
        if (callerState == null)
            callerState = CallerState.UNKNOWN;
        if (callerState == CallerState.FOREGROUND)
            return new Result(Decision.ALLOW, Reason.FOREGROUND);
        if (authorizedOperation)
            return new Result(Decision.ALLOW, Reason.AUTHORIZED_OPERATION);
        if (callerState == CallerState.UNKNOWN)
            return new Result(Decision.UNKNOWN, Reason.INCOMPLETE_EVIDENCE);

        boolean frozenHit = Boolean.TRUE.equals(frozen);
        boolean autostartHit = Boolean.TRUE.equals(autostartBlocked);
        if (frozenHit && autostartHit)
            return new Result(Decision.BLOCK, Reason.FROZEN_AND_AUTOSTART_BLOCKED);
        if (frozenHit)
            return new Result(Decision.BLOCK, Reason.FROZEN);
        if (autostartHit)
            return new Result(Decision.BLOCK, Reason.AUTOSTART_BLOCKED);

        if (frozen == null || autostartBlocked == null)
            return new Result(Decision.UNKNOWN, Reason.INCOMPLETE_EVIDENCE);
        return new Result(Decision.ALLOW, Reason.NO_RESTRICTION);
    }
}
