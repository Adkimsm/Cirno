package io.github.adkimsm.cirno.ui.core.style

import androidx.annotation.StringRes
import io.github.adkimsm.cirno.R

/**
 * 已注册的 UI 风格枚举。
 * [id] 会持久化到 `UiPrefs`（SharedPreferences），新增风格请追加新 id，不要修改或复用已有值。
 */
enum class UiStyle(
    val id: Int,
    @param:StringRes val labelRes: Int,
) {
    MIUIX(0, R.string.ui_style_miuix),
    MATERIAL(1, R.string.ui_style_material),
    ;

    companion object {
        fun fromId(id: Int): UiStyle = entries.firstOrNull { it.id == id } ?: MIUIX
    }
}
