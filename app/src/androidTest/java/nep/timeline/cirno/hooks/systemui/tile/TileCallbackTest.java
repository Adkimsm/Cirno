package nep.timeline.cirno.hooks.systemui.tile;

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
        invoke(hook, "drainClicks", manager, new Object[0], () ->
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
