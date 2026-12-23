package io.github.adkimsm.cirno.hooks.android.audio;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ComponentInfo;
import android.os.Build;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.framework.XposedInstance;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.BackgroundStartRuntime;
import io.github.adkimsm.cirno.services.MediaControlRecovery;
import io.github.adkimsm.cirno.services.MediaDispatchScope;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class SendMediaButtonHook extends MethodHook {
    private static final String RECORD = "com.android.server.media.MediaSessionRecord";
    private static final String SESSION_CB = RECORD + "$SessionCb";
    private static final String DISPATCH = "com.android.server.media.MediaSessionService$SessionManagerImpl";
    private static final String HOLDER = "com.android.server.media.MediaButtonReceiverHolder";
    private static final String POLICY = "com.android.server.policy.PhoneWindowManager";
    private static final ThreadLocal<MediaActivity> ACTIVITY = new ThreadLocal<>();
    private static final ThreadLocal<MediaReceiver> RECEIVER = new ThreadLocal<>();
    private static final ThreadLocal<MediaVoice> VOICE = new ThreadLocal<>();
    private final HardwareMediaKeys hardwareKeys = new HardwareMediaKeys();
    private final ThreadLocal<HardwareMediaKeys.Event> repeating = new ThreadLocal<>();
    private final ThreadLocal<Transform> transforming = new ThreadLocal<>();
    private final ThreadLocal<Boolean> trustedHandler = new ThreadLocal<>();
    private Method eventId, mediaKey, observeKey, forwardKey, repeatKey, bluetoothEntry;
    private Method handlerKey, transformKey, voiceStart;
    private Method dispatchMethod, holderMethod;
    private volatile boolean hardwareReady, bluetoothReady;
    private boolean mergedReceiver, mergedHandler;
    private boolean mergedPolicy;
    private final ThreadLocal<PolicyKey> policyKeys = new ThreadLocal<>();
    private final ThreadLocal<MergedKey> mergedKeys = new ThreadLocal<>();
    private int trustedPolicyFlag, rejectedPolicyFlags, activityType, broadcastType, serviceType;
    private static final List<String> LEGACY_SAMSUNG_CONTROLS = List.of(
            "sendMediaButton", "play", "playFromMediaId", "playFromSearch",
            "playFromUri", "next", "previous", "seekTo");

    public SendMediaButtonHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        List<HookTarget> targets = new ArrayList<>();
        boolean samsung = SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37;
        if (samsung) {
            // Preserve the existing One UI control branch; this is not new hardware authorization.
            targets.add(controlTarget(RECORD + "$ControllerStub", "mRecord", true));
            targets.add(controlTarget(RECORD, null, false));
        } else {
            Class<?> type = CakeReflection.findClassIfExists(SESSION_CB, classLoader);
            String owner = null;
            if (type != null) {
                for (Field field : type.getDeclaredFields()) {
                    if (field.getType().getName().equals(RECORD)) {
                        if (owner != null) {
                            Log.w("媒体 SessionCb owner 不唯一，停用控制恢复");
                            owner = null;
                            break;
                        }
                        owner = field.getName();
                    }
                }
            }
            if (owner != null)
                targets.add(controlTarget(SESSION_CB, owner, false));
        }

        if (Build.VERSION.SDK_INT >= 31) {
            targets.add(HookTarget.resolve(DISPATCH + "#dispatchMediaKeyEventLocked",
                    loader -> requiredMethods(DISPATCH, loader, MediaHookSignatures::isDispatch),
                    method -> {
                        if (!XposedInstance.deoptimize(method)) throw new IllegalStateException("Media dispatch deopt failed: " + method);
                        dispatchMethod = (Method) method;
                        return dispatchCallback();
                    }));
            targets.add(HookTarget.resolve(HOLDER + "#send",
                    loader -> {
                        var methods = resolveMethods(HOLDER, loader, MediaHookSignatures::isHolderSend);
                        if (methods.isEmpty()) {
                            verifyMergedReceiver(loader);
                            mergedReceiver = true;
                        }
                        return methods;
                    },
                    method -> {
                        if (!XposedInstance.deoptimize(method)) throw new IllegalStateException("Media receiver deopt failed: " + method);
                        holderMethod = (Method) method;
                        return holderCallback();
                    }));
            try {
                eventId = CakeReflection.findMethodExact(KeyEvent.class, "getId");
                mediaKey = CakeReflection.findMethodExact(KeyEvent.class, "isMediaSessionKey", int.class);
                if (eventId.getReturnType() != int.class || mediaKey.getReturnType() != boolean.class)
                    throw new IllegalStateException("Media event identity contract");
                var keyHandler = DISPATCH + "$KeyEventHandler";
                Method combined = requireMediaMethod(keyHandler, "handleKeyEventLocked", String.class, int.class, int.class,
                        boolean.class, KeyEvent.class, boolean.class, String.class, int.class, boolean.class);
                Class<?> handlerType = CakeReflection.findClass(keyHandler, classLoader);
                if (CakeReflection.findMethodExactIfExists(handlerType, "handleMediaKeyEventLocked", String.class,
                        int.class, int.class, boolean.class, KeyEvent.class, boolean.class) != null) {
                    handlerKey = requireMediaMethod(keyHandler, "handleMediaKeyEventLocked", String.class, int.class, int.class,
                            boolean.class, KeyEvent.class, boolean.class);
                    transformKey = requireMediaMethod(keyHandler, "dispatchDownAndUpKeyEventsLocked", String.class, int.class, int.class,
                            boolean.class, KeyEvent.class, boolean.class, String.class, int.class, boolean.class);
                    voiceStart = requireMediaMethod(DISPATCH, "startVoiceInput", boolean.class);
                    requireMediaMethod(keyHandler, "handleLongPressLocked", KeyEvent.class, boolean.class, int.class);
                } else {
                    if (CakeReflection.findField(handlerType, "mKeyType").getType() != int.class)
                        throw new IllegalStateException("Media key handler type");
                    handlerKey = combined;
                    mergedHandler = true;
                }
                Class<?> holder = CakeReflection.findClass(HOLDER, classLoader);
                activityType = readComponentType(holder, "COMPONENT_TYPE_ACTIVITY", 2);
                broadcastType = readComponentType(holder, "COMPONENT_TYPE_BROADCAST", 1);
                serviceType = readComponentType(holder, "COMPONENT_TYPE_SERVICE", 3);
                for (String field : new String[]{"mPendingIntent", "mComponentName", "mUserId", "mComponentType"})
                    CakeReflection.findField(holder, field);
                var bluetooth = CakeReflection.findMethodExact(DISPATCH, classLoader, "dispatchMediaKeyEvent",
                        String.class, boolean.class, KeyEvent.class, boolean.class);
                if (bluetooth.getReturnType() == void.class && XposedInstance.deoptimize(bluetooth))
                    bluetoothEntry = bluetooth;
                else Log.e("Bluetooth media entry signature/deopt failed: " + bluetooth);
                Class<?> policy = CakeReflection.findClass(POLICY, classLoader);
                Class<?> constants = CakeReflection.findClass("android.view.WindowManagerPolicyConstants", classLoader);
                var observe = CakeReflection.findMethodExact(policy, "interceptKeyBeforeQueueing", KeyEvent.class, int.class);
                var forward = CakeReflection.findMethodExactIfExists(policy, "dispatchMediaKeyWithWakeLockToAudioService", KeyEvent.class);
                var repeat = CakeReflection.findMethodExactIfExists(policy, "dispatchMediaKeyRepeatWithWakeLock", KeyEvent.class);
                trustedPolicyFlag = CakeReflection.getStaticIntField(constants, "FLAG_TRUSTED");
                for (String flag : new String[]{"FLAG_INJECTED", "FLAG_FILTERED", "FLAG_VIRTUAL", "FLAG_INJECTED_FROM_ACCESSIBILITY"})
                    rejectedPolicyFlags |= CakeReflection.getStaticIntField(constants, flag);
                if (Build.VERSION.SDK_INT >= 36)
                    rejectedPolicyFlags |= CakeReflection.getStaticIntField(constants, "FLAG_INJECTED_FROM_ACCESSIBILITY_TOOL");
                if (forward == null && repeat == null) {
                    Class<?> policyHandler = CakeReflection.findClass(POLICY + "$PolicyHandler", classLoader);
                    var message = CakeReflection.findMethodExact(policyHandler, "handleMessage", android.os.Message.class);
                    var helper = CakeReflection.findMethodExact("android.media.session.MediaSessionLegacyHelper", classLoader,
                            "sendMediaButtonEvent", KeyEvent.class, boolean.class);
                    if (observe.getReturnType() != int.class || message.getReturnType() != void.class
                            || helper.getReturnType() != void.class
                            || CakeReflection.findField(policyHandler, "this$0").getType() != policy
                            || CakeReflection.findField(policy, "mHandler").getType() != policyHandler
                            || !XposedInstance.deoptimize(observe) || !XposedInstance.deoptimize(message)
                            || !XposedInstance.deoptimize(helper))
                        throw new IllegalStateException("Inlined media policy contract");
                    observeKey = observe;
                    forwardKey = helper;
                    repeatKey = message;
                    mergedPolicy = true;
                } else if (forward != null && repeat != null && observe.getReturnType() == int.class
                        && forward.getReturnType() == void.class && repeat.getReturnType() == void.class
                        && eventId.getReturnType() == int.class && mediaKey.getReturnType() == boolean.class
                        && XposedInstance.deoptimize(observe) && XposedInstance.deoptimize(forward) && XposedInstance.deoptimize(repeat)) {
                    var dispatch = CakeReflection.findMethodExact(policy, "dispatchMediaKeyWithWakeLock", KeyEvent.class);
                    var handler = CakeReflection.findMethodExact(POLICY + "$PolicyHandler", classLoader,
                            "handleMessage", android.os.Message.class);
                    if (dispatch.getReturnType() == void.class && handler.getReturnType() == void.class
                            && XposedInstance.deoptimize(dispatch) && XposedInstance.deoptimize(handler)) {
                        observeKey = observe;
                        forwardKey = forward;
                        repeatKey = repeat;
                    }
                }
                if (observeKey == null || forwardKey == null || repeatKey == null)
                    throw new IllegalStateException("Hardware media policy signature/deopt failed");
            } catch (Throwable error) { Log.e("Hardware media key evidence unavailable", error); }
        }
        return targets.toArray(new HookTarget[0]);
    }

    static int readComponentType(Class<?> holder, String field, int inlinedValue) {
        // Platform component types since API 31; optimized services.jar may inline/remove the fields.
        return CakeReflection.findFieldIfExists(holder, field) == null ? inlinedValue
                : CakeReflection.getStaticIntField(holder, field);
    }

    private Method requireMediaMethod(String owner, String name, Object... args) {
        var method = CakeReflection.findMethodExact(owner, classLoader, name, args);
        if (method.getReturnType() != void.class || !XposedInstance.deoptimize(method))
            throw new IllegalStateException("Media event handler contract: " + name);
        return method;
    }

    private static void verifyMergedReceiver(ClassLoader loader) {
        Class<?> service = CakeReflection.findClass("com.android.server.media.MediaSessionService", loader);
        Class<?> user = CakeReflection.findClass("com.android.server.media.MediaSessionService$FullUserRecord", loader);
        Class<?> holder = CakeReflection.findClass(HOLDER, loader);
        if (CakeReflection.findField(service, "mCurrentFullUserRecord").getType() != user
                || CakeReflection.findField(user, "mLastMediaButtonReceiverHolder").getType() != holder
                || CakeReflection.findField(service, "mHighPriorityMediaKeyReceiver").getType() != ComponentName.class
                || CakeReflection.findField(service, "mLock").getType() != Object.class)
            throw new IllegalStateException("Inlined media receiver contract");
    }

    private HookTarget controlTarget(String className, String ownerField, boolean controller) {
        return HookTarget.resolve(className + "#mediaControls", loader -> {
            Class<?> type = CakeReflection.findClassIfExists(className, loader);
            if (type == null || (ownerField != null
                    && CakeReflection.findFieldIfExists(type, ownerField) == null))
                return List.of();
            // Samsung's record entry is only the existing seven-argument media-button path.
            return resolveMethods(className, loader, method -> className.equals(RECORD)
                    ? MediaHookSignatures.isSessionButton(method)
                    // Preserve the pre-existing OEM method family, not a new signature claim.
                    : controller ? LEGACY_SAMSUNG_CONTROLS.contains(method.getName())
                            : MediaHookSignatures.isControl(method, false));
        }, method -> controlCallback(ownerField));
    }

    private static List<Method> resolveMethods(String name, ClassLoader loader,
            java.util.function.Predicate<Method> predicate) {
        Class<?> type = CakeReflection.findClassIfExists(name, loader);
        if (type == null)
            return List.of();
        List<Method> methods = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            if (predicate.test(method))
                methods.add(method);
        }
        return methods;
    }

    private static List<Method> requiredMethods(String name, ClassLoader loader,
            java.util.function.Predicate<Method> predicate) {
        var methods = resolveMethods(name, loader, predicate);
        if (methods.isEmpty()) throw new IllegalStateException("Required media entry unavailable: " + name);
        return methods;
    }

    private static CakeHooker.ReplacementCallback controlCallback(String ownerField) {
        return chain -> {
            MediaDispatchScope scope = null;
            try {
                scope = MediaDispatchScope.control();
                Object record = chain.getThisObject();
                if (ownerField != null)
                    record = CakeReflection.getObjectField(record, ownerField);
                if (record instanceof java.lang.ref.WeakReference<?> reference)
                    record = reference.get();
                if (scope.claimTarget(record)) {
                    MediaControlRecovery.request(
                            (String) CakeReflection.getObjectField(record, "mPackageName"),
                            CakeReflection.getIntField(record, "mUserId"),
                            CakeReflection.getIntField(record, "mOwnerUid"),
                            CakeReflection.getIntField(record, "mOwnerPid"));
                }
            } catch (Throwable error) {
                Diagnostics.warn("媒体控制证据不可读，跳过本次恢复", error);
            }
            // Original exceptions propagate unchanged. Never retry proceed after an exception.
            try {
                return chain.proceed();
            } finally {
                if (scope != null)
                    scope.close();
            }
        };
    }

    @Override protected void onHooked() {
        if (Build.VERSION.SDK_INT < 31) return;
        boolean dispatchInstalled = isExecutableHooked(dispatchMethod);
        boolean holderInstalled = mergedReceiver ? dispatchInstalled : isExecutableHooked(holderMethod);
        if (!dispatchInstalled) Log.e("Media dispatch 必需入口未安装: " + DISPATCH);
        if (!holderInstalled) Log.e("Media receiver 必需入口未安装: " + HOLDER);
        if (!dispatchInstalled || !holderInstalled)
            return;
        if (observeKey != null && forwardKey != null && repeatKey != null) {
            var input = registerHook(observeKey, observeKey, hardwareInput(false));
            hardwareReady = input != null && registerHook(forwardKey, forwardKey, mergedPolicy ? policyForward() : hardwareInput(true)) != null
                    && registerHook(repeatKey, repeatKey, mergedPolicy ? policyMessage() : repeatInput()) != null && isActive();
        }
        if (bluetoothEntry != null && eventId != null && mediaKey != null)
            bluetoothReady = registerHook(bluetoothEntry, bluetoothEntry, bluetoothInput()) != null && isActive();
        if ((hardwareReady || bluetoothReady) && (handlerKey == null
                || registerHook(handlerKey, handlerKey, handlerInput()) == null
                || !mergedHandler && (transformKey == null || voiceStart == null
                || registerHook(transformKey, transformKey, transformInput()) == null
                || registerHook(voiceStart, voiceStart, voiceInput()) == null))) {
            hardwareReady = false;
            bluetoothReady = false;
            Log.e("Media handler 必需入口安装不完整，停用本次硬件授权");
        }
    }

    @Override protected void onUnhooked() {
        hardwareReady = false;
        bluetoothReady = false;
        hardwareKeys.clear();
        BluetoothMediaSource.invalidate();
    }

    /** Enforcement requires both supported input sources; either source can still recover
     * its verified targets independently while the component gates remain suspended. */
    public boolean canAuthorizeInput() { return isHooked() && hardwareReady && bluetoothReady; }

    private CakeHooker.ReplacementCallback bluetoothInput() {
        return chain -> {
            if (bluetoothReady && isActive()) try {
                var key = (KeyEvent) chain.getArgs().get(2);
                var caller = BluetoothMediaSource.capture(Binder.getCallingUid(), Binder.getCallingPid());
                if (caller != null && key != null && "com.android.bluetooth".equals(chain.getArgs().get(0))
                        && (key.getFlags() & (KeyEvent.FLAG_FALLBACK | KeyEvent.FLAG_CANCELED)) == 0
                        && Boolean.TRUE.equals(mediaKey.invoke(null, key.getKeyCode())))
                    hardwareKeys.observeBluetooth(event(key), caller, BackgroundStartRuntime.currentEpoch(), SystemClock.uptimeMillis());
            } catch (Throwable ignored) { /* no authenticated Bluetooth event */ }
            return chain.proceed();
        };
    }

    private boolean trustedEvent(KeyEvent key, int uid, int pid) throws ReflectiveOperationException {
        var event = event(key);
        long epoch = BackgroundStartRuntime.currentEpoch(), now = SystemClock.uptimeMillis();
        if (hardwareReady && hardwareKeys.take(event, epoch, now, uid, pid, android.os.Process.myPid())) return true;
        Object origin = hardwareKeys.bluetoothOrigin(event, epoch, now);
        return bluetoothReady && origin instanceof BluetoothMediaSource.Caller caller
                && BluetoothMediaSource.current(caller, uid, pid) && hardwareKeys.takeBluetooth(event, origin, epoch, now);
    }

    private boolean dispatchedEvent(KeyEvent key, int uid, int pid) throws ReflectiveOperationException {
        var current = event(key);
        long epoch = BackgroundStartRuntime.currentEpoch(), now = SystemClock.uptimeMillis();
        var merged = mergedKeys.get();
        if (merged != null && merged.uid == uid && merged.pid == pid && merged.epoch == epoch
                && merged.transformed(current, hardwareKeys, now)) return true;
        var transform = transforming.get();
        if (transform != null) return transform.take(current, uid, pid, epoch);
        // Usually authenticated at KeyEventHandler, before voice/tap conversion can replace IDs.
        Object origin = hardwareKeys.authenticatedOrigin(current, epoch, now);
        boolean caller = origin == null ? hardwareReady && uid == android.os.Process.SYSTEM_UID && pid == android.os.Process.myPid()
                : bluetoothReady && origin instanceof BluetoothMediaSource.Caller source && BluetoothMediaSource.current(source, uid, pid);
        return caller && (hardwareKeys.takeDispatch(current, origin, epoch, now)
                || trustedEvent(key, uid, pid) && hardwareKeys.takeDispatch(current, origin, epoch, now));
    }

    private CakeHooker.ReplacementCallback handlerInput() {
        return chain -> {
            boolean trusted = false;
            if (hardwareReady || bluetoothReady) try {
                trusted = trustedEvent((KeyEvent) chain.getArgs().get(4), (int) chain.getArgs().get(2), (int) chain.getArgs().get(1));
            } catch (Throwable ignored) { /* preserve original media handling */ }
            var previous = trustedHandler.get();
            var previousKey = mergedKeys.get();
            var previousVoice = VOICE.get();
            if (mergedHandler) {
                MergedKey next = null;
                if (trusted) try {
                    if (CakeReflection.getIntField(chain.getThisObject(), "mKeyType") == 0) {
                        var key = (KeyEvent) chain.getArgs().get(4);
                        var actual = event(key);
                        long epoch = BackgroundStartRuntime.currentEpoch(), now = SystemClock.uptimeMillis();
                        Object origin = hardwareKeys.authenticatedOrigin(actual, epoch, now);
                        next = new MergedKey(actual, (int) chain.getArgs().get(2), (int) chain.getArgs().get(1), epoch, origin);
                        VOICE.set(new MediaVoice(epoch));
                    }
                } catch (Throwable ignored) { /* no merged handler authority */ }
                if (next == null) { mergedKeys.remove(); VOICE.remove(); }
                else mergedKeys.set(next);
            }
            trustedHandler.set(trusted);
            try { return chain.proceed(); }
            finally {
                if (previous == null) trustedHandler.remove();
                else trustedHandler.set(previous);
                if (mergedHandler) {
                    if (previousKey == null) mergedKeys.remove(); else mergedKeys.set(previousKey);
                    if (previousVoice == null) VOICE.remove(); else VOICE.set(previousVoice);
                }
            }
        };
    }

    private CakeHooker.ReplacementCallback transformInput() {
        return chain -> {
            Transform next = null;
            if (hardwareReady || bluetoothReady) try {
                var key = (KeyEvent) chain.getArgs().get(4);
                var actual = event(key);
                int uid = (int) chain.getArgs().get(2), pid = (int) chain.getArgs().get(1);
                long epoch = BackgroundStartRuntime.currentEpoch(), now = SystemClock.uptimeMillis();
                Object origin = hardwareKeys.authenticatedOrigin(actual, epoch, now);
                boolean caller = origin == null ? hardwareReady && uid == android.os.Process.SYSTEM_UID && pid == android.os.Process.myPid()
                        : bluetoothReady && origin instanceof BluetoothMediaSource.Caller source && BluetoothMediaSource.current(source, uid, pid);
                if (caller && hardwareKeys.takeTransformation(actual, origin, epoch, now)) next = new Transform(actual, uid, pid, epoch);
            } catch (Throwable ignored) { /* no tap transformation authority */ }
            var previous = transforming.get();
            if (next == null) transforming.remove();
            else transforming.set(next);
            try { return chain.proceed(); }
            finally {
                if (previous == null) transforming.remove();
                else transforming.set(previous);
            }
        };
    }

    private CakeHooker.ReplacementCallback voiceInput() {
        return chain -> {
            var previous = VOICE.get();
            if (Boolean.TRUE.equals(trustedHandler.get())) VOICE.set(new MediaVoice(BackgroundStartRuntime.currentEpoch()));
            else VOICE.remove();
            try { return chain.proceed(); }
            finally {
                if (previous == null) VOICE.remove();
                else VOICE.set(previous);
            }
        };
    }

    static final class Transform {
        final HardwareMediaKeys.Event up;
        final int uid, pid;
        final long epoch;
        int next;
        Transform(HardwareMediaKeys.Event up, int uid, int pid, long epoch) { this.up = up; this.uid = uid; this.pid = pid; this.epoch = epoch; }
        boolean take(HardwareMediaKeys.Event event, int uid, int pid, long epoch) {
            boolean matched = this.uid == uid && this.pid == pid && this.epoch == epoch && next < 2 && event.repeat() == 0
                    && event.action() == (next == 0 ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP)
                    && event.code() == up.code() && event.device() == up.device() && event.down() == up.down() && event.time() == up.time();
            next = matched ? next + 1 : 2;
            return matched;
        }
    }

    static final class MergedKey {
        final int uid, pid;
        final long epoch;
        final HardwareMediaKeys.Event original;
        final Object origin;
        Transform transform;
        MergedKey(HardwareMediaKeys.Event event, int uid, int pid, long epoch, Object origin) {
            this.uid = uid; this.pid = pid; this.epoch = epoch;
            this.original = event; this.origin = origin;
        }
        boolean transformed(HardwareMediaKeys.Event event, HardwareMediaKeys keys, long now) {
            if (transform == null && original.action() == KeyEvent.ACTION_UP && event.action() == KeyEvent.ACTION_DOWN
                    && event.repeat() == 0 && event.code() == original.code() && event.device() == original.device()
                    && event.down() == original.down() && event.time() == original.time()
                    && keys.takeTransformation(original, origin, epoch, now))
                transform = new Transform(original, uid, pid, epoch);
            return transform != null && transform.take(event, uid, pid, epoch);
        }
    }

    private CakeHooker.ReplacementCallback hardwareInput(boolean forward) {
        return chain -> {
            if (!hardwareReady || !isActive()) return chain.proceed();
            try {
                var key = (KeyEvent) chain.getArgs().get(0);
                if (forward) {
                    var original = repeating.get();
                    if (original != null) hardwareKeys.armRepeat(original, event(key), BackgroundStartRuntime.currentEpoch(), SystemClock.uptimeMillis());
                    else hardwareKeys.arm(event(key), BackgroundStartRuntime.currentEpoch(), SystemClock.uptimeMillis());
                }
                else {
                    int flags = (int) chain.getArgs().get(1);
                    if ((flags & trustedPolicyFlag) != 0 && (flags & rejectedPolicyFlags) == 0
                            && (key.getFlags() & (KeyEvent.FLAG_FALLBACK | KeyEvent.FLAG_CANCELED)) == 0
                            && Boolean.TRUE.equals(mediaKey.invoke(null, key.getKeyCode())))
                        hardwareKeys.observe(event(key), BackgroundStartRuntime.currentEpoch(), SystemClock.uptimeMillis());
                }
            } catch (Throwable ignored) { /* no hardware evidence for this event */ }
            return chain.proceed();
        };
    }

    private CakeHooker.ReplacementCallback repeatInput() {
        return chain -> {
            HardwareMediaKeys.Event next = null;
            if (hardwareReady && isActive()) try { next = event((KeyEvent) chain.getArgs().get(0)); }
            catch (Throwable ignored) { /* no saved physical DOWN */ }
            var previous = repeating.get();
            if (next == null) repeating.remove();
            else repeating.set(next);
            try { return chain.proceed(); }
            finally {
                if (previous == null) repeating.remove();
                else repeating.set(previous);
            }
        };
    }

    private record PolicyKey(HardwareMediaKeys.Event event, boolean repeat) {}

    private CakeHooker.ReplacementCallback policyMessage() {
        return chain -> {
            PolicyKey next = null;
            if (hardwareReady && isActive()) try {
                var message = (android.os.Message) chain.getArgs().get(0);
                Object policy = CakeReflection.getObjectField(chain.getThisObject(), "this$0");
                // Stable PhoneWindowManager message contracts: dispatch=3, saved-DOWN repeat=4.
                if ((message.what == 3 || message.what == 4) && message.obj instanceof KeyEvent key
                        && CakeReflection.getObjectField(policy, "mHandler") == chain.getThisObject()
                        && ((android.os.Handler) chain.getThisObject()).getLooper().getThread() == Thread.currentThread())
                    next = new PolicyKey(event(key), message.what == 4);
            } catch (Throwable ignored) { /* no verified policy message */ }
            var previous = policyKeys.get();
            if (next == null) policyKeys.remove(); else policyKeys.set(next);
            try { return chain.proceed(); }
            finally { if (previous == null) policyKeys.remove(); else policyKeys.set(previous); }
        };
    }

    private CakeHooker.ReplacementCallback policyForward() {
        return chain -> {
            var source = policyKeys.get();
            if (hardwareReady && isActive() && source != null) try {
                var actual = event((KeyEvent) chain.getArgs().get(0));
                long epoch = BackgroundStartRuntime.currentEpoch(), now = SystemClock.uptimeMillis();
                if (source.repeat()) hardwareKeys.armRepeat(source.event(), actual, epoch, now);
                else if (source.event().equals(actual)) hardwareKeys.arm(actual, epoch, now);
            } catch (Throwable ignored) { /* preserve original policy forwarding */ }
            return chain.proceed();
        };
    }

    private HardwareMediaKeys.Event event(KeyEvent event) throws ReflectiveOperationException {
        return new HardwareMediaKeys.Event((int) eventId.invoke(event), event.getDeviceId(), event.getKeyCode(), event.getAction(),
                event.getRepeatCount(), event.getDownTime(), event.getEventTime());
    }

    private CakeHooker.ReplacementCallback dispatchCallback() {
        return chain -> {
            MediaDispatchScope scope = null;
            try {
                List<Object> args = chain.getArgs();
                KeyEvent event = (KeyEvent) args.get(4);
                // Captured by framework before clearCallingIdentity and carried by its key handler.
                scope = MediaDispatchScope.dispatch(new MediaDispatchScope.Input(
                        (int) args.get(2), (int) args.get(1), event.getDownTime(),
                        event.getEventTime(), event.getAction(), event.getKeyCode(),
                        event.getRepeatCount(), event.getDeviceId(), BackgroundStartRuntime.currentEpoch()),
                         (hardwareReady || bluetoothReady) && dispatchedEvent(event, (int) args.get(2), (int) args.get(1)));
            } catch (Throwable error) {
                Diagnostics.warn("媒体 dispatch 证据不可读，未建立来源关联", error);
            }
            if (scope == null) scope = MediaDispatchScope.dispatch(null, false);
            try {
                return mergedReceiver ? holderCallback(true).call(chain) : chain.proceed();
            } finally {
                if (scope != null)
                    scope.close();
            }
        };
    }

    private CakeHooker.ReplacementCallback holderCallback() {
        return holderCallback(false);
    }

    private CakeHooker.ReplacementCallback holderCallback(boolean inlined) {
        return chain -> {
            MediaActivity next = null;
            MediaReceiver receiver = null;
            try {
                MediaDispatchScope scope = MediaDispatchScope.current();
                var event = (KeyEvent) chain.getArgs().get(inlined ? 4 : 1);
                Object holder = chain.getThisObject();
                if (inlined) {
                    Object service = CakeReflection.getObjectField(holder, "this$0");
                    if (!Thread.holdsLock(CakeReflection.getObjectField(service, "mLock"))
                            || CakeReflection.getObjectField(service, "mHighPriorityMediaKeyReceiver") != null)
                        throw new IllegalStateException("Unverified media receiver selection");
                    Object user = CakeReflection.getObjectField(service, "mCurrentFullUserRecord");
                    holder = user == null ? null : CakeReflection.getObjectField(user, "mLastMediaButtonReceiverHolder");
                }
                if (scope != null && scope.hardware() && scope.input().matches(event.getDownTime(), event.getEventTime(),
                        event.getAction(), event.getKeyCode(), event.getRepeatCount(), event.getDeviceId(),
                        BackgroundStartRuntime.currentEpoch(), SystemClock.uptimeMillis()) && scope.claimTarget(holder)) {
                    var pending = (PendingIntent) CakeReflection.getObjectField(holder, "mPendingIntent");
                    var component = (ComponentName) CakeReflection.getObjectField(holder, "mComponentName");
                    int user = CakeReflection.getIntField(holder, "mUserId");
                    int type = CakeReflection.getIntField(holder, "mComponentType");
                    if (user >= 0 && pending != null) {
                        IBinder target = ((IInterface) CakeReflection.callMethod(pending, "getTarget")).asBinder();
                        if (target != null) receiver = new MediaReceiver(component, user, event, scope, target);
                    } else if (user >= 0 && pending == null && component != null) {
                        if (type == activityType) next = new MediaActivity(component, user, event, scope.input().epoch());
                        else if (type == broadcastType || type == serviceType || type == 0)
                            receiver = new MediaReceiver(component, user, event, scope, null);
                    }
                    if (next == null && receiver == null) MediaControlRecovery.warn("媒体 receiver 派发类型未覆盖");
                }
            } catch (Throwable ignored) { /* keep original dispatch */ }
            var previous = ACTIVITY.get();
            var priorReceiver = RECEIVER.get();
            setMediaActivity(next);
            setMediaReceiver(receiver);
            try { return chain.proceed(); }
            finally {
                setMediaActivity(previous);
                setMediaReceiver(priorReceiver);
            }
        };
    }

    private static void setMediaActivity(MediaActivity current) {
        if (current == null) ACTIVITY.remove();
        else ACTIVITY.set(current);
    }

    private static void setMediaReceiver(MediaReceiver current) {
        if (current == null) RECEIVER.remove();
        else RECEIVER.set(current);
    }

    /** Correlation at the actual AMS send, not a grant to the holder or PI creator package. */
    public static MediaReceiver takeReceiver(Object sender, Intent intent, int uid, int pid, int user) {
        var current = RECEIVER.get();
        if (current == null || current.used || current.sender != sender || !current.inScope()
                || uid != android.os.Process.SYSTEM_UID || pid != android.os.Process.myPid()
                || intent == null || !Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())
                || intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT) != current.event
                || (sender == null && (user != current.user || !current.component.equals(intent.getComponent())))) return null;
        current.used = true;
        return current;
    }

    public static final class MediaReceiver {
        private final ComponentName component;
        private final int user;
        private final KeyEvent event;
        private final MediaDispatchScope scope;
        private final IBinder sender;
        private final long receivedAt = SystemClock.elapsedRealtime();
        private boolean used;

        private MediaReceiver(ComponentName component, int user, KeyEvent event, MediaDispatchScope scope, IBinder sender) {
            this.component = component;
            this.user = user;
            this.event = event;
            this.scope = scope;
            this.sender = sender;
        }

        private boolean inScope() {
            return RECEIVER.get() == this && MediaDispatchScope.current() == scope && isCurrent();
        }

        public boolean isCurrent() { return scope.input().epoch() == BackgroundStartRuntime.currentEpoch(); }

        public boolean canRecover() { return isCurrent() && SystemClock.elapsedRealtime() - receivedAt < 3_000L; }

        public long recoveryDeadline() { return receivedAt + 3_000L; }

        public boolean matchesDispatch(Intent intent, int user) {
            return used && inScope() && canRecover() && user == this.user && intent != null
                     && Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())
                    && (component == null || intent.getComponent() == null || component.equals(intent.getComponent()));
        }

        public boolean matchesReceiver(android.content.pm.ComponentInfo info, int user) {
            return isCurrent() && this.user == user && info != null
                    && (component == null || component.equals(new ComponentName(info.packageName, info.name)));
        }

        public boolean allowsRegisteredReceiver() { return component == null && isCurrent(); }

        public boolean matchesUser(int user) { return this.user == user && inScope() && canRecover(); }

        public boolean matchesComponent(ComponentName expected, ComponentInfo info, Intent intent, int user) {
            return used && inScope() && canRecover() && this.user == user && expected != null && info != null && intent != null
                    && expected.equals(intent.getComponent()) && intent.getSelector() == null
                    && expected.getPackageName().equals(info.packageName) && expected.getClassName().equals(info.name)
                    && (component == null || component.equals(expected));
        }
    }

    public static MediaActivity takeActivity(ActivityInfo info, Intent intent, int uid, int pid) {
        var current = ACTIVITY.get();
        if (current == null || current.used || uid != android.os.Process.SYSTEM_UID
                || pid != android.os.Process.myPid() || !current.matches(info, intent)) return null;
        current.used = true;
        return current;
    }

    public static MediaVoice takeVoice(ActivityInfo info, Intent intent, int uid, int pid) {
        var voice = VOICE.get();
        if (voice == null || voice.used || uid != android.os.Process.SYSTEM_UID || pid != android.os.Process.myPid()
                || !voice.matches(info, intent)) return null;
        voice.component = new ComponentName(info.packageName, info.name);
        voice.uid = info.applicationInfo.uid;
        voice.version = CakeReflection.getLongField(info.applicationInfo, "longVersionCode");
        voice.intent = io.github.adkimsm.cirno.binder.NotificationIntents.routingCopy(intent);
        voice.used = true;
        return voice;
    }

    public static final class MediaVoice {
        final long epoch;
        ComponentName component;
        Intent intent;
        int uid;
        long version;
        boolean used;
        MediaVoice(long epoch) { this.epoch = epoch; }
        public boolean matches(ActivityInfo info, Intent intent) {
            return epoch == BackgroundStartRuntime.currentEpoch() && info != null && info.applicationInfo != null && intent != null
                    && ("android.speech.action.WEB_SEARCH".equals(intent.getAction())
                            || "android.speech.action.VOICE_SEARCH_HANDS_FREE".equals(intent.getAction()))
                    && (!used || uid == info.applicationInfo.uid && component.equals(new ComponentName(info.packageName, info.name))
                            && version == CakeReflection.getLongField(info.applicationInfo, "longVersionCode")
                            && io.github.adkimsm.cirno.binder.NotificationIntents.sameResolvedFilter(this.intent, intent));
        }
    }

    public static final class MediaActivity {
        private final ComponentName component;
        private final int user;
        private final KeyEvent event;
        private final long epoch;
        private boolean used;

        private MediaActivity(ComponentName component, int user, KeyEvent event, long epoch) {
            this.component = component;
            this.user = user;
            this.event = event;
            this.epoch = epoch;
        }

        public boolean matches(ActivityInfo info, Intent intent) {
            return epoch == BackgroundStartRuntime.currentEpoch() && info != null && info.applicationInfo != null
                    && user == android.os.UserHandle.getUserHandleForUid(info.applicationInfo.uid).hashCode()
                    && intent != null && Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())
                    && component.equals(intent.getComponent()) && component.equals(new ComponentName(info.packageName, info.name))
                    && intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT) == event;
        }
    }
}
