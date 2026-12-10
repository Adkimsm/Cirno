package nep.timeline.cirno.services;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class ServiceExecutionAdapterTest {
    @Test public void sdkFamiliesHaveExplicitContractsAndNewerVersionsReuseLatestBranch() {
        String service = ServiceExecutionAdapter.AM + "ServiceRecord";
        for (int sdk = 31; sdk <= 38; sdk++) {
            var specs = ServiceExecutionAdapter.specifications(sdk);
            var bump = specs.getFirst();
            assertEquals(sdk >= 35 ? "void" : "boolean", bump.result());
            assertEquals(sdk >= 37 ? List.of(service, "boolean", "java.lang.String", "int", "boolean", "int")
                    : sdk >= 35 ? List.of(service, "boolean", "java.lang.String", "int", "boolean")
                    : List.of(service, "boolean", "java.lang.String", sdk == 34 ? "int" : "java.lang.String"), bump.arguments());
            var unbind = specs.stream().filter(s -> s.name().equals("unbindFinishedLocked")).findFirst().orElseThrow();
            assertEquals(sdk >= 36 ? List.of(service, "android.content.Intent")
                    : List.of(service, "android.content.Intent", "boolean"), unbind.arguments());
            assertEquals(2L, specs.stream().filter(s -> s.name().equals("serviceDoneExecutingLocked")).count());
            assertEquals(sdk >= 35, specs.stream().anyMatch(s -> s.name().equals("scheduleServiceTimeoutIfNeededLocked")));
            var direct = ServiceExecutionAdapter.dispatchCallers(sdk);
            assertEquals(sdk >= 35 ? "int" : "void", direct.stream().filter(s -> s.name().equals("removeConnectionLocked")).findFirst().orElseThrow().result());
        }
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
        void done(Object service, boolean flag) {}
        void done(Object service, int flag) {}
    }
}
