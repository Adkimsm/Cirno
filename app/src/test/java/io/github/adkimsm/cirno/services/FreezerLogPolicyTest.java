package io.github.adkimsm.cirno.services;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.adkimsm.cirno.configs.policy.FreezeExemption;
import io.github.adkimsm.cirno.entity.AppRecord;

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
    public void onlyDynamicExemptionsArePromotedToInfo() {
        assertTrue(FreezerService.isDynamicInfoExemption(FreezeExemption.AUDIO));
        assertTrue(FreezerService.isDynamicInfoExemption(FreezeExemption.LOCATION));
        assertTrue(FreezerService.isDynamicInfoExemption(FreezeExemption.RECORDING));
        assertTrue(FreezerService.isDynamicInfoExemption(FreezeExemption.CAMERA));
        assertTrue(FreezerService.isDynamicInfoExemption(FreezeExemption.OVERLAY));
        assertTrue(FreezerService.isDynamicInfoExemption(FreezeExemption.VPN));
        assertTrue(FreezerService.isDynamicInfoExemption(FreezeExemption.NETWORK_SPEED));
        assertTrue(FreezerService.isDynamicInfoExemption(FreezeExemption.ONGOING_NOTIFICATION));
        assertTrue(FreezerService.isDynamicInfoExemption(FreezeExemption.AUTOFILL));
        assertTrue(FreezerService.isDynamicInfoExemption(FreezeExemption.CREDENTIAL));
        assertTrue(FreezerService.isDynamicInfoExemption(FreezeExemption.WAITING_PUSH_RESPONSE));

        assertFalse(FreezerService.isDynamicInfoExemption(FreezeExemption.SYSTEM));
        assertFalse(FreezerService.isDynamicInfoExemption(FreezeExemption.VISIBLE));
        assertFalse(FreezerService.isDynamicInfoExemption(FreezeExemption.WHITELIST));
        assertFalse(FreezerService.isDynamicInfoExemption(FreezeExemption.ACCESSIBILITY));
        assertFalse(FreezerService.isDynamicInfoExemption(FreezeExemption.INPUT));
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

    @Test
    public void skipReasonDeduplicationResetsOnReasonChangeAndClear() throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Object unsafe = theUnsafe.get(null);
        Method allocateInstance = unsafeClass.getMethod("allocateInstance", Class.class);
        AppRecord record = (AppRecord) allocateInstance.invoke(unsafe, AppRecord.class);

        assertTrue(record.markFreezeSkipReason("AUDIO"));
        assertFalse(record.markFreezeSkipReason("AUDIO"));
        assertTrue(record.markFreezeSkipReason("NETWORK_SPEED"));
        assertFalse(record.markFreezeSkipReason("NETWORK_SPEED"));

        record.clearLastFreezeSkipReason();
        assertTrue(record.markFreezeSkipReason("NETWORK_SPEED"));

        record.reset();
        assertTrue(record.markFreezeSkipReason("NETWORK_SPEED"));
    }
}
