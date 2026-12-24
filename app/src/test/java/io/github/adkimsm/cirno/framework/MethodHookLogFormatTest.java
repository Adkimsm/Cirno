package io.github.adkimsm.cirno.framework;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class MethodHookLogFormatTest {
    @Test
    public void hookedMessageUsesParameterCountInsteadOfTypeList() {
        assertEquals(
                "com.android.server.am.ActivityManagerService#broadcastIntentLocked (12参) -> 成功Hook完毕!",
                MethodHook.formatHookedMessage(
                        "com.android.server.am.ActivityManagerService#broadcastIntentLocked", 12));
        assertEquals(
                "com.android.server.wm.ActivityTaskManagerService#updateActivityUsageStats (2参) -> 成功Hook完毕!",
                MethodHook.formatHookedMessage(
                        "com.android.server.wm.ActivityTaskManagerService#updateActivityUsageStats", 2));
    }
}
