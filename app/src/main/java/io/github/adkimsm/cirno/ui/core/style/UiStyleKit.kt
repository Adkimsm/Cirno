package io.github.adkimsm.cirno.ui.core.style

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.adkimsm.cirno.ui.core.feature.AppConfigTarget
import io.github.adkimsm.cirno.ui.core.utils.AppContext

/**
 * 单个 UI 风格插件的总契约。
 *
 * 每个风格（`ui/style/<name>/`）只需按自身设计语言实现主题、主壳层、应用配置页与公共弹窗：
 * - [Theme] 仅提供当前风格自身的 Theme 容器，不要嵌套其他 UI 库的 Theme。
 * - [MainShell] 可直接复用 `rememberSharedNavController` / `SharedNavDisplay`、`MainTab.forActive`、
 *   `MainPagerState`、`NavigationShellBackHandler` 与 `UiViewModels`，也可接入新库自带的导航容器。
 * - 全部 7 个页面的业务状态与操作已收口在 `ui/core/feature/`：
 *   `InfoFeature`、`AppListFeature`、`MonitorFeature`、`SettingsFeature`、
 *   `AppConfigFeature`、`LogFeature`、`AboutFeature`。
 */
interface UiStyleKit {
    val style: UiStyle
    val capabilities: UiStyleCapabilities
    val dialogs: UiDialogKit

    fun showMessage(message: String) = AppContext.showToast(message)

    @Composable
    fun Theme(
        config: UiThemeConfig,
        content: @Composable () -> Unit,
    )

    @Composable
    fun MainShell(
        active: Boolean,
        padding: PaddingValues,
    )

    @Composable
    fun ApplicationConfigScreen(
        target: AppConfigTarget,
        onBack: () -> Unit,
    )
}

val LocalUiStyleKit = staticCompositionLocalOf<UiStyleKit> {
    error("No UiStyleKit provided!")
}
