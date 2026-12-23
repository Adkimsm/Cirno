package io.github.adkimsm.cirno.services;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class ServiceExecutionAdapterTest {
    @Test public void android14AcceptsBackportedServiceMethodsWithoutMixingDoneOverloads() {
        var legacy = new java.util.ArrayList<>(ServiceExecutionAdapter.specifications(34));
        legacy.addAll(ServiceExecutionAdapter.dispatchCallers(34));
        var backported = new java.util.ArrayList<>(ServiceExecutionAdapter.specifications(35, false));
        backported.addAll(ServiceExecutionAdapter.dispatchCallers(35, false));
        for (var spec : legacy) {
            var alternatives = ServiceExecutionAdapter.alternatives(spec, 34);
            if (!backported.remove(spec)) assertTrue(spec.name(), backported.removeAll(alternatives));
            if (spec.name().equals("serviceDoneExecutingLocked") && spec.arguments().get(1).equals("boolean"))
                assertTrue(alternatives.isEmpty());
        }
        assertTrue(backported.toString(), backported.isEmpty());
    }

    static class DeferredTimeout { boolean mScheduleServiceTimeoutPending; }
    static class WrongTimeout { int mScheduleServiceTimeoutPending; }

    @Test public void android14OnlyRequiresDeferredTimeoutHooksWithBackportedField() throws Exception {
        assertNull(ServiceExecutionAdapter.pendingField(Fixture.class, 34));
        assertThrows(NoSuchFieldException.class, () -> ServiceExecutionAdapter.pendingField(Fixture.class, 35));
        assertThrows(NoSuchFieldException.class, () -> ServiceExecutionAdapter.pendingField(WrongTimeout.class, 34));
        assertNotNull(ServiceExecutionAdapter.pendingField(DeferredTimeout.class, 34));
        assertEquals("scheduleServiceTimeoutIfNeededLocked", ServiceExecutionAdapter.specifications(34, true).getLast().name());
        assertEquals(List.of("onProcessUnfrozen", "onProcessFrozenCancelled"),
                ServiceExecutionAdapter.dispatchCallers(34, true).stream().skip(ServiceExecutionAdapter.dispatchCallers(34).size())
                        .map(ServiceExecutionAdapter.Spec::name).toList());
    }

    @Test public void android15UnbindCanOmitTheRebindFlagOnBothSides() throws Exception {
        for (String name : List.of("unbindFinishedLocked", "unbindFinished")) {
            var spec = ServiceExecutionAdapter.specifications(35).stream()
                    .filter(s -> s.name().equals(name)).findFirst().orElseThrow();
            assertEquals("boolean", spec.arguments().get(2));
            var newer = ServiceExecutionAdapter.specifications(36).stream()
                    .filter(s -> s.name().equals(name)).findFirst().orElseThrow();
            assertEquals(List.of(newer), ServiceExecutionAdapter.alternatives(spec, 35));
        }
        var spec = new ServiceExecutionAdapter.Spec(Fixture.class.getName(), "unbindFinished", "void",
                List.of("android.os.IBinder", "android.content.Intent", "boolean"));
        var loader = getClass().getClassLoader();
        assertEquals(2, ServiceExecutionAdapter.resolve(loader, spec, 35).getParameterCount());
        assertThrows(NoSuchMethodException.class, () -> ServiceExecutionAdapter.resolve(loader, spec, 34));
    }

    @Test public void android16AcceptsTokenBasedCallbacksWithoutMixingDoneOverloads() {
        var newer = ServiceExecutionAdapter.specifications(37);
        int matched = 0;
        for (var spec : ServiceExecutionAdapter.specifications(36)) {
            var alternatives = ServiceExecutionAdapter.alternatives(spec, 36);
            if (spec.name().equals("serviceDoneExecutingLocked") && spec.arguments().get(1).equals("boolean"))
                assertTrue(alternatives.isEmpty());
            if (!spec.arguments().contains("android.content.Intent")) continue;
            assertTrue(spec.name(), alternatives.stream().anyMatch(newer::contains));
            matched++;
        }
        assertEquals(6, matched);
    }

    @Test public void onlySdkBelowSupportedRangeIsRejected() {
        assertFalse(ServiceExecutionAdapter.supported(30));
        assertTrue(ServiceExecutionAdapter.supported(37));
        assertTrue(ServiceExecutionAdapter.supported(100));
        assertFalse(ServiceExecutionAdapter.specifications(37).isEmpty());
        assertFalse(ServiceExecutionAdapter.dispatchCallers(37).isEmpty());
    }

    @Test public void signatureIncludingHostReturnAndArgumentTypesIsExact() throws Exception {
        var method = Fixture.class.getDeclaredMethod("done", Object.class, boolean.class);
        var spec = new ServiceExecutionAdapter.Spec(Fixture.class.getName(), "done", "void",
                List.of("java.lang.Object", "boolean"));
        assertTrue(ServiceExecutionAdapter.matches(method, spec));
        assertFalse(ServiceExecutionAdapter.matches(Fixture.class.getDeclaredMethod("done", Object.class, int.class), spec));
        assertFalse(ServiceExecutionAdapter.matches(method, new ServiceExecutionAdapter.Spec(
                Fixture.class.getName(), "done", "boolean", spec.arguments())));
        assertFalse(ServiceExecutionAdapter.matches(method, new ServiceExecutionAdapter.Spec(
                "other.Host", "done", "void", spec.arguments())));
    }

    static class Fixture {
        void unbindFinished(android.os.IBinder token, android.content.Intent intent) {}
        void done(Object service, boolean flag) {}
        void done(Object service, int flag) {}
    }
}
