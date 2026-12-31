package io.github.adkimsm.cirno.hooks.android.broadcast;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.adkimsm.cirno.binder.HookInteractionService.DispatchAuthorization;
import io.github.adkimsm.cirno.binder.NotificationIntents;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.framework.XposedInstance;
import io.github.adkimsm.cirno.hooks.android.audio.SendMediaButtonHook;
import io.github.adkimsm.cirno.hooks.android.intent.PendingIntentDispatchHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.ActivityManagerService;
import io.github.adkimsm.cirno.services.BackgroundStartProtection;
import io.github.adkimsm.cirno.services.ComponentStartRecovery;
import io.github.adkimsm.cirno.threads.Handlers;

/** Associates a verified send with the actual queued record and receiver, not a package. */
public final class InteractionBroadcastHook extends MethodHook {
    private static final String AM = "com.android.server.am.";
    private static final String RECORD = AM + "BroadcastRecord";
    private static final String RECEIVER = "android.content.IIntentReceiver";
    private static final String PRIVILEGES = "android.app.BackgroundStartPrivileges";
    private static final long QUEUE_TTL_MS = 60_000L;
    private static final ThreadLocal<Send> SEND = new ThreadLocal<>();
    private static final ThreadLocal<Send> QUERY = new ThreadLocal<>();
    private static final IdentityHashMap<Object, Queued> QUEUED = new IdentityHashMap<>();
    private static volatile int queuedSize;
    private static volatile long revision;
    private static int reservations;
    private volatile boolean ready;
    private int required;
    private int success, delivered;
    private Method terminal;
    private Class<?> registeredFilter;
    private boolean threadedEntry;

    public InteractionBroadcastHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 31) return new HookTarget[0];
        var result = new ArrayList<HookTarget>();
        Object[] originalEntry = entryArgs(sdk);
        Object[] withThread = new Object[originalEntry.length + 1];
        withThread[0] = "android.app.IApplicationThread";
        System.arraycopy(originalEntry, 0, withThread, 1, originalEntry.length);
        Method entry = methodWithFallback(AM + "ActivityManagerService$LocalService", "broadcastIntentInPackage",
                int.class, originalEntry, withThread);
        threadedEntry = entry.getParameterTypes()[0].getName().equals("android.app.IApplicationThread");
        boolean inController = collectsInController(sdk, CakeReflection.findClass(AM + "ActivityManagerService", classLoader));
        String collector = inController ? AM + "BroadcastController" : AM + "ActivityManagerService";
        Method collect = method(collector, "collectReceiverComponents", List.class,
                collectArgs(sdk, CakeReflection.findClass(collector, classLoader)));
        result.add(hook(entry, chain -> entry(chain, sdk)));
        // Some older ROMs backport the third permission/package array without changing SDK_INT.
        Method direct = methodWithFallback(AM + "ActivityManagerService", "broadcastIntentWithFeature", int.class,
                directEntryArgs(sdk), directEntryArgs(sdk >= 33 ? 31 : 33));
        result.add(hook(direct, this::directEntry));
        if (inController) {
            Method controller = CakeReflection.findMethodExactIfExists(CakeReflection.findClass(AM + "BroadcastController", classLoader),
                    "broadcastIntentWithFeature", (Object[]) direct.getParameterTypes());
            if (controller != null) method(AM + "BroadcastController", "broadcastIntentWithFeature", int.class,
                    (Object[]) direct.getParameterTypes());
        }
        result.add(hook(collect, chain -> collect(chain, sdk)));
        if (sdk <= 34) {
            String legacy = AM + (sdk < 34 ? "BroadcastQueue" : "BroadcastQueueImpl");
            result.add(hook(method(legacy, "enqueueOrderedBroadcastLocked", void.class, RECORD), this::enqueue));
            result.add(hook(method(legacy, "enqueueParallelBroadcastLocked", void.class, RECORD), this::enqueue));
            for (String replacement : new String[]{"replaceParallelBroadcastLocked", "replaceOrderedBroadcastLocked"})
                result.add(hook(method(legacy, replacement, CakeReflection.findClass(RECORD, classLoader), RECORD), this::replace));
            result.add(hook(method(legacy, "addBroadcastToHistoryLocked", void.class, RECORD), this::history));
            result.add(hook(method(RECORD, "splitRecipientsLocked", CakeReflection.findClass(RECORD, classLoader),
                    int.class, int.class), this::split));
            Object[] delivery = sdk == 33 ? new Object[]{RECORD, AM + "ProcessRecord", int.class, int.class}
                    : new Object[]{RECORD, AM + "ProcessRecord"};
            result.add(hook(method(legacy, "processCurBroadcastLocked", void.class, delivery), chain -> {
                try { beforeDelivery(chain.getArgs().get(0), chain.getArgs().get(1),
                        CakeReflection.getIntField(chain.getArgs().get(0), "nextReceiver") - 1); }
                catch (Throwable ignored) { /* platform still dispatches */ }
                return chain.proceed();
            }));
        }
        if (sdk >= 34) {
            String queue = AM + (sdk < 36 ? "BroadcastQueueModernImpl" : "BroadcastQueueImpl");
            result.add(hook(method(queue, "enqueueBroadcastLocked", void.class, RECORD), this::enqueue));
            terminal = method(RECORD, "isDeliveryStateTerminal", boolean.class, int.class);
            Method state = CakeReflection.findMethodExactIfExists(CakeReflection.findClass(RECORD, classLoader),
                    "setDeliveryState", deliveryStateArgs(sdk));
            Method dispatch = CakeReflection.findMethodExactIfExists(CakeReflection.findClass(queue, classLoader),
                    "dispatchReceivers", dispatchArgs(sdk));
            if (state != null)
                result.add(hook(method(RECORD, "setDeliveryState", boolean.class, deliveryStateArgs(sdk)), this::deliveryState));
            if (dispatch != null)
                result.add(hook(method(queue, "dispatchReceivers", boolean.class, dispatchArgs(sdk)), chain -> {
                    try { beforeDelivery(chain.getArgs().get(1), CakeReflection.getObjectField(chain.getArgs().get(0), "app"),
                            (int) chain.getArgs().get(2)); }
                    catch (Throwable ignored) { /* platform still dispatches */ }
                    return chain.proceed();
                }));
            if (state == null || dispatch == null) {
                int scheduled = dispatch == null ? scheduledState(CakeReflection.findClass(RECORD, classLoader)) : -1;
                Method queueState = method(queue, "setDeliveryState", void.class, AM + "BroadcastProcessQueue",
                        AM + "ProcessRecord", RECORD, int.class, Object.class, int.class, String.class);
                if (dispatch == null) method(queue, "scheduleReceiverWarmLocked", boolean.class, AM + "BroadcastProcessQueue");
                result.add(hook(queueState, chain -> {
                    var args = chain.getArgs();
                    try {
                        Object processQueue = args.get(0);
                        if (dispatch == null && Integer.valueOf(scheduled).equals(args.get(5)) && processQueue != null
                                && CakeReflection.getObjectField(processQueue, "app") == args.get(1)
                                && CakeReflection.getObjectField(processQueue, "mActive") == args.get(2)
                                && CakeReflection.getIntField(processQueue, "mActiveIndex") == (int) args.get(3)
                                && ((List<?>) CakeReflection.getObjectField(args.get(2), "receivers")).get((int) args.get(3)) == args.get(4))
                            beforeDelivery(args.get(2), args.get(1), (int) args.get(3));
                    } catch (Throwable ignored) { /* original queue owns dispatch */ }
                    Object value = chain.proceed();
                    if (state == null) observeTerminal(args.get(2), (int) args.get(3), true);
                    return value;
                }));
            }
        }
        var record = CakeReflection.findClass(RECORD, classLoader);
        registeredFilter = CakeReflection.findClass(AM + "BroadcastFilter", classLoader);
        CakeReflection.findField(registeredFilter, "receiverList");
        CakeReflection.findField(registeredFilter, "packageName");
        for (String field : new String[]{"app", "pid", "uid", "userId"})
            CakeReflection.findField(CakeReflection.findClass(AM + "ReceiverList", classLoader), field);
        for (String field : new String[]{"intent", "receivers", "delivery", "callingUid", "callerPackage", "userId", "resolvedType"})
            CakeReflection.findField(record, field);
        delivered = deliveredState(record);
        success = (int) CakeReflection.getStaticObjectField(android.app.ActivityManager.class, "BROADCAST_SUCCESS");
        required = result.size();
        return result.toArray(new HookTarget[0]);
    }

    static int deliveredState(Class<?> record) {
        if (CakeReflection.findFieldIfExists(record, "DELIVERY_DELIVERED") != null)
            return CakeReflection.getStaticIntField(record, "DELIVERY_DELIVERED");
        // The constant may be inlined, but verify its meaning before enabling delivery tracking.
        if (!"DELIVERED".equals(CakeReflection.callStaticMethod(record, "deliveryStateToString",
                new Class<?>[]{int.class}, 1)))
            throw new IllegalStateException("Unsupported broadcast delivery state: " + record.getName());
        return 1;
    }

    static int scheduledState(Class<?> record) {
        if (CakeReflection.findFieldIfExists(record, "DELIVERY_SCHEDULED") != null)
            return CakeReflection.getStaticIntField(record, "DELIVERY_SCHEDULED");
        if (!"SCHEDULED".equals(CakeReflection.callStaticMethod(record, "deliveryStateToString",
                new Class<?>[]{int.class}, 4)))
            throw new IllegalStateException("Unsupported broadcast scheduled state: " + record.getName());
        return 4;
    }

    static Object[] deliveryStateArgs(int sdk) {
        // Android 17 appends the queue slot; the receiver index remains first.
        return sdk >= 37 ? new Object[]{int.class, int.class, String.class, int.class}
                : new Object[]{int.class, int.class, String.class};
    }

    static Object[] dispatchArgs(int sdk) {
        return sdk >= 37 ? new Object[]{AM + "BroadcastProcessQueue", RECORD, int.class, Intent.class}
                : new Object[]{AM + "BroadcastProcessQueue", RECORD, int.class};
    }

    static boolean collectsInController(int sdk, Class<?> ams) {
        // Some Android 15 builds moved collection to BroadcastController but kept BroadcastQueueModernImpl.
        return sdk >= 36 || (sdk == 35 && CakeReflection.findMethodExactIfExists(ams,
                "collectReceiverComponents", collectArgs(sdk)) == null);
    }

    static Object[] collectArgs(int sdk, Class<?> owner) {
        Object[] primary = collectArgs(sdk);
        // Android 16 can add included packages independently of the queue changes.
        if (sdk == 36 && CakeReflection.findMethodExactIfExists(owner, "collectReceiverComponents", primary) == null)
            return collectArgs(37);
        return primary;
    }

    static Object[] collectArgs(int sdk) {
        var args = new ArrayList<Object>(List.of(Intent.class, String.class, int.class));
        if (sdk >= 35) args.add(int.class);
        args.addAll(List.of(int[].class, int[].class));
        if (sdk >= 37) args.add(String[].class);
        return args.toArray();
    }

    static Object[] entryArgs(int sdk) {
        var args = new ArrayList<Object>(List.of(String.class, String.class, int.class, int.class, int.class, Intent.class, String.class));
        if (sdk >= 34) args.add("android.app.IApplicationThread");
        args.addAll(List.of(RECEIVER, int.class, String.class, Bundle.class, String.class, Bundle.class,
                boolean.class, boolean.class, int.class));
        if (sdk < 34) args.addAll(List.of(boolean.class, IBinder.class));
        else args.add(PRIVILEGES);
        if (sdk >= 33) args.add(int[].class);
        return args.toArray();
    }

    static Object[] directEntryArgs(int sdk) {
        var args = new ArrayList<Object>(List.of("android.app.IApplicationThread", String.class, Intent.class,
                String.class, RECEIVER, int.class, String.class, Bundle.class, String[].class, String[].class));
        if (sdk >= 33) args.add(String[].class);
        args.addAll(List.of(int.class, Bundle.class, boolean.class, boolean.class, int.class));
        return args.toArray();
    }

    private Method method(String owner, String name, Class<?> returns, Object... args) {
        Method method = CakeReflection.findMethodExact(owner, classLoader, name, args);
        if (method.getReturnType() != returns || !XposedInstance.deoptimize(method))
            throw new IllegalStateException("Unsupported broadcast contract: " + method);
        return method;
    }

    private Method methodWithFallback(String owner, String name, Class<?> returns, Object[] primary, Object[] fallback) {
        Method found = CakeReflection.findMethodExactIfExists(CakeReflection.findClass(owner, classLoader), name, primary);
        return method(owner, name, returns, found == null ? fallback : primary);
    }

    private static HookTarget hook(Method method, CakeHooker.ReplacementCallback callback) {
        return HookTarget.resolve(method.getName(), ignored -> List.of(method), ignored -> callback);
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == required) ready = true;
        else unhook();
    }

    @Override protected boolean isReady() { return ready; }

    @Override protected void onUnhooked() {
        synchronized (QUEUED) {
            ready = false;
            revision++;
            QUEUED.values().forEach(value -> cancel(value));
            QUEUED.clear();
            queuedSize = 0;
        }
    }

    private Object entry(Chain chain, int sdk) throws Throwable {
        Send next = null;
        var pi = PendingIntentDispatchHook.current();
        if (ready && pi != null && pi.broadcast()) try {
            var args = chain.getArgs();
            var authorization = PendingIntentDispatchHook.authorization(pi.actual());
            var media = PendingIntentDispatchHook.mediaBroadcast();
            int offset = threadedEntry ? 1 : 0;
            Intent intent = (Intent) args.get(offset + 5);
            String type = (String) args.get(offset + 6);
            int user = (int) args.get(offset + (sdk >= 34 ? 16 : 15));
            if ((!threadedEntry || args.get(0) == pi.appThread())
                    && pi.creatorUid() == (int) args.get(offset + 2) && pi.uid() == (int) args.get(offset + 3)
                    && pi.pid() == (int) args.get(offset + 4) && Objects.equals(pi.creatorPackage(), args.get(offset))) {
                if (authorization != null && authorization.matchesBroadcast(intent, type, user))
                    next = new Send(pi, authorization, null, intent, type, user, pi.creatorUid());
                else if (media != null && media.matchesDispatch(intent, user))
                    next = new Send(pi, null, media, intent, type, user, pi.creatorUid());
            }
        } catch (Throwable ignored) { /* unverified transport */ }
        return withSend(chain, next);
    }

    private Object directEntry(Chain chain) throws Throwable {
        Send next = null;
        if (ready) try {
            var args = chain.getArgs();
            var intent = (Intent) args.get(2);
            int user = (int) args.get(args.size() - 1);
            int uid = Binder.getCallingUid();
            var media = SendMediaButtonHook.takeReceiver(null, intent, uid, Binder.getCallingPid(), user);
            if (media != null && media.matchesDispatch(intent, user) && PendingIntentDispatchHook.current() == null)
                next = new Send(null, null, media, intent, (String) args.get(3), user, uid);
        } catch (Throwable ignored) { /* no direct media send evidence */ }
        return withSend(chain, next);
    }

    private Object withSend(Chain chain, Send next) throws Throwable {
        var previous = SEND.get();
        set(SEND, next);
        boolean accepted = false;
        try {
            Object result = chain.proceed();
            accepted = result instanceof Integer code && code == success;
            return result;
        } finally {
            set(SEND, previous);
            if (!accepted && next != null) for (Object record : next.records) complete(record, false);
            if (next != null) releaseReservation(next);
        }
    }

    private Object collect(Chain chain, int sdk) throws Throwable {
        Send send = SEND.get();
        Send next = null;
        if (ready && send != null && send.queryIntent == null && send.inScope()) try {
            var args = chain.getArgs();
            int[] users = (int[]) args.get(sdk >= 35 ? 4 : 3);
            Intent intent = (Intent) args.get(0);
            if (users.length == 1 && send.uid == (int) args.get(2)
                    && send.matches(intent, (String) args.get(1), users[0])
                    && send.canQueue() && reserve(send)) {
                send.queryIntent = intent;
                next = send;
            }
        } catch (Throwable ignored) { /* not the correlated broadcast query */ }
        var previous = QUERY.get();
        set(QUERY, next);
        try { return chain.proceed(); }
        finally { set(QUERY, previous); }
    }

    static boolean allowsQuery(Intent intent, String type, int user, ActivityInfo info) {
        var send = QUERY.get();
        if (send == null || send.queryIntent != intent || !send.inScope()) return false;
        try {
            return send.canQueue() && send.matches(intent, type, user) && send.matchesReceiver(info);
        } catch (Throwable ignored) { return false; }
    }

    private Object enqueue(Chain chain) throws Throwable {
        Object added = null;
        try { added = correlateRecord(chain.getArgs().get(0)); }
        catch (Throwable ignored) { /* instrumentation cannot suppress the enqueue */ }
        boolean returned = false;
        try {
            Object result = chain.proceed();
            returned = true;
            return result;
        } finally { if (!returned && added != null) complete(added, false); }
    }

    private Object correlateRecord(Object record) {
        Send send = SEND.get();
        if (ready && send != null && send.inScope()) try {
            var receivers = (List<?>) CakeReflection.getObjectField(record, "receivers");
            Intent intent = (Intent) CakeReflection.getObjectField(record, "intent");
            if (receivers != null && !receivers.isEmpty() && receivers.size() <= 32
                    && send.uid == CakeReflection.getIntField(record, "callingUid")
                    && (send.pi == null || Objects.equals(send.pi.creatorPackage(), CakeReflection.getObjectField(record, "callerPackage")))
                    && send.matches(intent, (String) CakeReflection.getObjectField(record, "resolvedType"),
                            CakeReflection.getIntField(record, "userId")) && register(record, send, receivers)) return record;
        } catch (Throwable ignored) { /* unmatched records retain ordinary behavior */ }
        return null;
    }

    private Object replace(Chain chain) throws Throwable {
        Object replaced = chain.proceed();
        if (replaced != null) try {
            // A replacement gets only its own send evidence; the old record's grant is retired.
            complete(replaced, false);
            correlateRecord(chain.getArgs().get(0));
        } catch (Throwable ignored) { /* retain platform replacement result */ }
        return replaced;
    }

    private boolean register(Object record, Send send, List<?> receivers) {
        synchronized (QUEUED) {
            if (!ready || !send.inScope() || QUEUED.containsKey(record) || !send.canQueue()
                    || (!send.reserved && !reserve(send))) return false;
            var deliveries = new ArrayList<Delivery>();
            for (int index = 0; index < receivers.size(); index++) {
                Object receiver = receivers.get(index);
                if (send.enqueued.contains(receiver)) continue;
                RegisteredReceiver registered = null;
                if (receiver instanceof ResolveInfo manifest) {
                    if (!send.matchesReceiver(manifest.activityInfo)) continue;
                } else {
                    if (!registeredFilter.isInstance(receiver)) continue;
                    registered = registeredReceiver(receiver, send.user);
                    if (registered == null || !send.matchesRegistration(receiver, registered)) continue;
                }
                deliveries.add(new Delivery(receiver, registered));
            }
            if (deliveries.isEmpty() || send.enqueued.size() + deliveries.size() > 32) return false;
            var value = new Queued(send, deliveries, SystemClock.elapsedRealtime() + QUEUE_TTL_MS,
                    () -> complete(record, false));
            if (!Handlers.binder.postDelayed(value.expire, QUEUE_TTL_MS)) return false;
            deliveries.removeIf(delivery -> send.authorization != null && !(delivery.receiver instanceof ResolveInfo manifest
                    ? send.authorization.enqueueBroadcast(manifest.activityInfo)
                    : send.authorization.enqueueRegisteredReceiver(delivery.receiver, delivery.registered.info(), send.user, delivery.registered.pkg())));
            if (deliveries.isEmpty()) {
                Handlers.binder.removeCallbacks(value.expire);
                return false;
            }
            QUEUED.put(record, value);
            queuedSize = QUEUED.size();
            releaseReservation(send);
            send.records.add(record);
            for (var delivery : deliveries) send.enqueued.add(delivery.receiver);
            // The actual queued target is already resolved. Recover once here; delayed
            // dispatch must not renew the original media protection window.
            if (send.media != null && send.media.canRecover()) for (var delivery : deliveries) {
                try {
                    delivery.recovery = ComponentStartRecovery.request(delivery.receiver instanceof ResolveInfo manifest
                                    ? manifest.activityInfo.applicationInfo : delivery.registered.info(),
                            BackgroundStartProtection.Kind.MEDIA, send.media.recoveryDeadline());
                } catch (RuntimeException | LinkageError ignored) { /* keep original enqueue */ }
            }
            return true;
        }
    }

    private static boolean reserve(Send send) {
        synchronized (QUEUED) {
            if (send.reserved || QUEUED.size() + reservations >= 256) return false;
            send.reserved = true;
            reservations++;
            return true;
        }
    }

    private static void releaseReservation(Send send) {
        synchronized (QUEUED) {
            if (send.reserved) {
                send.reserved = false;
                reservations--;
            }
        }
    }

    private void beforeDelivery(Object record, Object process, int index) {
        if (queuedSize == 0 || process == null) return;
        synchronized (QUEUED) {
            var value = QUEUED.get(record);
            if (value == null || !value.current()) return;
            var receivers = (List<?>) CakeReflection.getObjectField(record, "receivers");
            if (index < 0 || index >= receivers.size()) return;
            var delivery = value.delivery(receivers.get(index));
            if (delivery == null || delivery.terminal || delivery.process != null) return;
            if (delivery.registered != null) {
                if (delivery.current(value.send) && delivery.registered.process() == process) delivery.process = process;
                return;
            }
            if (!(delivery.receiver instanceof ResolveInfo manifest)) return;
            var info = manifest.activityInfo;
            var app = (android.content.pm.ApplicationInfo) CakeReflection.getObjectField(process, "info");
            if (app == null
                    || CakeReflection.getIntField(process, "uid") != info.applicationInfo.uid
                    || !Objects.equals(info.processName, CakeReflection.getObjectField(process, "processName"))) return;
            var packages = (List<android.content.pm.VersionedPackage>) CakeReflection.callMethod(process, "getPackageListWithVersionCode");
            if (packages == null || packages.stream().noneMatch(owner -> info.packageName.equals(owner.getPackageName())
                    && owner.getLongVersionCode() == CakeReflection.getLongField(info.applicationInfo, "longVersionCode"))) return;
            delivery.process = process;
        }
    }

    static boolean allowsRegisteredDelivery(Object record, Object filter, Object process, int index, boolean dispatching) {
        if (queuedSize == 0) return false;
        synchronized (QUEUED) {
            var value = QUEUED.get(record);
            var delivery = value == null ? null : value.delivery(filter);
            if (delivery == null || delivery.terminal || delivery.registered == null || delivery.registered.process() != process) return false;
            try {
                var receivers = (List<?>) CakeReflection.getObjectField(record, "receivers");
                if (!matchesDeliveryReceiver(receivers, filter, index)
                        || !value.current() || !delivery.current(value.send)) return false;
                if (dispatching) delivery.process = process;
                return true;
            } catch (Throwable ignored) { return false; }
        }
    }


    private static RegisteredReceiver registeredReceiver(Object filter, int user) {
        Object list = CakeReflection.getObjectField(filter, "receiverList");
        if (!(list instanceof List<?> registrations) || !containsRegistration(registrations, filter)) return null;
        Object process = CakeReflection.getObjectField(list, "app");
        if (process == null || CakeReflection.getIntField(list, "userId") != user) return null;
        int pid = CakeReflection.getIntField(list, "pid");
        int uid = CakeReflection.getIntField(list, "uid");
        if (pid <= 0 || pid != CakeReflection.getIntField(process, "mPid")
                || uid != CakeReflection.getIntField(process, "uid")) return null;
        var app = (android.content.pm.ApplicationInfo) CakeReflection.getObjectField(process, "info");
        var pkg = (String) CakeReflection.getObjectField(filter, "packageName");
        if (app == null || app.uid != uid || pkg == null) return null;
        var packages = (List<android.content.pm.VersionedPackage>) CakeReflection.callMethod(process, "getPackageListWithVersionCode");
        if (packages == null) return null;
        for (var owner : packages) if (pkg.equals(owner.getPackageName())) {
            var info = new ApplicationInfo(app);
            info.packageName = pkg;
            CakeReflection.setLongField(info, "longVersionCode", owner.getLongVersionCode());
            return new RegisteredReceiver(list, process, app, info, pkg, pid);
        }
        return null;
    }

    static boolean matchesDeliveryReceiver(List<?> receivers, Object filter, int index) {
        return index < 0 ? containsRegistration(receivers, filter)
                : index < receivers.size() && receivers.get(index) == filter;
    }

    static boolean containsRegistration(List<?> filters, Object requested) {
        for (Object filter : filters) if (filter == requested) return true;
        return false;
    }

    public record Registration(Object filter, ApplicationInfo info, String packageName) {}

    static Object receiverResolver(int sdk, Object ams) {
        if (sdk >= 36 || (sdk == 35 && CakeReflection.findFieldIfExists(ams.getClass(), "mReceiverResolver") == null))
            ams = CakeReflection.getObjectField(ams, "mBroadcastController");
        return CakeReflection.getObjectField(ams, "mReceiverResolver");
    }

    /** Used only during Binder preparation, before any recovery is requested. */
    public static List<Registration> resolveRegistrations(Intent intent, String type, int user) {
        if (intent == null || intent.getComponent() != null || user < 0) return List.of();
        var ams = ActivityManagerService.getInstance();
        int sdk = Build.VERSION.SDK_INT;
        var argTypes = sdk <= 32 ? new Class<?>[]{Intent.class, String.class, boolean.class, int.class}
                : new Class<?>[]{CakeReflection.findClass("com.android.server.pm.snapshot.PackageDataSnapshot", ams.getClass().getClassLoader()),
                        Intent.class, String.class, boolean.class, int.class};
        Intent query = NotificationIntents.routingCopy(intent).addFlags(Intent.FLAG_EXCLUDE_STOPPED_PACKAGES);
        Object snapshot = sdk <= 32 ? null : CakeReflection.callMethod(CakeReflection.callMethod(ams, "getPackageManagerInternal"), "snapshot");
        Object[] args = sdk <= 32 ? new Object[]{query, type, false, user} : new Object[]{snapshot, query, type, false, user};
        synchronized (ams) {
            Object resolver = receiverResolver(sdk, ams);
            Object matches = CakeReflection.callMethod(resolver, "queryIntent", argTypes, args);
            if (matches == null) return List.of();
            if (!(matches instanceof List<?> result) || result.size() > 32) return null;
            var registrations = new ArrayList<Registration>();
            for (Object filter : result) {
                var registered = registeredReceiver(filter, user);
                if (registered == null) return null;
                if (query.getPackage() == null || query.getPackage().equals(registered.pkg()))
                    registrations.add(new Registration(filter, new ApplicationInfo(registered.info()), registered.pkg()));
            }
            return List.copyOf(registrations);
        }
    }

    private record RegisteredReceiver(Object list, Object process, ApplicationInfo processInfo, ApplicationInfo info, String pkg, int pid) {
        boolean matches(RegisteredReceiver actual) {
            return actual != null && actual.list == list && actual.process == process && actual.processInfo == processInfo
                    && actual.pid == pid && pkg.equals(actual.pkg)
                    && CakeReflection.getLongField(info, "longVersionCode") == CakeReflection.getLongField(actual.info, "longVersionCode");
        }
    }

    public static void onProcessRemoved(Object process) {
        if (queuedSize == 0) return;
        synchronized (QUEUED) {
            QUEUED.values().removeIf(value -> value.deliveries.stream().anyMatch(delivery -> delivery.process == process
                    || delivery.registered != null && delivery.registered.process() == process) && cancel(value));
            queuedSize = QUEUED.size();
        }
    }

    /** Old sends cannot enroll again after user or package changes. */
    public static void invalidateQueued() {
        synchronized (QUEUED) {
            revision++;
            QUEUED.values().removeIf(InteractionBroadcastHook::cancel);
            queuedSize = QUEUED.size();
        }
    }

    private Object history(Chain chain) throws Throwable {
        Object result = chain.proceed();
        observeTerminal(chain.getArgs().get(0), 0, false);
        return result;
    }

    private Object split(Chain chain) throws Throwable {
        Object result = chain.proceed();
        if (result == null || queuedSize == 0) return result;
        try {
            synchronized (QUEUED) {
                var source = QUEUED.get(chain.getThisObject());
                if (source == null || !source.current()) return result;
                if (QUEUED.size() + reservations >= 256) { complete(chain.getThisObject(), false); return result; }
                var receivers = (List<?>) CakeReflection.getObjectField(result, "receivers");
                if (CakeReflection.getObjectField(result, "intent") != CakeReflection.getObjectField(chain.getThisObject(), "intent")
                        || receivers == null || receivers.size() > 32) return result;
                var moved = new ArrayList<Delivery>();
                for (var delivery : source.deliveries)
                    if (!delivery.terminal && containsRegistration(receivers, delivery.receiver)) moved.add(delivery);
                if (moved.isEmpty()) return result;
                long remaining = source.expiresAt - SystemClock.elapsedRealtime();
                var child = new Queued(source.send, moved, source.expiresAt, () -> complete(result, false));
                if (remaining <= 0 || !Handlers.binder.postDelayed(child.expire, remaining)) {
                    complete(chain.getThisObject(), false);
                    return result;
                }
                source.deliveries.removeAll(moved);
                QUEUED.put(result, child);
                queuedSize = QUEUED.size();
                if (source.deliveries.isEmpty()) complete(chain.getThisObject(), true);
            }
        } catch (Throwable ignored) { /* an unverified split never gains authorization */ }
        return result;
    }

    private Object deliveryState(Chain chain) throws Throwable {
        Object result = chain.proceed();
        observeTerminal(chain.getThisObject(), (int) chain.getArgs().get(0), true);
        return result;
    }

    private void observeTerminal(Object record, int index, boolean modern) {
        if (queuedSize == 0) return;
        synchronized (QUEUED) {
            var value = QUEUED.get(record);
            if (value == null) return;
            try {
                int[] states = (int[]) CakeReflection.getObjectField(record, "delivery");
                var receivers = (List<?>) CakeReflection.getObjectField(record, "receivers");
                // Legacy splitRecipientsLocked removes receiver references but retains the
                // original, longer delivery array; subsequent state writes use current indices.
                if (states.length < receivers.size() || modern && states.length != receivers.size()) {
                    complete(record, false);
                    return;
                }
                for (var delivery : value.deliveries) {
                    if (delivery.terminal) continue;
                    int actualIndex = identityIndex(receivers, delivery.receiver);
                    if (actualIndex < 0) { complete(record, false); return; }
                    if (!modern || actualIndex == index && Boolean.TRUE.equals(terminal.invoke(null, states[actualIndex]))) {
                        delivery.terminal = true;
                        if (states[actualIndex] != delivered || delivery.process == null || !value.current()
                                || !delivery.current(value.send)) cancelDelivery(value.send, delivery);
                    }
                }
                if (value.deliveries.stream().allMatch(delivery -> delivery.terminal)) complete(record, true);
            } catch (Throwable ignored) { complete(record, false); }
        }
    }

    private static void complete(Object record, boolean accepted) {
        synchronized (QUEUED) {
            Queued value = QUEUED.remove(record);
            queuedSize = QUEUED.size();
            if (value != null) {
                if (accepted) Handlers.binder.removeCallbacks(value.expire);
                else cancel(value);
            }
        }
    }

    private static boolean cancel(Queued value) {
        try {
            Handlers.binder.removeCallbacks(value.expire);
            for (var delivery : value.deliveries) {
                delivery.terminal = true;
                cancelDelivery(value.send, delivery);
            }
        } catch (Throwable ignored) { /* cleanup must not change platform delivery */ }
        return true;
    }

    private static void cancelDelivery(Send send, Delivery failed) {
        failed.cancel();
        if (send.authorization == null) return;
        ApplicationInfo owner = failed.owner();
        if (owner == null) return;
        // Another receiver in this operation may still need the same owner's protection.
        synchronized (QUEUED) {
            for (var queued : QUEUED.values()) {
                if (queued.send != send) continue;
                for (var delivery : queued.deliveries) {
                    var other = delivery.owner();
                    if (!delivery.terminal && other != null && other.uid == owner.uid
                            && Objects.equals(other.packageName, owner.packageName)) return;
                }
            }
            send.authorization.cancelBroadcastOwner(owner);
        }
    }

    private static <T> void set(ThreadLocal<T> local, T value) {
        if (value == null) local.remove();
        else local.set(value);
    }

    private static final class Send {
        final PendingIntentDispatchHook.Dispatch pi;
        final DispatchAuthorization authorization;
        final SendMediaButtonHook.MediaReceiver media;
        final Intent intent;
        final String type;
        final int user, uid;
        final long queueRevision = revision;
        Intent queryIntent;
        final List<Object> records = new ArrayList<>();
        final java.util.Set<Object> enqueued = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        boolean reserved;

        Send(PendingIntentDispatchHook.Dispatch pi, DispatchAuthorization authorization,
                SendMediaButtonHook.MediaReceiver media, Intent intent, String type, int user, int uid) {
            this.pi = pi;
            this.authorization = authorization;
            this.media = media;
            this.intent = NotificationIntents.routingCopy(intent);
            this.type = type;
            this.user = user;
            this.uid = uid;
        }

        boolean inScope() { return queueRevision == revision && PendingIntentDispatchHook.current() == pi; }

        boolean canQueue() { return authorization == null || authorization.canQueueBroadcast(); }

        boolean matches(Intent intent, String type, int user) {
            return authorization != null ? authorization.matchesBroadcast(intent, type, user)
                    : this.user == user && Objects.equals(this.type, type) && media.matchesDispatch(intent, user)
                    && NotificationIntents.sameResolvedFilter(this.intent, intent);
        }

        boolean matchesReceiver(ActivityInfo info) {
            if (queueRevision != revision) return false;
            if (authorization != null) return authorization.matchesReceiver(info);
            var component = intent.getComponent();
            return media.matchesReceiver(info, user) && info.applicationInfo != null
                    && info.applicationInfo.uid >= 0 && (info.flags & ActivityInfo.FLAG_SINGLE_USER) == 0
                    && user == android.os.UserHandle.getUserHandleForUid(info.applicationInfo.uid).hashCode()
                    && (component == null || component.getPackageName().equals(info.packageName) && component.getClassName().equals(info.name));
        }

        boolean matchesRegistration(Object filter, RegisteredReceiver registered) {
            return authorization != null
                    ? authorization.matchesRegisteredReceiver(filter, registered.info(), user, registered.pkg())
                    : media.allowsRegisteredReceiver() && intent.getComponent() == null
                            && (intent.getPackage() == null || intent.getPackage().equals(registered.pkg()));
        }
    }

    private static final class Queued {
        final Send send;
        final List<Delivery> deliveries;
        final long expiresAt;
        final Runnable expire;

        Queued(Send send, List<Delivery> deliveries, long expiresAt, Runnable expire) {
            this.send = send;
            this.deliveries = deliveries;
            this.expiresAt = expiresAt;
            this.expire = expire;
        }

        boolean current() {
            return send.queueRevision == revision && expiresAt > SystemClock.elapsedRealtime()
                    && (send.authorization != null ? send.authorization.broadcastCurrent() : send.media.isCurrent());
        }

        Delivery delivery(Object receiver) {
            for (var delivery : deliveries) if (delivery.receiver == receiver) return delivery;
            return null;
        }
    }

    static int identityIndex(List<?> values, Object target) {
        for (int i = 0; i < values.size(); i++) if (values.get(i) == target) return i;
        return -1;
    }

    private static final class Delivery {
        final Object receiver;
        final RegisteredReceiver registered;
        Object process;
        boolean terminal;
        BackgroundStartProtection.Lease recovery;

        Delivery(Object receiver, RegisteredReceiver registered) {
            this.receiver = receiver;
            this.registered = registered;
        }

        boolean current(Send send) {
            return receiver instanceof ResolveInfo manifest ? send.matchesReceiver(manifest.activityInfo)
                    : registered != null && registered.matches(registeredReceiver(receiver, send.user))
                            && send.matchesRegistration(receiver, registered);
        }

        void cancel() {
            if (recovery != null) ComponentStartRecovery.cancel(recovery);
        }

        ApplicationInfo owner() {
            return receiver instanceof ResolveInfo manifest ? manifest.activityInfo.applicationInfo
                    : registered == null ? null : registered.info();
        }
    }
}
