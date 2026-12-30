package io.github.adkimsm.cirno.framework;

import com.google.gson.JsonObject;

import org.apache.commons.io.FileUtils;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.threads.Handlers;

/**
 * File-backed, zero-resident-memory audit writer for hooked/failed methods.
 *
 * <ul>
 *   <li>In {@code system_server}, events are appended directly to
 *       {@code /data/system/Cirno/log/hook_audit_system_server.jsonl} on {@link Handlers#log}.</li>
 *   <li>In {@code com.android.systemui}, events are temporarily buffered only until
 *       {@code SystemUiInteractionClient} forwards them via {@code IHookInteractionService}
 *       to {@code system_server}, which immediately writes them to
 *       {@code /data/system/Cirno/log/hook_audit_systemui.jsonl}.</li>
 * </ul>
 */
public final class HookAuditStore {
    public static final String SYSTEM_SERVER_AUDIT_FILE = "hook_audit_system_server.jsonl";
    public static final String SYSTEM_UI_AUDIT_FILE = "hook_audit_systemui.jsonl";
    public static final int MAX_SYSTEM_UI_PAYLOAD_BYTES = 256 * 1024;
    private static final int MAX_PENDING_CHARS = 128 * 1024;

    private enum Mode {
        NONE,
        SYSTEM_SERVER,
        SYSTEM_UI,
        TEST_SINK
    }

    interface TestWriter {
        void write(String content, boolean append);
    }

    public static final class PendingBatch {
        public final String payload;
        public final boolean append;
        final int charLength;

        PendingBatch(String payload, boolean append, int charLength) {
            this.payload = payload;
            this.append = append;
            this.charLength = charLength;
        }
    }

    private static final AtomicInteger HOOK_ID_SEQ = new AtomicInteger(1);
    private static final Object LOCK = new Object();
    private static volatile Mode mode = Mode.NONE;
    private static volatile TestWriter testWriter;
    private static StringBuilder systemUiPending;
    private static boolean systemUiFirstFlush = true;

    private HookAuditStore() {
    }

    public static int nextHookId() {
        return HOOK_ID_SEQ.getAndIncrement();
    }

    public static void beginSystemServerSession() {
        synchronized (LOCK) {
            systemUiPending = null;
            systemUiFirstFlush = true;
            testWriter = null;
            mode = Mode.SYSTEM_SERVER;
        }
        postWriteFile(new File(GlobalVars.LOG_DIR, SYSTEM_SERVER_AUDIT_FILE), "", false);
    }

    public static void beginSystemUiSession() {
        synchronized (LOCK) {
            systemUiPending = null;
            systemUiFirstFlush = true;
            testWriter = null;
            mode = Mode.SYSTEM_UI;
        }
    }

    public static void stopSession() {
        synchronized (LOCK) {
            mode = Mode.NONE;
            testWriter = null;
            systemUiPending = null;
            systemUiFirstFlush = true;
        }
    }

    static void setTestWriter(TestWriter writer) {
        synchronized (LOCK) {
            systemUiPending = null;
            systemUiFirstFlush = true;
            testWriter = writer;
            mode = writer == null ? Mode.NONE : Mode.TEST_SINK;
        }
    }

    public static void recordHooked(int hookId, String hookClass, String target,
                                    String signature, boolean dynamic) {
        if (mode == Mode.NONE) return;
        JsonObject obj = new JsonObject();
        obj.addProperty("op", "hooked");
        obj.addProperty("hookId", hookId);
        obj.addProperty("hookClass", hookClass);
        obj.addProperty("target", target);
        obj.addProperty("signature", signature);
        obj.addProperty("dynamic", dynamic);
        emitLine(obj.toString());
    }

    public static void recordFailed(int hookId, String hookClass, String target, String signature,
                                    String stage, String reason, boolean ignoreError) {
        if (mode == Mode.NONE) return;
        JsonObject obj = new JsonObject();
        obj.addProperty("op", "failed");
        obj.addProperty("hookId", hookId);
        obj.addProperty("hookClass", hookClass);
        obj.addProperty("target", target);
        if (signature != null) {
            obj.addProperty("signature", signature);
        }
        obj.addProperty("stage", stage);
        obj.addProperty("reason", reason);
        obj.addProperty("ignoreError", ignoreError);
        emitLine(obj.toString());
    }

    public static void recordUnhooked(int hookId) {
        if (mode == Mode.NONE) return;
        JsonObject obj = new JsonObject();
        obj.addProperty("op", "unhooked");
        obj.addProperty("hookId", hookId);
        emitLine(obj.toString());
    }

    public static PendingBatch peekPendingForSystemUi() {
        synchronized (LOCK) {
            if (mode != Mode.SYSTEM_UI || systemUiPending == null || systemUiPending.length() == 0) {
                return null;
            }
            String payload = systemUiPending.toString();
            return new PendingBatch(payload, !systemUiFirstFlush, payload.length());
        }
    }

    public static void ackPendingForSystemUi(PendingBatch batch) {
        if (batch == null) return;
        synchronized (LOCK) {
            if (mode != Mode.SYSTEM_UI) return;
            systemUiFirstFlush = false;
            if (systemUiPending == null) return;
            if (batch.charLength >= systemUiPending.length()) {
                systemUiPending = null;
            } else if (batch.charLength > 0) {
                systemUiPending.delete(0, batch.charLength);
            }
        }
    }

    public static void writeSystemUiAudit(String payload, boolean append) {
        if (payload == null || payload.isEmpty()) return;
        if (payload.getBytes(StandardCharsets.UTF_8).length > MAX_SYSTEM_UI_PAYLOAD_BYTES) return;
        postWriteFile(new File(GlobalVars.LOG_DIR, SYSTEM_UI_AUDIT_FILE), payload, append);
    }

    public static String formatTargetLabel(Executable executable) {
        if (executable == null) return "unknown";
        String name = executable instanceof Constructor<?> ? "<init>" : executable.getName();
        return executable.getDeclaringClass().getName() + "#" + name;
    }

    public static String formatExecutable(Executable executable) {
        if (executable == null) return null;
        StringBuilder sb = new StringBuilder(formatTargetLabel(executable));
        sb.append('(');
        Class<?>[] params = executable.getParameterTypes();
        for (int i = 0; i < params.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(params[i].getTypeName());
        }
        sb.append(')');
        return sb.toString();
    }

    public static String formatThrowable(Throwable throwable) {
        if (throwable == null) return "unknown error";
        Throwable current = throwable;
        while (current instanceof java.lang.reflect.InvocationTargetException
                || current instanceof io.github.adkimsm.cirno.reflect.CakeReflection.InvocationTargetError) {
            Throwable cause = current instanceof java.lang.reflect.InvocationTargetException
                    ? ((java.lang.reflect.InvocationTargetException) current).getTargetException()
                    : current.getCause();
            if (cause == null || cause == current) break;
            current = cause;
        }
        String detail = current.getClass().getSimpleName();
        String message = current.getMessage();
        if (message != null && !message.isEmpty()) {
            detail += ": " + message;
        }
        return detail;
    }

    private static void emitLine(String jsonLine) {
        Mode current = mode;
        if (current == Mode.SYSTEM_SERVER) {
            postWriteFile(new File(GlobalVars.LOG_DIR, SYSTEM_SERVER_AUDIT_FILE), jsonLine + "\n", true);
        } else if (current == Mode.SYSTEM_UI) {
            synchronized (LOCK) {
                if (mode != Mode.SYSTEM_UI) return;
                if (systemUiPending == null) {
                    systemUiPending = new StringBuilder(512);
                }
                if (systemUiPending.length() + jsonLine.length() + 1 <= MAX_PENDING_CHARS) {
                    systemUiPending.append(jsonLine).append('\n');
                }
            }
        } else if (current == Mode.TEST_SINK) {
            TestWriter writer = testWriter;
            if (writer != null) {
                writer.write(jsonLine + "\n", true);
            }
        }
    }

    private static void postWriteFile(File file, String content, boolean append) {
        try {
            Handlers.log.post(() -> {
                try {
                    FileUtils.write(file, content, StandardCharsets.UTF_8, append);
                } catch (IOException ignored) {
                    // Audit persistence must never interfere with hook execution.
                }
            });
        } catch (Throwable ignored) {
        }
    }
}
