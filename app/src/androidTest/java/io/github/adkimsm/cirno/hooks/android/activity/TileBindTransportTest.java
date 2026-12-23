package io.github.adkimsm.cirno.hooks.android.activity;

import static org.junit.Assert.*;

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

@RunWith(AndroidJUnit4.class)
public class TileBindTransportTest {
    private Object invoke(Intent intent, Consumer<Intent> verify, Throwable failure, AtomicInteger calls) throws Throwable {
        var hook = new ServiceStartGateHook(getClass().getClassLoader());
        Method entry = ServiceStartGateHook.class.getDeclaredMethod("entry", Chain.class, boolean.class);
        entry.setAccessible(true);
        Object[] args = {null, null, intent, null, null, 0, null, "caller", 0};
        Chain chain = (Chain) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Chain.class},
                (proxy, method, values) -> switch (method.getName()) {
                    case "getArgs" -> Arrays.asList(args);
                    case "proceed" -> {
                        calls.incrementAndGet();
                        Object[] actual = values == null || values.length == 0 ? args : (Object[]) values[0];
                        verify.accept((Intent) actual[2]);
                        if (failure != null) throw failure;
                        yield 0;
                    }
                    default -> throw new AssertionError(method.getName());
                });
        try { return entry.invoke(hook, chain, true); }
        catch (InvocationTargetException error) { throw error.getCause(); }
    }

    @Test public void stripsMarkerFromCopyAndRetainsPlatformExtrasAndRouting() throws Throwable {
        Bundle extras = new Bundle();
        Binder token = new Binder();
        Binder manager = new Binder();
        extras.putBinder(InteractionProtocol.TILE_ATTEMPT_MARKER, token);
        extras.putBinder(InteractionProtocol.TILE_OPERATION_MARKER, new Binder());
        extras.putBinder(InteractionProtocol.PLATFORM_TILE_TOKEN, manager);
        extras.putString("platform", "preserved");
        Intent source = new Intent("probe.BIND").setClassName("target", "target.Tile").putExtras(extras);
        AtomicInteger calls = new AtomicInteger();
        invoke(source, actual -> {
            assertNotSame(source, actual);
            assertTrue(source.filterEquals(actual));
            assertFalse(actual.hasExtra(InteractionProtocol.TILE_ATTEMPT_MARKER));
            assertFalse(actual.hasExtra(InteractionProtocol.TILE_OPERATION_MARKER));
            assertSame(manager, actual.getExtras().getBinder(InteractionProtocol.PLATFORM_TILE_TOKEN));
            assertEquals("preserved", actual.getStringExtra("platform"));
        }, null, calls);
        assertEquals(1, calls.get());
        assertSame(token, source.getExtras().getBinder(InteractionProtocol.TILE_ATTEMPT_MARKER));
        assertTrue(source.hasExtra(InteractionProtocol.TILE_OPERATION_MARKER));
    }

    @Test public void markerOnlyExtrasAreRemovedEvenForInvalidType() throws Throwable {
        Intent source = new Intent("probe.BIND").putExtra(InteractionProtocol.TILE_ATTEMPT_MARKER, "invalid");
        invoke(source, actual -> assertNull(actual.getExtras()), null, new AtomicInteger());
        assertEquals("invalid", source.getStringExtra(InteractionProtocol.TILE_ATTEMPT_MARKER));
    }

    @Test public void originalPlatformExceptionPropagatesOnce() throws Throwable {
        Bundle extras = new Bundle();
        extras.putBinder(InteractionProtocol.TILE_ATTEMPT_MARKER, new Binder());
        Intent source = new Intent("probe.BIND").putExtras(extras);
        AtomicInteger calls = new AtomicInteger();
        SecurityException failure = new SecurityException("platform rejection");
        try {
            invoke(source, actual -> assertFalse(actual.hasExtra(InteractionProtocol.TILE_ATTEMPT_MARKER)), failure, calls);
            fail();
        } catch (SecurityException actual) { assertSame(failure, actual); }
        assertEquals(1, calls.get());
        assertTrue(source.hasExtra(InteractionProtocol.TILE_ATTEMPT_MARKER));
    }
}
