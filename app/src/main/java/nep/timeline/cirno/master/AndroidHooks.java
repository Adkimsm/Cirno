package nep.timeline.cirno.master;

import android.os.Build;

import nep.timeline.cirno.configs.ConfigFileObserver;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.handlers.NotificationExemptionHandler;
import nep.timeline.cirno.hooks.android.activity.ActivityManagerServiceHook;
import nep.timeline.cirno.hooks.android.activity.ActivityManagerSystemReadyHook;
import nep.timeline.cirno.hooks.android.activity.ActivityStatsHook;
import nep.timeline.cirno.hooks.android.activity.ServiceExecutionHook;
import nep.timeline.cirno.hooks.android.activity.LauncherShortcutHook;
import nep.timeline.cirno.hooks.android.activity.NecessaryServiceBindingHook;
import nep.timeline.cirno.hooks.android.activity.ShareActivityDispatchHook;
import nep.timeline.cirno.hooks.android.activity.QuietProfileContinuationHook;
import nep.timeline.cirno.hooks.android.alarms.AlarmManagerService;
import nep.timeline.cirno.hooks.android.anr.ANRErrorStateHook;
import nep.timeline.cirno.hooks.android.anr.ANRHelperHooks;
import nep.timeline.cirno.hooks.android.anr.ANRHook;
import nep.timeline.cirno.hooks.android.audio.AudioStateHook;
import nep.timeline.cirno.hooks.android.audio.PlayerBanHook;
import nep.timeline.cirno.hooks.android.audio.SendMediaButtonHook;
import nep.timeline.cirno.hooks.android.autofill.AutofillManagerServiceImplHook;
import nep.timeline.cirno.hooks.android.autofill.AutofillSessionRemoveHook;
import nep.timeline.cirno.hooks.android.camera.CameraBinderDiedHook;
import nep.timeline.cirno.hooks.android.camera.CameraStateHook;
import nep.timeline.cirno.hooks.android.window.WindowAddHook;
import nep.timeline.cirno.hooks.android.window.WindowAppOpVisibilityHook;
import nep.timeline.cirno.hooks.android.window.WindowRemoveHook;
import nep.timeline.cirno.hooks.android.window.WindowViewVisibilityHook;
import nep.timeline.cirno.hooks.android.window.WindowAppOpStateInitHook;
import nep.timeline.cirno.hooks.android.credentials.CredentialManagerServiceImplHook;
import nep.timeline.cirno.hooks.android.credentials.CredentialRequestSessionFinishHook;
import nep.timeline.cirno.hooks.android.freeze.FreezeHookManager;
import nep.timeline.cirno.hooks.android.optimizer.CacheEnableFreezerHook;
import nep.timeline.cirno.hooks.android.optimizer.CacheUseFreezerHook;
import nep.timeline.cirno.hooks.android.provider.ContentProviderAcquireHook;
import nep.timeline.cirno.services.MonitorBinderHub;
import nep.timeline.cirno.services.BackgroundStartProtection;
import nep.timeline.cirno.services.BackgroundStartRuntime;
import nep.timeline.cirno.services.AudioPlaybackEvidence;
import nep.timeline.cirno.services.MediaControlRecovery;
import nep.timeline.cirno.services.NetworkSpeedMonitor;
import nep.timeline.cirno.services.NetworkStateMonitor;
import nep.timeline.cirno.services.NkBinderService;
import nep.timeline.cirno.services.OomAdjService;
import nep.timeline.cirno.rekernel.ReKernel;
import nep.timeline.cirno.threads.Handlers;
import nep.timeline.cirno.hooks.android.broadcast.AutostartBlockHook;
import nep.timeline.cirno.hooks.android.broadcast.BroadcastDeliveryHook;
import nep.timeline.cirno.hooks.android.broadcast.BroadcastIntentHook;
import nep.timeline.cirno.hooks.android.broadcast.BroadcastSkipHook;
import nep.timeline.cirno.hooks.android.broadcast.InteractionBroadcastHook;
import nep.timeline.cirno.hooks.android.network.NetworkManagerHook;
import nep.timeline.cirno.hooks.android.input.InputMethodManagerService;
import nep.timeline.cirno.hooks.android.location.ListenerRegisterHook;
import nep.timeline.cirno.hooks.android.location.ListenerUnregisterHook;
import nep.timeline.cirno.hooks.android.location.ProviderRegistrationHook;
import nep.timeline.cirno.services.LocationEvidence;
import nep.timeline.cirno.hooks.android.notification.NotificationHook;
import nep.timeline.cirno.hooks.android.notification.NotificationCancellationHook;
import nep.timeline.cirno.hooks.android.notification.NotificationSystemUpdateHook;
import nep.timeline.cirno.hooks.android.notification.registerDismissedByUser;
import nep.timeline.cirno.hooks.android.notification.registerPostedByAppHook;
import nep.timeline.cirno.hooks.android.notification.registerRemovedByAppHook;
import nep.timeline.cirno.hooks.android.notification.registerUpdatedByAppHook;
import nep.timeline.cirno.hooks.android.oom.ProcessListOomAdjHook;
import nep.timeline.cirno.hooks.android.process.ProcessAddHook;
import nep.timeline.cirno.hooks.android.process.ProcessRemoveHook;
import nep.timeline.cirno.hooks.android.recorder.RecorderEventHook;
import nep.timeline.cirno.hooks.android.recorder.ReleaseRecorderHook;
import nep.timeline.cirno.hooks.android.signal.SendSignalHook;
import nep.timeline.cirno.hooks.android.signal.SendSignalQuietHook;
import nep.timeline.cirno.hooks.android.vpn.VpnStateHook;
import nep.timeline.cirno.hooks.android.wakelock.WakeLockHook;
import nep.timeline.cirno.hooks.android.battery.DeviceIdleStartHook;
import nep.timeline.cirno.hooks.android.battery.DeviceIdleBootPhaseHook;
import nep.timeline.cirno.hooks.android.battery.DeviceIdleWhitelistUpdateHook;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.utils.SystemChecker;
import nep.timeline.cirno.binder.HookInteractionService;
import nep.timeline.cirno.hooks.android.activity.ActivityStartGateHook;
import nep.timeline.cirno.hooks.android.activity.ServiceStartGateHook;
import nep.timeline.cirno.hooks.android.intent.PendingIntentDispatchHook;

public class AndroidHooks {
    private static ConfigFileObserver sFileObserver;
    private static ServiceExecutionHook sServiceExecutionHook;
    private static SendMediaButtonHook sSendMediaButtonHook;
    private static volatile PendingIntentDispatchHook sPendingIntentDispatchHook;
    private static volatile ActivityStartGateHook sActivityStartGateHook;
    private static volatile ServiceStartGateHook sServiceStartGateHook;
    private static LauncherShortcutHook sLauncherShortcutHook;
    private static NecessaryServiceBindingHook sNecessaryServiceBindingHook;
    private static volatile ShareActivityDispatchHook sShareActivityDispatchHook;
    private static volatile InteractionBroadcastHook sInteractionBroadcastHook;
    private static QuietProfileContinuationHook sQuietProfileContinuationHook;
    private static volatile nep.timeline.cirno.hooks.android.activity.TileWindowTokenHook sTileWindowTokenHook;
    private static volatile boolean runtimeRecovered;

    /** Runtime records/configuration must be restored before a client can enable enforcement. */
    public static void completeComponentStartRecovery() {
        runtimeRecovered = true;
        HookInteractionService.refreshReadiness();
    }

    public static boolean componentStartDependenciesReady() {
        return runtimeRecovered && canTrackNotificationService() && canTrackNotificationBroadcast()
                && canTrackTileClick() && canTrackShareSelection()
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

    public static boolean canTrackShareSelection() {
        var dispatch = sShareActivityDispatchHook;
        var activity = sActivityStartGateHook;
        return dispatch != null && dispatch.isOperational() && activity != null && activity.isOperational();
    }

    public static void invalidateInteractionOrigins() {
        var activity = sActivityStartGateHook;
        if (activity != null) activity.invalidateOrigins();
    }

    public static void start(ClassLoader classLoader) {
        BackgroundStartRuntime.beginInstallation();
        runtimeRecovered = false;
        AudioPlaybackEvidence.start();
        MediaControlRecovery.start();
        LocationEvidence.start(Build.VERSION.SDK_INT);
        nep.timeline.cirno.services.RecordingEvidence.start();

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
        MethodHook recordingMonitor = new nep.timeline.cirno.hooks.android.recorder.RecordingMonitorHook(classLoader);
        if (recorderEvent.isHooked() && recorderRelease.isHooked()) recordingMonitor.install();
        if (Build.VERSION.SDK_INT <= 36 && !recordingMonitor.isHooked()) {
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
        boolean componentStartsSupported = Build.VERSION.SDK_INT >= 31 && Build.VERSION.SDK_INT <= 36;
        // PendingIntent creation is not evidence that its creator is the dispatch target.
        // Install exact-target recovery in both builds; installation is not gate activation.
        if (componentStartsSupported) {
            nep.timeline.cirno.services.ComponentStartRecovery.start();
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
                    sTileWindowTokenHook = new nep.timeline.cirno.hooks.android.activity.TileWindowTokenHook(classLoader);
                    sTileWindowTokenHook.install();
                    sNecessaryServiceBindingHook = new NecessaryServiceBindingHook(classLoader);
                    sNecessaryServiceBindingHook.install();
                }
                sInteractionBroadcastHook = new InteractionBroadcastHook(classLoader);
                sInteractionBroadcastHook.install();
                if (sActivityStartGateHook.isOperational()) {
                    sQuietProfileContinuationHook = new QuietProfileContinuationHook(classLoader);
                    sQuietProfileContinuationHook.install();
                    sShareActivityDispatchHook = new ShareActivityDispatchHook(classLoader);
                    sShareActivityDispatchHook.install();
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
        if (sShareActivityDispatchHook != null) {
            sShareActivityDispatchHook.unhook();
            sShareActivityDispatchHook = null;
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
        nep.timeline.cirno.services.ComponentStartRecovery.stop();
        LocationEvidence.stopForHotReload();
        nep.timeline.cirno.services.RecordingEvidence.stopForHotReload();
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
        NotificationExemptionHandler.stopForHotReload();
        NetworkStateMonitor.stopForHotReload();
        NetworkSpeedMonitor.stopForHotReload();
        MonitorBinderHub.stopForHotReload();
        NkBinderService.stop();
        ReKernel.stop();
        Handlers.shutdownForHotReload();
        BackgroundStartRuntime.markStopped(backgroundStartEpoch);
    }

}
