package io.github.adkimsm.cirno.log;

import org.junit.Test;

public class DiagnosticsTest {
    @Test public void unavailableAndroidRuntimeCannotEscapeDiagnosticBoundary() {
        // Local JVM Android methods throw "not mocked"; observers must still keep their result.
        var error = new IllegalStateException("original evidence failure");
        Diagnostics.warn("capture", error);
        Diagnostics.warn("recovery", "target user=0", error);
        Diagnostics.warnUi("ui snapshot", error);
    }
}
