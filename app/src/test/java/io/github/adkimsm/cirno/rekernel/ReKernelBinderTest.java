package io.github.adkimsm.cirno.rekernel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.Process;

import org.junit.Test;
import org.sakion.rekernel.ReKernel.Callback;

public class ReKernelBinderTest {
    @Test
    public void reportsRustOnlyWhenAdvertisedByTheModule() {
        assertEquals("Re-Kernel Kernel (Rust Binder)", ReKernel.kernelHookTypeLabel("11.7-rust"));
        assertEquals("Re-Kernel Kernel", ReKernel.kernelHookTypeLabel("11.7"));
        assertEquals("Re-Kernel Kernel", ReKernel.kernelHookTypeLabel(null));
    }

    @Test
    public void wakesOnSyncCallsAndDistinctPressureWarningsButNotOrdinaryOneway() {
        assertEquals("SYNC/TRANSACTION", ReKernel.binderWakeReason(Callback.BINDER_TRANSACTION, false));
        assertEquals("SYNC/REPLY", ReKernel.binderWakeReason(Callback.BINDER_REPLY, false));
        assertNull(ReKernel.binderWakeReason(Callback.BINDER_TRANSACTION, true));
        assertNull(ReKernel.binderWakeReason(Callback.BINDER_UNKNOWN, true));
        assertEquals("ASYNC/ONEWAY_SPAM_SUSPECT",
                ReKernel.binderWakeReason(Callback.BINDER_ONEWAY_SPAM_SUSPECT, true));
        assertEquals("ASYNC/FREE_BUFFER_FULL",
                ReKernel.binderWakeReason(Callback.BINDER_FREE_BUFFER_FULL, true));
    }

    @Test
    public void treatsOnlySigkillAsProcessRemovalSignal() {
        assertTrue(ReKernel.isKillSignal(Process.SIGNAL_KILL));
        assertFalse(ReKernel.isKillSignal(Process.SIGNAL_QUIT));
        assertFalse(ReKernel.isKillSignal(15));
        assertFalse(ReKernel.isKillSignal(6));
        assertFalse(ReKernel.isKillSignal(0));
        assertFalse(ReKernel.isKillSignal(-1));
    }
}
