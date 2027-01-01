package io.github.adkimsm.cirno.ui.core.feature

import io.github.adkimsm.cirno.configs.settings.GlobalSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class ReKernelSettingsTest {
    @Test
    fun bothBinderImplementationsKeepExistingBackendSettings() {
        for ((label, value) in listOf(
            "Re-Kernel Kernel" to GlobalSettings.HOOK_TYPE_REKERNEL,
            "Re-Kernel eBPF" to GlobalSettings.HOOK_TYPE_REKERNEL_EBPF,
        )) {
            assertEquals(value, hookTypeValue(label))
            assertEquals("$label (C / Rust Binder)", hookTypeLabel(label))
            assertEquals(hookTypeLabel(value), hookTypeLabel(label))
            assertEquals(value, hookTypeValue(hookTypeLabel(label)))
        }
    }
}
