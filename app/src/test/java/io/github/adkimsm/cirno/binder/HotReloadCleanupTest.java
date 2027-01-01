package io.github.adkimsm.cirno.binder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.lang.reflect.Field;
import java.util.Map;

import org.junit.After;
import org.junit.Test;

import io.github.adkimsm.cirno.configs.policy.PolicyKey;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.ActivityManagerService;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.CachedAppOptimizer;
import io.github.adkimsm.cirno.services.GreezeManagerServiceWrapper;
import io.github.adkimsm.cirno.services.NetworkManagementService;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.services.StatusBinderHub;
import io.github.adkimsm.cirno.services.VivoFreezeNetCtrlWrapper;
import io.github.adkimsm.cirno.utils.AutofillData;
import io.github.adkimsm.cirno.utils.CredentialData;
import io.github.adkimsm.cirno.utils.ForceAppStandbyListener;
import io.github.adkimsm.cirno.utils.InputMethodData;

public class HotReloadCleanupTest {

    @SuppressWarnings("unused")
    private static final class DummyTarget {
        int sampleField = 42;

        int sampleZeroArg() {
            return sampleField;
        }
    }

    @After
    public void tearDown() {
        CirnoBinderService.start();
        CakeReflection.clearCaches();
        PolicyKey.clearForHotReload();
        StatusBinderHub.clearForHotReload();
        AutofillData.clearForHotReload();
        CredentialData.clearForHotReload();
        InputMethodData.clearForHotReload();
        ProcessService.clearForHotReload();
        AppService.clearRecords();
        ActivityManagerService.restoreInstance(null);
        CachedAppOptimizer.restoreInstance(null);
        GreezeManagerServiceWrapper.restoreInstance(null);
        VivoFreezeNetCtrlWrapper.setInstance(null);
        NetworkManagementService.clearForHotReload();
        ForceAppStandbyListener.restoreInstance(null);
    }

    @Test
    public void cirnoBinderServiceRejectsAfterStopAndResumesAfterStart() {
        CirnoBinderService.start();
        CirnoBinderService.enforceActiveForTest();

        CirnoBinderService.stopForHotReload();
        try {
            CirnoBinderService.enforceActiveForTest();
            fail("Expected IllegalStateException after stopForHotReload");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("hot reload"));
        }

        CirnoBinderService.start();
        CirnoBinderService.enforceActiveForTest();
    }

    @Test
    public void cakeReflectionClearCachesEmptiesAllStaticMaps() throws Exception {
        DummyTarget target = new DummyTarget();
        assertEquals(42, CakeReflection.getIntField(target, "sampleField"));
        assertEquals(42, CakeReflection.callMethod(target, "sampleZeroArg"));
        CakeReflection.setAdditionalInstanceField(target, "k", "v");

        Map<?, ?> fieldCache = readStaticMap(CakeReflection.class, "fieldCache");
        Map<?, ?> zeroArgCache = readStaticMap(CakeReflection.class, "zeroArgMethodCache");
        Map<?, ?> additionalFields = readStaticMap(CakeReflection.class, "additionalFields");
        assertFalse(fieldCache.isEmpty());
        assertFalse(zeroArgCache.isEmpty());
        assertFalse(additionalFields.isEmpty());

        CakeReflection.clearCaches();

        assertTrue(fieldCache.isEmpty());
        assertTrue(zeroArgCache.isEmpty());
        assertTrue(additionalFields.isEmpty());
    }

    @Test
    public void staticCachesAndServiceWrappersClearOnHotReload() throws Exception {
        PolicyKey.of("com.example.demo", 0);
        PolicyKey.of("com.example.demo", 10);
        StatusBinderHub.setSignal("hook_type", "Re-Kernel");
        AutofillData.instance = new Object();
        InputMethodData.instance = new Object();
        ActivityManagerService.restoreInstance(new Object());
        CachedAppOptimizer.restoreInstance(new Object());
        GreezeManagerServiceWrapper.restoreInstance(new Object());
        VivoFreezeNetCtrlWrapper.setInstance(new Object());
        ForceAppStandbyListener.restoreInstance(new Object());
        NetworkManagementService.restoreState(null, new Object());

        PolicyKey.clearForHotReload();
        StatusBinderHub.clearForHotReload();
        AutofillData.clearForHotReload();
        CredentialData.clearForHotReload();
        InputMethodData.clearForHotReload();
        ProcessService.clearForHotReload();
        AppService.clearRecords();
        ActivityManagerService.restoreInstance(null);
        CachedAppOptimizer.restoreInstance(null);
        GreezeManagerServiceWrapper.restoreInstance(null);
        VivoFreezeNetCtrlWrapper.setInstance(null);
        NetworkManagementService.clearForHotReload();
        ForceAppStandbyListener.restoreInstance(null);

        assertTrue(readStaticMap(PolicyKey.class, "USER0_KEYS").isEmpty());
        assertTrue(readStaticMap(PolicyKey.class, "MULTI_USER_KEYS").isEmpty());
        assertEquals("", StatusBinderHub.getSignal("hook_type"));
        assertNull(AutofillData.instance);
        assertEquals(0, AutofillData.getSessionCount());
        assertEquals(0, CredentialData.getSessionCount());
        assertNull(InputMethodData.instance);
        assertNull(ActivityManagerService.getInstance());
        assertNull(CachedAppOptimizer.getInstance());
        assertNull(GreezeManagerServiceWrapper.getInstance());
        assertNull(VivoFreezeNetCtrlWrapper.getInstance());
        assertNull(NetworkManagementService.getHostClassLoader());
        assertNull(NetworkManagementService.getNetdService());
        assertNull(ForceAppStandbyListener.getInstance());
    }

    private static Map<?, ?> readStaticMap(Class<?> owner, String fieldName) throws Exception {
        Field field = owner.getDeclaredField(fieldName);
        field.setAccessible(true);
        return (Map<?, ?>) field.get(null);
    }
}
