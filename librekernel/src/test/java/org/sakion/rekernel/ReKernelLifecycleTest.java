package org.sakion.rekernel;

import org.junit.Test;

import static org.junit.Assert.assertFalse;

public class ReKernelLifecycleTest {
    @Test
    public void loadingAndShuttingDownDoesNotEagerlyStartHandlerThread() {
        ReKernel.shutdown();
        assertFalse(ReKernel.isHandlerStartedForTest());
        assertFalse(ReKernel.isRunning());
        assertFalse(ReKernel.eBPFisRunning());
        assertFalse(ReKernel.xIsRunning());
        assertFalse(ReKernel.isHandlerStartedForTest());
    }
}
