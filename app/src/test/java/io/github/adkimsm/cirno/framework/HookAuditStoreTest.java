package io.github.adkimsm.cirno.framework;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class HookAuditStoreTest {

    static class SampleTarget {
        SampleTarget(int count) {
        }

        void dispatch(String name, int[] ids) {
        }
    }

    @After
    public void tearDown() {
        HookAuditStore.stopSession();
    }

    @Test
    public void formatExecutableFormatsMethodAndConstructor() throws Exception {
        Method method = SampleTarget.class.getDeclaredMethod("dispatch", String.class, int[].class);
        Constructor<SampleTarget> ctor = SampleTarget.class.getDeclaredConstructor(int.class);

        assertEquals(
                SampleTarget.class.getName() + "#dispatch(java.lang.String, int[])",
                HookAuditStore.formatExecutable(method));
        assertEquals(
                SampleTarget.class.getName() + "#<init>(int)",
                HookAuditStore.formatExecutable(ctor));
        assertEquals(
                SampleTarget.class.getName() + "#<init>",
                HookAuditStore.formatTargetLabel(ctor));
    }

    @Test
    public void formatThrowableUnwrapsInvocationTargetException() {
        Throwable wrapped = new InvocationTargetException(new IllegalStateException("boom"));
        assertEquals("IllegalStateException: boom", HookAuditStore.formatThrowable(wrapped));
    }

    @Test
    public void recordsHookedFailedAndUnhookedAsJsonLines() {
        List<String> lines = new ArrayList<>();
        HookAuditStore.setTestWriter((content, append) -> {
            assertTrue(append);
            lines.add(content.trim());
        });

        HookAuditStore.recordHooked(7, "ANRHook", "com.android.server.am.AnrHelper#appNotResponding",
                "com.android.server.am.AnrHelper#appNotResponding(int)", false);
        HookAuditStore.recordFailed(8, "XiaomiFreezeDenyHook", "com.miui.server.greeze.GreezeManagerService#freeze",
                null, "not_found", "target not found", true);
        HookAuditStore.recordUnhooked(7);

        assertEquals(3, lines.size());

        JsonObject hooked = JsonParser.parseString(lines.get(0)).getAsJsonObject();
        assertEquals("hooked", hooked.get("op").getAsString());
        assertEquals(7, hooked.get("hookId").getAsInt());
        assertEquals("ANRHook", hooked.get("hookClass").getAsString());
        assertFalse(hooked.get("dynamic").getAsBoolean());

        JsonObject failed = JsonParser.parseString(lines.get(1)).getAsJsonObject();
        assertEquals("failed", failed.get("op").getAsString());
        assertEquals(8, failed.get("hookId").getAsInt());
        assertEquals("not_found", failed.get("stage").getAsString());
        assertTrue(failed.get("ignoreError").getAsBoolean());
        assertFalse(failed.has("signature"));

        JsonObject unhooked = JsonParser.parseString(lines.get(2)).getAsJsonObject();
        assertEquals("unhooked", unhooked.get("op").getAsString());
        assertEquals(7, unhooked.get("hookId").getAsInt());
    }

    @Test
    public void systemUiPendingBufferClearsAfterAckAndSwitchesToAppend() {
        HookAuditStore.beginSystemUiSession();
        assertNull(HookAuditStore.peekPendingForSystemUi());

        HookAuditStore.recordHooked(1, "NotificationInteractionHook", "A#b", "A#b()", false);
        HookAuditStore.PendingBatch first = HookAuditStore.peekPendingForSystemUi();
        assertNotNull(first);
        assertFalse(first.append);
        assertTrue(first.payload.contains("\"NotificationInteractionHook\""));

        // New line arrives before first batch is acknowledged.
        HookAuditStore.recordHooked(2, "TileInteractionHook", "C#d", "C#d()", true);
        HookAuditStore.ackPendingForSystemUi(first);

        HookAuditStore.PendingBatch second = HookAuditStore.peekPendingForSystemUi();
        assertNotNull(second);
        assertTrue(second.append);
        assertFalse(second.payload.contains("\"NotificationInteractionHook\""));
        assertTrue(second.payload.contains("\"TileInteractionHook\""));

        HookAuditStore.ackPendingForSystemUi(second);
        assertNull(HookAuditStore.peekPendingForSystemUi());
    }
}
