package io.github.adkimsm.cirno.utils;

import io.github.adkimsm.cirno.CommonConstants;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.policy.FreezeExemption;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.handlers.NotificationExemptionHandler;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.AudioPlaybackEvidence;

public class FreezeExemptionChecker {
    /**
     * 检查应用是否豁免于冻结。
     * 返回豁免原因，null 表示应被冻结。
     *
     * 优先级：已冻结 → 等待通知 → 前台 → 黑名单(不豁免) → 无障碍 → 白名单 → 输入法 → 自动填充 → 通行密钥 → 系统应用 → 内建白名单 → 能力豁免
     */
    public static FreezeExemption check(AppRecord appRecord) {
        if (appRecord == null || appRecord.isFrozen()) {
            return null;
        }

        AppState appState = appRecord.getAppState();
        String pkg = appRecord.getPackageName();
        int userId = appRecord.getUserId();

        if (appState != null && appState.isWaitingNotification()) {
            return FreezeExemption.WAITING_PUSH_RESPONSE;
        }

        if (appState != null && appState.isVisible()) {
            return FreezeExemption.VISIBLE;
        }

        if (AppConfigs.isBlackApp(pkg, userId)) {
            return null;
        }

        if (AccessibilityServiceData.isEnabledAccessibilityApp(pkg)) {
            return FreezeExemption.ACCESSIBILITY;
        }

        if (AppConfigs.isWhiteApp(pkg, userId)) {
            return FreezeExemption.WHITELIST;
        }

        if (InputMethodData.isCurrentInputMethod(appRecord)) {
            return FreezeExemption.INPUT;
        }

        if (AutofillData.hasActiveSession(appRecord)) {
            Log.d("冻结豁免命中 AUTOFILL app=" + appRecord.getPackageNameWithUser());
            return FreezeExemption.AUTOFILL;
        }

        if (CredentialData.hasActiveSession(appRecord)) {
            Log.d("冻结豁免命中 CREDENTIAL app=" + appRecord.getPackageNameWithUser());
            return FreezeExemption.CREDENTIAL;
        }

        if (PKGUtils.isSystemApp(appRecord.getApplicationInfo())) {
            return FreezeExemption.SYSTEM;
        }

        if (CommonConstants.isWhitelistApps(pkg)) {
            return FreezeExemption.WHITELIST;
        }

        if (NotificationExemptionHandler.isExempt(pkg, userId)) {
            return FreezeExemption.ONGOING_NOTIFICATION;
        }

        if (appState != null) {
            if (AppConfigs.isBackgroundPlayAllowed(pkg, userId)
                    && AudioPlaybackEvidence.isAudioExempt(appRecord)) {
                return FreezeExemption.AUDIO;
            }
            if (AppConfigs.isLocationUseAllowed(pkg, userId)
                    && io.github.adkimsm.cirno.services.LocationEvidence.isExempt(appRecord)) {
                return FreezeExemption.LOCATION;
            }
            if (io.github.adkimsm.cirno.services.RecordingEvidence.isExempt(appRecord)) {
                return FreezeExemption.RECORDING;
            }
            if (appState.isCamera()) {
                return FreezeExemption.CAMERA;
            }
            if (appState.isOverlay()) {
                return FreezeExemption.OVERLAY;
            }
            if (appState.isVpn()) {
                return FreezeExemption.VPN;
            }
            if (AppConfigs.isNetworkSpeedAllowed(pkg, userId) && appState.isNetworkActive()) {
                return FreezeExemption.NETWORK_SPEED;
            }
        }

        return null;
    }
}
