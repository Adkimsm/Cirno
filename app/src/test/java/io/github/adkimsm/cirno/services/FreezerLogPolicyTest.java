package io.github.adkimsm.cirno.services;

import org.junit.Test;

import io.github.adkimsm.cirno.configs.policy.FreezeExemption;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class FreezerLogPolicyTest {
    @Test
    public void nonBlacklistedSystemAppIsExcludedFromLogs() {
        assertFalse(FreezerService.shouldLogApp(true, false));
        assertTrue(FreezerService.shouldLogApp(true, true));
        assertTrue(FreezerService.shouldLogApp(false, false));
        assertTrue(FreezerService.shouldLogApp(false, true));
    }

    @Test
    public void exemptionLabelsDoNotCollideWithUiLevelKeywords() {
        for (FreezeExemption exemption : FreezeExemption.values()) {
            String label = FreezerService.exemptionLabel(exemption);
            assertNotNull(label);
            assertFalse(label.isEmpty());
            assertFalse(label.contains("错误"));
            assertFalse(label.contains("警告"));
            assertFalse(label.contains("调试"));
        }
    }
}
