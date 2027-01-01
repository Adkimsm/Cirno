package io.github.adkimsm.cirno.master;

import android.os.Build;

import io.github.adkimsm.cirno.configs.ConfigFileObserver;
import io.github.adkimsm.cirno.framework.HookAuditStore;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.handlers.NotificationExemptionHandler;
import io.github.adkimsm.cirno.hooks.android.activity.ActivityManagerServiceHook;
import io.github.adkimsm.cirno.hooks.android.activity.ActivityManagerSystemReadyHook;
import io.github.adkimsm.cirno.hooks.android.activity.ActivityStatsHook;
import io.github.adkimsm.cirno.hooks.android.activity.ServiceExecutionHook;
import io.github.adkimsm.cirno.hooks.android.activity.LauncherShortcutHook;
import io.github.adkimsm.cirno.hooks.android.activity.NecessaryServiceBindingHook;
import io.github.adkimsm.cirno.hooks.android.activity.QuietProfileContinuationHook;
import io.github.adkimsm.cirno.hooks.android.alarms.AlarmManagerService;
import io.github.adkimsm.cirno.hooks.android.anr.ANRErrorStateHook;
import io.github.adkimsm.cirno.hooks.android.anr.ANRHelperHooks;
import io.github.adkimsm.cirno.hooks.android.anr.ANRHook;
import io.github.adkimsm.cirno.hooks.android.audio.AudioStateHook;
import io.github.adkimsm.cirno.hooks.android.audio.PlayerBanHook;
import io.github.adkimsm.cirno.hooks.android.audio.SendMediaButtonHook;
import io.github.adkimsm.cirno.hooks.android.autofill.AutofillManagerServiceImplHook;
import io.github.adkimsm.cirno.hooks.android.autofill.AutofillSessionRemoveHook;
import io.github.adkimsm.cirno.hooks.android.camera.CameraBinderDiedHook;
import io.github.adkimsm.cirno.hooks.android.camera.CameraStateHook;
import io.github.adkimsm.cirno.hooks.android.window.WindowAddHook;
import io.github.adkimsm.cirno.hooks.android.window.WindowAppOpVisibilityHook;
import io.github.adkimsm.cirno.hooks.android.window.WindowRemoveHook;
import io.github.adkimsm.cirno.hooks.android.window.WindowViewVisibilityHook;
import io.github.adkimsm.cirno.hooks.android.window.WindowAppOpStateInitHook;
import io.github.adkimsm.cirno.hooks.android.credentials.CredentialManagerServiceImplHook;
import io.github.adkimsm.cirno.hooks.android.credentials.CredentialRequestSessionFinishHook;
import io.github.adkimsm.cirno.hooks.android.freeze.FreezeHookManager;
import io.github.adkimsm.cirno.hooks.android.optimizer.CacheEnableFreezerHook;
import io.github.adkimsm.cirno.hooks.android.optimizer.CacheUseFreezerHook;
import io.github.adkimsm.cirno.hooks.android.provider.ContentProviderAcquireHook;
import io.github.adkimsm.cirno.services.MonitorBinderHub;
import io.github.adkimsm.cirno.services.BackgroundStartProtection;
import io.github.adkimsm.cirno.services.BackgroundStartRuntime;
import io.github.adkimsm.cirno.services.AudioPlaybackEvidence;
import io.github.adkimsm.cirno.services.MediaControlRecovery;
import io.github.adkimsm.cirno.services.NetworkSpeedMonitor;
import io.github.adkimsm.cirno.services.NetworkStateMonitor;
import io.github.adkimsm.cirno.services.NkBinderService;
import io.github.adkimsm.cirno.services.OomAdjService;
import io.github.adkimsm.cirno.rekernel.ReKernel;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.hooks.android.broadcast.AutostartBlockHook;
import io.github.adkimsm.cirno.hooks.android.broadcast.BroadcastDeliveryHook;
import io.github.adkimsm.cirno.hooks.android.broadcast.BroadcastIntentHook;
import io.github.adkimsm.cirno.hooks.android.broadcast.BroadcastSkipHook;
import io.github.adkimsm.cirno.hooks.android.broadcast.InteractionBroadcastHook;
import io.github.adkimsm.cirno.hooks.android.network.NetworkManagerHook;
import io.github.adkimsm.cirno.hooks.android.input.InputMethodManagerService;
import io.github.adkimsm.cirno.hooks.android.location.ListenerRegisterHook;
import io.github.adkimsm.cirno.hooks.android.location.ListenerUnregisterHook;
import io.github.adkimsm.cirno.hooks.android.location.ProviderRegistrationHook;
import io.github.adkimsm.cirno.services.LocationEvidence;
import io.github.adkimsm.cirno.hooks.android.notification.NotificationHook;
import io.github.adkimsm.cirno.hooks.android.notification.NotificationCancellationHook;
import io.github.adkimsm.cirno.hooks.android.notification.NotificationSystemUpdateHook;
import io.github.adkimsm.cirno.hooks.android.notification.registerDismissedByUser;
import io.github.adkimsm.cirno.hooks.android.notification.registerPostedByAppHook;
import io.github.adkimsm.cirno.hooks.android.notification.registerRemovedByAppHook;
import io.github.adkimsm.cirno.hooks.android.notification.registerUpdatedByAppHook;
import io.github.adkimsm.cirno.hooks.android.oom.ProcessListOomAdjHook;
import io.github.adkimsm.cirno.hooks.android.process.ProcessAddHook;
import io.github.adkimsm.cirno.hooks.android.process.ProcessRemoveHook;
import io.github.adkimsm.cirno.hooks.android.recorder.RecorderEventHook;
import io.github.adkimsm.cirno.hooks.android.recorder.ReleaseRecorderHook;
import io.github.adkimsm.cirno.hooks.android.signal.KillProcessGroupHook;
import io.github.adkimsm.cirno.hooks.android.signal.SendSignalHook;
import io.github.adkimsm.cirno.hooks.android.signal.SendSignalQuietHook;
import io.github.adkimsm.cirno.hooks.android.vpn.VpnStateHook;
import io.github.adkimsm.cirno.hooks.android.wakelock.WakeLockHook;
import io.github.adkimsm.cirno.hooks.android.battery.DeviceIdleStartHook;
import io.github.adkimsm.cirno.hooks.android.battery.DeviceIdleBootPhaseHook;
import io.github.adkimsm.cirno.hooks.android.battery.DeviceIdleWhitelistUpdateHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.utils.SystemChecker;
import io.github.adkimsm.cirno.binder.HookInteractionService;
import io.github.adkimsm.cirno.hooks.android.activity.ActivityStartGateHook;
import io.github.adkimsm.cirno.hooks.android.activity.ServiceStartGateHook;
import io.github.adkimsm.cirno.hooks.android.intent.PendingIntentDispatchHook;

public class AndroidHooks {
    private static ConfigFileObserver sFileObserver;
    private static ServiceExecutionHook sServiceExecutionHook;
    private static SendMediaButtonHook sSendMediaButtonHook;
    private static volatile PendingIntentDispatchHook sPendingIntentDispatchHook;
    private static volatile ActivityStartGateHook sActivityStartGateHook;
    private static volatile ServiceStartGateHook sServiceStartGateHook;
    private static LauncherShortcutHook sLauncherShortcutHook;
    private static NecessaryServiceBindingHook sNecessaryServiceBindingHook;
    private static volatile InteractionBroadcastHook sInteractionBroadcastHook;
    private static QuietProfileContinuationHook sQuietProfileContinuationHook;
    private static volatile io.github.adkimsm.cirno.hooks.android.activity.TileWindowTokenHook sTileWindowTokenHook;
    private static volatile boolean runtimeRecovered;

    /** Runtime records/configuration must be restored before a client can enable enforcement. */
    public static void completeComponentStartRecovery() {
        runtimeRecovered = true;
        HookInteractionService.refreshReadiness();
    }

    public static boolean componentStartDependenciesReady() {
        return runtimeRecovered && canTrackNotificationService() && canTrackNotificationBroadcast()
                && canTrackTileClick()
                && sLauncherShortcutHook != null && sLauncherShortcutHook.isOperational()
                && sNecessaryServiceBindingHook != null && sNecessaryServiceBindingHook.isOperational()
                && sQuietProfileContinuationHook != null && sQuietProfileContinuationHook.isOperational()
                && sServiceExecutionHook != null && sServiceExecutionHook.isOperational()
                && sSendMediaButtonHook != null && sSendMediaButtonHook.canAuthorizeInput();
    }

    public static boolean canTrackNotificationActivity() {
        var dispatch = sPendingIntentDispatchHook;
        var activity = sActivityStartGateHook;
        return dispatch != null && dispatch.isOperational() && activity != null && activity.isOperational();
    }

    public static boolean canTrackNotificationService() {
        var service = sServiceStartGateHook;
        return canTrackNotificationActivity() && service != null && service.isOperational();
    }

    public static boolean canTrackTileBinding() {
        var service = sServiceStartGateHook;
        return service != null && service.isOperational();
    }

    public static boolean canTrackTileClick() {
        var window = sTileWindowTokenHook;
        return canTrackTileBinding() && window != null && window.isOperational();
    }

    public static boolean canTrackNotificationBroadcast() {
        var broadcast = sInteractionBroadcastHook;
        return canTrackNotificationActivity() && broadcast != null && broadcast.isOperational();
    }

    public static void invalidateInteractionOrigins() {
        var activity = sActivityStartGateHook;
        if (activity != null) activity.invalidateOrigins();
    }

    public static void start(ClassLoader classLoader) {
        io.github.adkimsm.cirno.binder.CirnoBinderService.start();
        HookAuditStore.beginSystemServerSession();
        BackgroundStartRuntime.beginInstallation();
        runtimeRecovered = false;
        AudioPlaybackEvidence.start();
        MediaControlRecovery.start();
        LocationEvidence.start(Build.VERSION.SDK_INT);
        io.github.adkimsm.cirno.services.RecordingEvidence.start();
        io.github.adkimsm.cirno.handlers.OverlayHandler.start();

        // Config
        sFileObserver = new ConfigFileObserver();
        sFileObserver.startWatching();

        // ANR
        boolean samsungAndroid17 = SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37;
        if (!samsungAndroid17)
            new ANRHook(classLoader).install();
        MethodHook anrDispatch = new ANRErrorStateHook(classLoader);
        anrDispatch.install();
        // One UI's AnrConsumerThread calls ProcessErrorStateRecord directly.
        if (samsungAndroid17 && !anrDispatch.isHooked())
            new ANRHook(classLoader).install();
        new ANRHelperHooks(classLoader).install();
        // Signal
        new SendSignalHook(classLoader).install();
        new SendSignalQuietHook(classLoader).install();
        new KillProcessGroupHook(classLoader).install();
        // Audio
        new AudioStateHook(classLoader).install();
        new PlayerBanHook(classLoader).install();
        sSendMediaButtonHook = new SendMediaButtonHook(classLoader);
        sSendMediaButtonHook.install();
        // Location
        new ListenerRegisterHook(classLoader).install();
        new ListenerUnregisterHook(classLoader).install();
        new ProviderRegistrationHook(classLoader).install();
        // InputMethod
        new InputMethodManagerService(classLoader).install();
        // Autofill
        new AutofillManagerServiceImplHook(classLoader).install();
        new AutofillSessionRemoveHook(classLoader).install();
        // Credential
        new CredentialManagerServiceImplHook(classLoader).install();
        new CredentialRequestSessionFinishHook(classLoader).install();
        // Network
        new NetworkManagerHook(classLoader).install();
        // Alarms
        new AlarmManagerService(classLoader).install();
        // Broadcast
        new BroadcastIntentHook(classLoader).install();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM)
            new BroadcastDeliveryHook(classLoader).install();
        else
            new BroadcastSkipHook(classLoader).install();
        new AutostartBlockHook(classLoader).install();
        // WakeLock
        new WakeLockHook(classLoader).install();
        new DeviceIdleStartHook(classLoader).install();
        new DeviceIdleBootPhaseHook(classLoader).install();
        new DeviceIdleWhitelistUpdateHook(classLoader).install();
        // Activity
        new ActivityManagerServiceHook(classLoader).install();
        sServiceExecutionHook = new ServiceExecutionHook(classLoader);
        sServiceExecutionHook.install();
        new ActivityManagerSystemReadyHook(classLoader).install();
        new ActivityStatsHook(classLoader).install();
        // ContentProvider
        new ContentProviderAcquireHook(classLoader).install();
        // Process
        new ProcessAddHook(classLoader).install();
        new ProcessRemoveHook(classLoader).install();
        OomAdjService.init(classLoader);
        new ProcessListOomAdjHook(classLoader).install();
        // Optimizer
        new CacheEnableFreezerHook(classLoader).install();
        new CacheUseFreezerHook(classLoader).install();

        // Freeze hooks (Millet/Hans/ReKernel/NkBinder)
        new FreezeHookManager(classLoader).start(classLoader);

        // Recorder
        MethodHook recorderEvent = new RecorderEventHook(classLoader);
        MethodHook recorderRelease = new ReleaseRecorderHook(classLoader);
        recorderEvent.install();
        recorderRelease.install();
        MethodHook recordingMonitor = new io.github.adkimsm.cirno.hooks.android.recorder.RecordingMonitorHook(classLoader);
        if (recorderEvent.isHooked() && recorderRelease.isHooked()) recordingMonitor.install();
        if (Build.VERSION.SDK_INT <= 36 && !recordingMonitor.isHooked()) {
            Log.w("录音生命周期 Hook 不完整，停用录音冻结豁免");
            recorderEvent.unhook();
            recorderRelease.unhook();
        }
        // Camera
        new CameraStateHook(classLoader).install();
        new CameraBinderDiedHook(classLoader).install();
        // Overlay
        new WindowAddHook(classLoader).install();
        new WindowRemoveHook(classLoader).install();
        new WindowAppOpVisibilityHook(classLoader).install();
        new WindowAppOpStateInitHook(classLoader).install();
        new WindowViewVisibilityHook(classLoader).install();
        // Vpn
        new VpnStateHook(classLoader).install();
        // Intent
        boolean componentStartsSupported = Build.VERSION.SDK_INT >= 31;
        // PendingIntent creation is not evidence that its creator is the dispatch target.
        // Install exact-target recovery in both builds; installation is not gate activation.
        if (componentStartsSupported) {
            io.github.adkimsm.cirno.services.ComponentStartRecovery.start();
            sPendingIntentDispatchHook = new PendingIntentDispatchHook(classLoader);
            sPendingIntentDispatchHook.install();
            if (sPendingIntentDispatchHook.isOperational()) {
                // Installing adapters is not an activation decision. The user interaction and
                // tile dependencies must be verified before this runtime becomes READY.
                sActivityStartGateHook = new ActivityStartGateHook(classLoader);
                sActivityStartGateHook.install();
                sServiceStartGateHook = new ServiceStartGateHook(classLoader);
                sServiceStartGateHook.install();
                if (sServiceStartGateHook.isOperational()) {
                    sTileWindowTokenHook = new io.github.adkimsm.cirno.hooks.android.activity.TileWindowTokenHook(classLoader);
                    sTileWindowTokenHook.install();
                    sNecessaryServiceBindingHook = new NecessaryServiceBindingHook(classLoader);
                    sNecessaryServiceBindingHook.install();
                }
                sInteractionBroadcastHook = new InteractionBroadcastHook(classLoader);
                sInteractionBroadcastHook.install();
                if (sActivityStartGateHook.isOperational()) {
                    sQuietProfileContinuationHook = new QuietProfileContinuationHook(classLoader);
                    sQuietProfileContinuationHook.install();
                    sLauncherShortcutHook = new LauncherShortcutHook(classLoader);
                    sLauncherShortcutHook.install();
                }
            }
        }
        // Notification
        new NotificationHook(classLoader).install();
        MethodHook posted = new registerPostedByAppHook(classLoader);
        MethodHook updated = new registerUpdatedByAppHook(classLoader);
        MethodHook cancelled = new NotificationCancellationHook(classLoader);
        MethodHook systemUpdated = new NotificationSystemUpdateHook(classLoader);
        posted.install();
        updated.install();
        if (samsungAndroid17) cancelled.install();
        // On One UI both usage-stat updates are inlined into cancelNotificationLocked.
        if (!samsungAndroid17 || !cancelled.isHooked()) {
            new registerDismissedByUser(classLoader).install();
            new registerRemovedByAppHook(classLoader).install();
        }
        if (!samsungAndroid17) cancelled.install();
        systemUpdated.install();
        if (posted.isHooked() && updated.isHooked() && cancelled.isHooked() && systemUpdated.isHooked()) {
            NotificationExemptionHandler.configure(classLoader);
        } else {
            Log.w("通知生命周期 Hook 不完整，停用常驻通知冻结豁免");
        }

        // Activation is published by the interaction endpoint only after runtime recovery and
        // a current, authenticated SystemUI session reports all required sources installed.
    }

    public static void stopForHotReload() {
        long backgroundStartEpoch = BackgroundStartRuntime.beginStopping();
        runtimeRecovered = false;
        HookInteractionService.stopForHotReload();
        if (sTileWindowTokenHook != null) {
            sTileWindowTokenHook.unhook();
            sTileWindowTokenHook = null;
        }
        if (sQuietProfileContinuationHook != null) {
            sQuietProfileContinuationHook.unhook();
            sQuietProfileContinuationHook = null;
        }
        if (sNecessaryServiceBindingHook != null) {
            sNecessaryServiceBindingHook.unhook();
            sNecessaryServiceBindingHook = null;
        }
        if (sInteractionBroadcastHook != null) {
            sInteractionBroadcastHook.unhook();
            sInteractionBroadcastHook = null;
        }
        if (sLauncherShortcutHook != null) {
            sLauncherShortcutHook.unhook();
            sLauncherShortcutHook = null;
        }
        if (sActivityStartGateHook != null) {
            sActivityStartGateHook.invalidateOrigins();
            sActivityStartGateHook.unhook();
            sActivityStartGateHook = null;
        }
        if (sServiceStartGateHook != null) {
            sServiceStartGateHook.unhook();
            sServiceStartGateHook = null;
        }
        if (sPendingIntentDispatchHook != null) {
            sPendingIntentDispatchHook.unhook();
            sPendingIntentDispatchHook = null;
        }
        if (sSendMediaButtonHook != null) {
            sSendMediaButtonHook.unhook();
            sSendMediaButtonHook = null;
        }
        MediaControlRecovery.stopForHotReload();
        io.github.adkimsm.cirno.services.ComponentStartRecovery.stop();
        LocationEvidence.stopForHotReload();
        io.github.adkimsm.cirno.services.RecordingEvidence.stopForHotReload();
        if (sServiceExecutionHook != null) {
            sServiceExecutionHook.unhook();
            sServiceExecutionHook = null;
        }
        BackgroundStartProtection.clear();
        AudioPlaybackEvidence.stopForHotReload();
        try {
            if (sFileObserver != null) {
                sFileObserver.stopWatching();
                sFileObserver = null;
            }
        } catch (Throwable ignored) {
        }
        ConfigFileObserver.cancelPendingReload();
        io.github.adkimsm.cirno.services.FreezerService.resetVendorNetworkMonitorState();
        NotificationExemptionHandler.stopForHotReload();
        io.github.adkimsm.cirno.handlers.OverlayHandler.stopForHotReload();
        io.github.adkimsm.cirno.hooks.android.activity.ActivityStatsHook.clearAll();
        NetworkStateMonitor.stopForHotReload();
        NetworkSpeedMonitor.stopForHotReload();
        io.github.adkimsm.cirno.binder.CirnoBinderService.stopForHotReload();
        MonitorBinderHub.stopForHotReload();
        io.github.adkimsm.cirno.services.BatteryOptimizationService.stopForHotReload();
        NkBinderService.stop();
        ReKernel.stop();
        HookAuditStore.stopSession();
        Handlers.shutdownForHotReload();
        OomAdjService.stopForHotReload();
        io.github.adkimsm.cirno.services.ProcessService.clearForHotReload();
        io.github.adkimsm.cirno.services.AppService.clearRecords();
        io.github.adkimsm.cirno.configs.policy.PolicyKey.clearForHotReload();
        io.github.adkimsm.cirno.services.ActivityManagerService.restoreInstance(null);
        io.github.adkimsm.cirno.services.CachedAppOptimizer.restoreInstance(null);
        io.github.adkimsm.cirno.services.GreezeManagerServiceWrapper.restoreInstance(null);
        io.github.adkimsm.cirno.services.VivoFreezeNetCtrlWrapper.setInstance(null);
        io.github.adkimsm.cirno.services.NetworkManagementService.clearForHotReload();
        io.github.adkimsm.cirno.utils.ForceAppStandbyListener.restoreInstance(null);
        io.github.adkimsm.cirno.utils.AutofillData.clearForHotReload();
        io.github.adkimsm.cirno.utils.CredentialData.clearForHotReload();
        io.github.adkimsm.cirno.utils.InputMethodData.clearForHotReload();
        io.github.adkimsm.cirno.utils.FrozenRW.clearForHotReload();
        io.github.adkimsm.cirno.services.StatusBinderHub.clearForHotReload();
        AutostartBlockHook.clearForHotReload();
        BackgroundStartRuntime.markStopped(backgroundStartEpoch);
    }

}
