package io.github.adkimsm.cirno.hooks.systemui.tile;

import static org.junit.Assert.*;

import android.content.ComponentName;
import android.os.Binder;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.lang.reflect.InvocationTargetException;
import java.util.IdentityHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Arrays;
import io.github.libxposed.api.XposedInterface.Chain;

/** Real callback execution across threads; does not install platform hooks or use Binder IPC. */
@RunWith(AndroidJUnit4.class)
public class TileCallbackTest {
    public static final class PendingManager {
        public boolean hasPendingBind() { return true; }
    }
    public static final class PendingTile {
        public final android.service.quicksettings.Tile mTile;
        public final PendingManager mServiceManager = new PendingManager();
        PendingTile() throws Exception {
            var constructor = android.service.quicksettings.Tile.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            mTile = constructor.newInstance();
        }
        public boolean isAvailable() { return true; }
    }
    public static final class DisplayState { public int state; }
    public static final class BinderWrapper {
        public Object mService;
    }
    public static final class BinderManager {
        public java.util.Optional<BinderWrapper> mOptionalWrapper;
    }

    @SuppressWarnings("unchecked")
    @Test public void binderBoundaryChecksExactProxyAndTokenAndFinishesOnlySuccessfulSends() throws Throwable {
        var hook = new TileInteractionHook(getClass().getClassLoader());
        setField(hook, "ready", true);
        setField(hook, "binderClick", true);
        var manager = new BinderManager();
        var wrapper = new BinderWrapper();
        Object proxy = new Object();
        wrapper.mService = proxy;
        manager.mOptionalWrapper = java.util.Optional.of(wrapper);
        var dialog = new Binder();
        var finishCount = new AtomicInteger();
        var outcome = new AtomicInteger(-1);
        var prepareCount = new AtomicInteger();
        var api = (io.github.adkimsm.cirno.binder.IHookInteractionService) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{io.github.adkimsm.cirno.binder.IHookInteractionService.class},
                (target, method, args) -> {
                    if (method.getName().equals("prepare")) {
                        prepareCount.incrementAndGet();
                        var reply = new android.os.Bundle();
                        reply.putLong(io.github.adkimsm.cirno.binder.InteractionProtocol.SERVER_EPOCH, 7);
                        reply.putInt(io.github.adkimsm.cirno.binder.InteractionProtocol.STATUS,
                                io.github.adkimsm.cirno.binder.InteractionProtocol.READY);
                        return reply;
                    }
                    if (method.getName().equals("finish")) {
                        finishCount.incrementAndGet();
                        outcome.set((int) args[2]);
                        return null;
                    }
                    throw new AssertionError(method.getName());
                });
        var connection = new io.github.adkimsm.cirno.hooks.systemui.SystemUiInteractionClient.Connection(api, new Binder(), 7, 0);
        Class<?> type = Class.forName(TileInteractionHook.class.getName() + "$Click");
        var constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object click = constructor.newInstance(manager, new ComponentName("app", "app.Tile"), 0, null,
                dialog, new Binder(), connection);
        var deadline = type.getDeclaredField("expiresAt");
        deadline.setAccessible(true);
        deadline.setLong(click, SystemClock.elapsedRealtime() + 5_000);
        var operation = type.getDeclaredField("operation");
        operation.setAccessible(true);
        operation.set(click, new Binder());
        var map = TileInteractionHook.class.getDeclaredField("clicks");
        map.setAccessible(true);
        var entries = (IdentityHashMap<Object, Object>) map.get(hook);
        var delivering = TileInteractionHook.class.getDeclaredField("deliveringClick");
        delivering.setAccessible(true);
        var source = (ThreadLocal<Object>) delivering.get(hook);
        entries.put(manager, click);
        source.set(click);
        try {
            invoke(hook, "sendClick", new Object(), new Object[]{dialog}, () -> {});
            invoke(hook, "sendClick", proxy, new Object[]{new Binder()}, () -> {});
            assertEquals(0, prepareCount.get());
            invoke(hook, "sendClick", proxy, new Object[]{dialog}, () -> {}); // void Binder return is success
            assertEquals(1, prepareCount.get());
            assertEquals(1, finishCount.get());
            assertEquals(1, outcome.get());
            assertFalse(entries.containsKey(manager));
            entries.put(manager, click);
            try {
                invoke(hook, "sendClick", proxy, new Object[]{dialog}, () -> { throw new android.os.RemoteException("dead"); });
                fail("Original Binder failure must propagate");
            } catch (android.os.RemoteException expected) {
                assertEquals(2, finishCount.get());
                assertEquals(0, outcome.get());
            }
        } finally { source.remove(); entries.clear(); }
    }
    public static final class RetryManager {
        public boolean mBound = true, mIsBound;
        public boolean mUnbindImmediate;
        public final android.os.Handler mHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        public final java.util.concurrent.Executor mExecutor = Runnable::run;
        final AtomicInteger calls = new AtomicInteger();
        public void setBindService(boolean bind) {
            if (mUnbindImmediate) { mUnbindImmediate = false; return; }
            calls.incrementAndGet();
        }
    }

    @SuppressWarnings("unchecked")
    @Test public void aRealClickCanRetryOnlyOnceEvenWhenThePlatformBindFails() throws Exception {
        var hook = new TileInteractionHook(getClass().getClassLoader());
        setField(hook, "ready", true);
        var manager = new RetryManager();
        manager.mUnbindImmediate = true; // platform flush cancellation is not a bind attempt
        Class<?> clickType = Class.forName(TileInteractionHook.class.getName() + "$Click");
        var constructor = clickType.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object click = constructor.newInstance(manager, new ComponentName("app", "app.Tile"), 0, null,
                new Binder(), new Binder(), null);
        var deadline = clickType.getDeclaredField("expiresAt");
        deadline.setAccessible(true);
        deadline.setLong(click, SystemClock.elapsedRealtime() + 5_000);
        var map = TileInteractionHook.class.getDeclaredField("clicks");
        map.setAccessible(true);
        ((IdentityHashMap<Object, Object>) map.get(hook)).put(manager, click);
        var retry = TileInteractionHook.class.getDeclaredMethod("retry", clickType);
        retry.setAccessible(true);
        retry.invoke(hook, click);
        retry.invoke(hook, click);
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        assertEquals(1, manager.calls.get());
        assertFalse(manager.mIsBound);
        assertTrue(manager.mBound);
    }
    public static final class LegacyServices extends Binder {
        public final android.util.ArrayMap<Object, Object> mServices = new android.util.ArrayMap<>();
    }
    public static final class LegacyServiceManager {
        public final Object mStateManager;
        LegacyServiceManager(Object manager) { mStateManager = manager; }
    }
    public static final class LegacyManager {
        public final android.content.Intent mIntent = new android.content.Intent();
        public final android.os.Handler mHandler;
        final LegacyServices owner;
        final java.util.concurrent.CountDownLatch invoked = new java.util.concurrent.CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();
        volatile boolean heldMonitor, hadClick;
        final ThreadLocal<?> click;
        LegacyManager(android.os.Handler handler, LegacyServices owner, ThreadLocal<?> click) {
            mHandler = handler; this.owner = owner; this.click = click;
            var extras = new android.os.Bundle();
            extras.putBinder("test.service", owner);
            mIntent.replaceExtras(extras);
        }
        public void setBindService(boolean bind) {
            heldMonitor = Thread.holdsLock(owner.mServices);
            hadClick = click.get() != null;
            calls.incrementAndGet();
            invoked.countDown();
        }
    }

    @SuppressWarnings("unchecked")
    @Test public void legacyHeldMonitorBindRunsOnOriginalHandlerWithoutBorrowingClick() throws Throwable {
        var thread = new android.os.HandlerThread("tile-test");
        thread.start();
        try {
            var hook = new TileInteractionHook(getClass().getClassLoader());
            setField(hook, "ready", true);
            setField(hook, "tileServicesClass", LegacyServices.class);
            setField(hook, "platformServiceKey", "test.service");
            var sourceField = TileInteractionHook.class.getDeclaredField("buildingClick");
            sourceField.setAccessible(true);
            var source = (ThreadLocal<Object>) sourceField.get(hook);
            var owner = new LegacyServices();
            var manager = new LegacyManager(new android.os.Handler(thread.getLooper()), owner, source);
            owner.mServices.put(new Object(), new LegacyServiceManager(manager));
            var dispatch = TileInteractionHook.class.getDeclaredMethod("dispatchLegacyBind", Object.class);
            dispatch.setAccessible(true);
            assertFalse((boolean) dispatch.invoke(hook, manager)); // ordinary calls stay synchronous
            synchronized (owner.mServices) {
                source.set(new Object());
                try { assertTrue((boolean) dispatch.invoke(hook, manager)); }
                finally { source.remove(); }
                assertEquals(0, manager.calls.get());
            }
            assertTrue(manager.invoked.await(5, TimeUnit.SECONDS));
            assertEquals(1, manager.calls.get());
            assertFalse(manager.heldMonitor);
            assertFalse(manager.hadClick);
        } finally { thread.quitSafely(); thread.join(5_000); }
    }

    @Test public void removedLegacyManagerCannotRunQueuedBind() throws Exception {
        var thread = new android.os.HandlerThread("tile-removed-test");
        thread.start();
        try {
            var hook = new TileInteractionHook(getClass().getClassLoader());
            setField(hook, "ready", true);
            setField(hook, "tileServicesClass", LegacyServices.class);
            setField(hook, "platformServiceKey", "test.service");
            var handler = new android.os.Handler(thread.getLooper());
            var owner = new LegacyServices();
            var manager = new LegacyManager(handler, owner, new ThreadLocal<>());
            var dispatch = TileInteractionHook.class.getDeclaredMethod("dispatchLegacyBind", Object.class);
            dispatch.setAccessible(true);
            synchronized (owner.mServices) {
                owner.mServices.put(new Object(), new LegacyServiceManager(manager));
                assertTrue((boolean) dispatch.invoke(hook, manager));
                owner.mServices.clear();
            }
            var drained = new java.util.concurrent.CountDownLatch(1);
            handler.post(drained::countDown);
            assertTrue(drained.await(5, TimeUnit.SECONDS));
            assertEquals(0, manager.calls.get());
        } finally { thread.quitSafely(); thread.join(5_000); }
    }

    @Test public void legacyUnbindCancelsOriginalHandlerCallbackBeforeItRuns() throws Exception {
        var thread = new android.os.HandlerThread("tile-cancel-test");
        thread.start();
        var release = new java.util.concurrent.CountDownLatch(1);
        try {
            var hook = new TileInteractionHook(getClass().getClassLoader());
            setField(hook, "ready", true);
            setField(hook, "tileServicesClass", LegacyServices.class);
            setField(hook, "platformServiceKey", "test.service");
            var handler = new android.os.Handler(thread.getLooper());
            var blocked = new java.util.concurrent.CountDownLatch(1);
            handler.post(() -> {
                blocked.countDown();
                try { release.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException error) { Thread.currentThread().interrupt(); }
            });
            assertTrue(blocked.await(5, TimeUnit.SECONDS));
            var owner = new LegacyServices();
            var manager = new LegacyManager(handler, owner, new ThreadLocal<>());
            owner.mServices.put(new Object(), new LegacyServiceManager(manager));
            var dispatch = TileInteractionHook.class.getDeclaredMethod("dispatchLegacyBind", Object.class);
            dispatch.setAccessible(true);
            synchronized (owner.mServices) { assertTrue((boolean) dispatch.invoke(hook, manager)); }
            var cancel = TileInteractionHook.class.getDeclaredMethod("cancelDispatch", Object.class);
            cancel.setAccessible(true);
            cancel.invoke(hook, manager);
            release.countDown();
            var drained = new java.util.concurrent.CountDownLatch(1);
            handler.post(drained::countDown);
            assertTrue(drained.await(5, TimeUnit.SECONDS));
            assertEquals(0, manager.calls.get());
        } finally { release.countDown(); thread.quitSafely(); thread.join(5_000); }
    }

    private static void setField(TileInteractionHook hook, String name, Object value) throws Exception {
        var field = TileInteractionHook.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(hook, value);
    }

    @SuppressWarnings("unchecked")
    @Test public void pendingViewKeepsUnavailableStateAndOriginalAccessibilityClickListener() throws Throwable {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                var hook = new TileInteractionHook(getClass().getClassLoader());
                var ready = TileInteractionHook.class.getDeclaredField("ready");
                ready.setAccessible(true);
                ready.setBoolean(hook, true);
                var view = new android.view.View(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getTargetContext());
                var tile = new PendingTile();
                var views = TileInteractionHook.class.getDeclaredField("tileViews");
                views.setAccessible(true);
                ((java.util.Map<Object, java.lang.ref.WeakReference<Object>>) views.get(hook))
                        .put(view, new java.lang.ref.WeakReference<>(tile));
                var calls = new AtomicInteger();
                view.setOnClickListener(ignored -> calls.incrementAndGet());
                var shown = new DisplayState(); // STATE_UNAVAILABLE, left unchanged
                invoke(hook, "updateView", view, new Object[]{shown}, () -> view.setClickable(false));
                assertEquals(0, shown.state);
                assertEquals(android.service.quicksettings.Tile.STATE_INACTIVE, tile.mTile.getState());
                assertTrue(view.isClickable());
                assertTrue(view.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null));
                assertEquals(1, calls.get());
                tile.mTile.setState(android.service.quicksettings.Tile.STATE_UNAVAILABLE);
                invoke(hook, "updateView", view, new Object[]{shown}, () -> view.setClickable(false));
                assertFalse(view.isClickable());
                assertEquals(1, calls.get());
            } catch (Throwable error) { throw new AssertionError(error); }
        });
    }

    @SuppressWarnings("unchecked")
    @Test public void queuedBindCarriesOnlyItsOriginalManagerAndOperation() throws Throwable {
        var hook = new TileInteractionHook(getClass().getClassLoader());
        var ready = TileInteractionHook.class.getDeclaredField("ready");
        ready.setAccessible(true);
        ready.setBoolean(hook, true);
        Class<?> type = Class.forName(TileInteractionHook.class.getName() + "$Click");
        var constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object manager = new Object(), executor = new Object();
        Object click = constructor.newInstance(manager, new ComponentName("app", "app.Tile"), 0, null,
                new Binder(), new Binder(), null);
        var deadline = type.getDeclaredField("expiresAt");
        deadline.setAccessible(true);
        deadline.setLong(click, SystemClock.elapsedRealtime() + 5_000);
        var mapField = TileInteractionHook.class.getDeclaredField("clicks");
        mapField.setAccessible(true);
        var entries = (IdentityHashMap<Object, Object>) mapField.get(hook);
        entries.put(manager, click);
        var sourceField = TileInteractionHook.class.getDeclaredField("bindingClick");
        sourceField.setAccessible(true);
        var source = (ThreadLocal<Object>) sourceField.get(hook);
        var executorField = TileInteractionHook.class.getDeclaredField("bindingExecutor");
        executorField.setAccessible(true);
        var executorScope = (ThreadLocal<Object>) executorField.get(hook);
        var bindSource = TileInteractionHook.class.getDeclaredMethod("bindSource", Object.class);
        bindSource.setAccessible(true);
        assertNull(bindSource.invoke(hook, manager)); // a live manager cache alone grants nothing
        source.set(click);
        executorScope.set(executor);
        var calls = new AtomicInteger();
        Runnable original = () -> {
            try {
                assertSame(click, bindSource.invoke(hook, manager));
                assertNull(bindSource.invoke(hook, new Object()));
                calls.incrementAndGet();
            } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        };
        Object[] args = {original};
        Runnable[] queued = new Runnable[1];
        Chain chain = (Chain) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Chain.class},
                (proxy, method, values) -> switch (method.getName()) {
                    case "getArgs" -> Arrays.asList(args);
                    case "getThisObject" -> executor;
                    case "proceed" -> {
                        var actual = values == null || values.length == 0 ? args : (Object[]) values[0];
                        queued[0] = (Runnable) actual[0];
                        yield null;
                    }
                    default -> throw new AssertionError(method.getName());
                });
        var post = TileInteractionHook.class.getDeclaredMethod("post", Chain.class, int.class, boolean.class);
        post.setAccessible(true);
        try { post.invoke(hook, chain, 0, true); }
        catch (InvocationTargetException error) { throw error.getCause(); }
        source.remove(); executorScope.remove();
        assertNotSame(original, queued[0]);
        var task = new FutureTask<>(() -> { queued[0].run(); assertNull(source.get()); return null; });
        new Thread(task).start(); task.get(5, TimeUnit.SECONDS);
        assertEquals(1, calls.get());
        entries.clear();
        assertNull(bindSource.invoke(hook, manager));
    }

    @SuppressWarnings("unchecked")
    @Test public void carriesExactClickAndExecutorAcrossThreadsAndRestoresScope() throws Exception {
        var hook = new TileInteractionHook(getClass().getClassLoader());
        var ready = TileInteractionHook.class.getDeclaredField("ready");
        ready.setAccessible(true);
        ready.setBoolean(hook, true);
        Class<?> clickType = Class.forName(TileInteractionHook.class.getName() + "$Click");
        var constructor = clickType.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object manager = new Object(), executor = new Object();
        Object click = constructor.newInstance(manager, new ComponentName("app", "app.Tile"), 0, null,
                new Binder(), new Binder(), null);
        var deadline = clickType.getDeclaredField("expiresAt");
        deadline.setAccessible(true);
        deadline.setLong(click, SystemClock.elapsedRealtime() + 5_000);
        var entriesField = TileInteractionHook.class.getDeclaredField("clicks");
        entriesField.setAccessible(true);
        var entries = (IdentityHashMap<Object, Object>) entriesField.get(hook);
        entries.put(manager, click);
        var clickField = TileInteractionHook.class.getDeclaredField("activityClick");
        clickField.setAccessible(true);
        var clickScope = (ThreadLocal<Object>) clickField.get(hook);
        var executorField = TileInteractionHook.class.getDeclaredField("activityExecutor");
        executorField.setAccessible(true);
        var executorScope = (ThreadLocal<Object>) executorField.get(hook);
        executorScope.set(executor);
        var carry = TileInteractionHook.class.getDeclaredMethod("carry", clickType, Runnable.class);
        carry.setAccessible(true);
        AtomicInteger calls = new AtomicInteger();
        Runnable wrapped = (Runnable) carry.invoke(hook, click, (Runnable) () -> {
            assertSame(click, clickScope.get());
            assertSame(executor, executorScope.get());
            calls.incrementAndGet();
        });
        executorScope.remove();
        var task = new FutureTask<>(() -> {
            assertNull(clickScope.get());
            assertNull(executorScope.get());
            wrapped.run();
            assertNull(clickScope.get());
            assertNull(executorScope.get());
            return null;
        });
        new Thread(task).start();
        task.get(5, TimeUnit.SECONDS);
        assertEquals(1, calls.get());
        entries.clear();
        Runnable stale = (Runnable) carry.invoke(hook, click, (Runnable) () -> {
            assertNull(clickScope.get());
            assertNull(executorScope.get());
        });
        stale.run();
    }

    @SuppressWarnings("unchecked")
    @Test public void onlyTheClickThatPlatformQueuedCanBeDeliveredByADrain() throws Throwable {
        var hook = new TileInteractionHook(getClass().getClassLoader());
        var ready = TileInteractionHook.class.getDeclaredField("ready");
        ready.setAccessible(true);
        ready.setBoolean(hook, true);
        var message = TileInteractionHook.class.getDeclaredField("onClickMessage");
        message.setAccessible(true);
        message.setInt(hook, 2);
        var type = Class.forName(TileInteractionHook.class.getName() + "$Click");
        var constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object manager = new Object();
        Binder dialog = new Binder();
        Object click = constructor.newInstance(manager, new ComponentName("app", "app.Tile"), 0, null,
                dialog, new Binder(), null);
        var deadline = type.getDeclaredField("expiresAt");
        deadline.setAccessible(true);
        deadline.setLong(click, SystemClock.elapsedRealtime() + 5_000);
        var mapField = TileInteractionHook.class.getDeclaredField("clicks");
        mapField.setAccessible(true);
        ((IdentityHashMap<Object, Object>) mapField.get(hook)).put(manager, click);
        var buildingField = TileInteractionHook.class.getDeclaredField("buildingClick");
        buildingField.setAccessible(true);
        var building = (ThreadLocal<Object>) buildingField.get(hook);
        var deliveringField = TileInteractionHook.class.getDeclaredField("deliveringClick");
        deliveringField.setAccessible(true);
        var delivering = (ThreadLocal<Object>) deliveringField.get(hook);
        var dialogArgs = new Object[]{dialog};
        invoke(hook, "onClick", manager, dialogArgs, () -> assertNull(delivering.get()));
        building.set(click);
        try {
            invoke(hook, "drainClicks", manager, new Object[0], () ->
                    invoke(hook, "onClick", manager, dialogArgs, () -> assertNull(delivering.get())));
            invoke(hook, "onClick", manager, dialogArgs, () -> {
                assertSame(click, delivering.get());
                invoke(hook, "queueClick", manager, new Object[]{2}, () -> {});
            });
        } finally { building.remove(); }
        // The same scope works when R8 merges the drain into onServiceConnected's two-argument body.
        invoke(hook, "drainClicks", manager, new Object[]{new ComponentName("app", "app.Tile"), new Binder()}, () ->
                invoke(hook, "onClick", manager, dialogArgs, () -> assertSame(click, delivering.get())));
        invoke(hook, "drainClicks", manager, new Object[0], () ->
                invoke(hook, "onClick", manager, dialogArgs, () -> assertNull(delivering.get())));
        assertNull(delivering.get());
    }

    @FunctionalInterface private interface Original { void run() throws Throwable; }

    private void invoke(TileInteractionHook hook, String name, Object owner, Object[] args, Original body) throws Throwable {
        var target = TileInteractionHook.class.getDeclaredMethod(name, Chain.class);
        target.setAccessible(true);
        var calls = new AtomicInteger();
        Chain chain = (Chain) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Chain.class},
                (proxy, method, values) -> switch (method.getName()) {
                    case "getArgs" -> Arrays.asList(args);
                    case "getThisObject" -> owner;
                    case "proceed" -> { calls.incrementAndGet(); body.run(); yield null; }
                    default -> throw new AssertionError(method.getName());
                });
        try { target.invoke(hook, chain); }
        catch (InvocationTargetException error) { throw error.getCause(); }
        assertEquals(1, calls.get());
    }
}
