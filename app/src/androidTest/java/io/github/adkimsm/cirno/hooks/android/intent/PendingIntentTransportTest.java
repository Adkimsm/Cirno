package io.github.adkimsm.cirno.hooks.android.intent;

import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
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
import io.github.adkimsm.cirno.services.BackgroundStartRuntime;

import static org.junit.Assert.*;

/** Real Bundle/Intent copies at the transport boundary; no framework methods are hooked. */
@RunWith(AndroidJUnit4.class)
public class PendingIntentTransportTest {
    private PendingIntentDispatchHook hook;
    private Method capture;

    @Before public void setUp() throws Exception {
        BackgroundStartRuntime.beginInstallation();
        hook = new PendingIntentDispatchHook(getClass().getClassLoader());
        var observing = PendingIntentDispatchHook.class.getDeclaredField("observing");
        observing.setAccessible(true);
        observing.setBoolean(hook, true);
        capture = PendingIntentDispatchHook.class.getDeclaredMethod("captureEntry", Chain.class, Class.class,
                int.class, int.class, boolean.class, boolean.class);
        capture.setAccessible(true);
    }

    @After public void tearDown() {
        BackgroundStartRuntime.markStopped(BackgroundStartRuntime.beginStopping());
    }

    private Object invoke(Object[] args, Consumer<Object[]> forwarded, Throwable failure, AtomicInteger calls) throws Throwable {
        Chain chain = (Chain) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Chain.class},
                (proxy, method, values) -> switch (method.getName()) {
                    case "getArgs" -> Arrays.asList(args);
                    case "proceed" -> {
                        calls.incrementAndGet();
                        Object[] actual = values == null || values.length == 0 ? args : (Object[]) values[0];
                        forwarded.accept(actual);
                        if (failure != null) throw failure;
                        yield 0;
                    }
                    default -> throw new AssertionError(method.getName());
                });
        try { return capture.invoke(hook, chain, Object.class, 0, 3, false, false); }
        catch (InvocationTargetException error) { throw error.getCause(); }
    }

    private Object[] args(Bundle options) {
        return new Object[]{new Object(), null, 0, new Intent("probe.SEND"), null, null, null, options};
    }

    @Test public void removesModuleReferencesOnlyFromCopiedOptions() throws Throwable {
        var options = new Bundle();
        var token = new Binder();
        options.putBinder(InteractionProtocol.SEND_MARKER, token);
        options.putString("platform_option", "retained");
        Object[] args = args(options);
        var calls = new AtomicInteger();
        assertEquals(0, invoke(args, actual -> {
            assertNotSame(args, actual);
            assertSame(args[3], actual[3]);
            Bundle clean = (Bundle) actual[7];
            assertNotSame(options, clean);
            assertFalse(clean.containsKey(InteractionProtocol.SEND_MARKER));
            assertEquals("retained", clean.getString("platform_option"));
        }, null, calls));
        assertEquals(1, calls.get());
        assertSame(token, options.getBinder(InteractionProtocol.SEND_MARKER));
    }

    @Test public void originalNullOptionsAreRestoredAfterMarkerRemoval() throws Throwable {
        var options = new Bundle();
        options.putBinder(InteractionProtocol.SEND_MARKER, new Binder());
        options.putBoolean(InteractionProtocol.NULL_SEND_OPTIONS, true);
        invoke(args(options), actual -> assertNull(actual[7]), null, new AtomicInteger());
        assertTrue(options.getBoolean(InteractionProtocol.NULL_SEND_OPTIONS));
        assertTrue(options.containsKey(InteractionProtocol.SEND_MARKER));
    }

    @Test public void staleNullMarkerCannotDiscardOtherPlatformOptions() throws Throwable {
        var options = new Bundle();
        options.putBoolean(InteractionProtocol.NULL_SEND_OPTIONS, true);
        options.putInt("platform", 9);
        invoke(args(options), actual -> {
            Bundle clean = (Bundle) actual[7];
            assertFalse(clean.containsKey(InteractionProtocol.NULL_SEND_OPTIONS));
            assertEquals(9, clean.getInt("platform"));
        }, null, new AtomicInteger());
    }

    @Test public void platformExceptionPropagatesWithOneInvocationAndOriginalOptionsUntouched() throws Throwable {
        var options = new Bundle();
        options.putBinder(InteractionProtocol.SEND_MARKER, new Binder());
        var failure = new SecurityException("platform rejection");
        var calls = new AtomicInteger();
        try {
            invoke(args(options), actual -> assertFalse(((Bundle) actual[7]).containsKey(InteractionProtocol.SEND_MARKER)),
                    failure, calls);
            fail();
        } catch (SecurityException actual) { assertSame(failure, actual); }
        assertEquals(1, calls.get());
        assertTrue(options.containsKey(InteractionProtocol.SEND_MARKER));
    }
}
