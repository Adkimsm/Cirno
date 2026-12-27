package io.github.adkimsm.cirno.ui.app

import io.github.adkimsm.cirno.ui.core.style.UiStyle
import io.github.adkimsm.cirno.ui.core.style.UiStyleKit
import io.github.adkimsm.cirno.ui.style.material.MaterialStyleKit
import io.github.adkimsm.cirno.ui.style.miuix.MiuixStyleKit

/**
 * UI 风格插件唯一注册表。
 *
 * ui side 按三层隔离组织：
 * - `ui/app`：应用装配与本注册表（唯一允许引用具体风格实现类的位置）。
 * - `ui/core`：风格无关的契约、导航、公共弹窗分发、7 个业务 Feature 状态层、ViewModel 与仓库；
 *   除 `SharedNavDisplay`（隔离 miuix-nav）与 `AdaptiveUtils` 外，禁止引入具体 UI 库依赖。
 * - `ui/style/<name>`：各 UI 风格自包含实现；风格之间互不引用，且禁止反向引用 Activity。
 *
 * 接入新 UI 库的步骤（无需改动 `App`、Activity、`ui/core` 或现有风格）：
 * 1. 在 `strings.xml` / `values-zh-rCN/strings.xml` 添加风格名，并在 [UiStyle] 追加新枚举项（勿复用旧 id）。
 * 2. 新建 `ui/style/<name>/`，实现 [UiStyleKit] 与 `UiDialogKit`，页面直接消费 `ui/core/feature/` 下各 Feature。
 * 3. 在下方 [kitFor] 的穷举 `when` 中注册新 Kit。
 */
object StyleRegistry {
    fun kitFor(style: UiStyle): UiStyleKit = when (style) {
        UiStyle.MIUIX -> MiuixStyleKit
        UiStyle.MATERIAL -> MaterialStyleKit
    }
}
