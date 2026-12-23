package io.github.adkimsm.cirno.hooks.android.activity;

import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.adkimsm.cirno.binder.InteractionProtocol;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ShareTransportTest {
    private Object invoke(boolean asUser, Bundle options, Consumer<Object[]> inspect, Throwable failure,
            AtomicInteger calls) throws Throwable {
        var hook = new ShareActivityDispatchHook(getClass().getClassLoader());
        Method send = ShareActivityDispatchHook.class.getDeclaredMethod("send", Chain.class, boolean.class);
        send.setAccessible(true);
        Object[] args = new Object[asUser ? 12 : 13];
        Arrays.fill(args, null);
        int optionIndex = asUser ? 10 : 9;
        args[asUser ? 3 : 2] = new Intent("probe.SHARE");
        args[optionIndex] = options;
        Chain chain = (Chain) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Chain.class},
                (proxy, method, values) -> switch (method.getName()) {
                    case "getArgs" -> Arrays.asList(args);
                    case "proceed" -> {
                        calls.incrementAndGet();
                        Object[] actual = values == null || values.length == 0 ? args : (Object[]) values[0];
                        assertSame(args[asUser ? 3 : 2], actual[asUser ? 3 : 2]);
                        inspect.accept(actual);
                        if (failure != null) throw failure;
                        yield -1;
                    }
                    default -> throw new AssertionError(method.getName());
                });
        try { return send.invoke(hook, chain, asUser); }
        catch (InvocationTargetException error) { throw error.getCause(); }
    }

    @Test public void asUserRemovesSourceAndOperationFromCopyBeforePlatformValidation() throws Throwable {
        var options = new Bundle();
        options.putBinder(InteractionProtocol.SOURCE_MARKER, new Binder());
        options.putBinder(InteractionProtocol.SEND_MARKER, new Binder());
        options.putInt("platform_option", 8);
        var calls = new AtomicInteger();
        assertEquals(-1, invoke(true, options, args -> {
            var clean = (Bundle) args[10];
            assertNotSame(options, clean);
            assertFalse(clean.containsKey(InteractionProtocol.SOURCE_MARKER));
            assertFalse(clean.containsKey(InteractionProtocol.SEND_MARKER));
            assertEquals(8, clean.getInt("platform_option"));
        }, null, calls));
        assertTrue(options.containsKey(InteractionProtocol.SOURCE_MARKER));
        assertTrue(options.containsKey(InteractionProtocol.SEND_MARKER));
        assertEquals(1, calls.get());
    }

    @Test public void bothTransportsRestoreOriginalNullOptions() throws Throwable {
        for (boolean asUser : new boolean[]{false, true}) {
            var options = new Bundle();
            options.putBinder(InteractionProtocol.SOURCE_MARKER, new Binder());
            options.putBoolean(InteractionProtocol.NULL_SEND_OPTIONS, true);
            invoke(asUser, options, args -> assertNull(args[asUser ? 10 : 9]), null, new AtomicInteger());
            assertTrue(options.containsKey(InteractionProtocol.SOURCE_MARKER));
        }
    }

    @Test public void failedPlatformPermissionCheckPropagatesOnceWithNoMarkerLeak() throws Throwable {
        var options = new Bundle();
        options.putBinder(InteractionProtocol.SOURCE_MARKER, new Binder());
        var failure = new SecurityException("platform denies startAsUser");
        var calls = new AtomicInteger();
        try {
            invoke(true, options, args -> assertFalse(((Bundle) args[10]).containsKey(InteractionProtocol.SOURCE_MARKER)),
                    failure, calls);
            fail();
        } catch (SecurityException actual) { assertSame(failure, actual); }
        assertEquals(1, calls.get());
        assertTrue(options.containsKey(InteractionProtocol.SOURCE_MARKER));
    }
}
