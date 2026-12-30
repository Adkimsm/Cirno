package io.github.adkimsm.cirno.binder;

import android.os.Bundle;

interface IHookInteractionService {
    Bundle handshake(int protocolVersion, long clientEpoch, IBinder deathToken);
    Bundle prepare(IBinder session, in Bundle request);
    void finish(IBinder session, IBinder operation, int outcome);
    Bundle getAttemptResult(IBinder session, IBinder attempt);
    Bundle reportCapabilities(IBinder session, int capabilities);
    void reportHookAudit(IBinder session, String auditJsonl, boolean append);
}
