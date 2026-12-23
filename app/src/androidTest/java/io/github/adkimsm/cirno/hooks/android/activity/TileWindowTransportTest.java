package io.github.adkimsm.cirno.hooks.android.activity;

import static org.junit.Assert.*;

import android.os.Binder;
import android.os.Bundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import io.github.libxposed.api.XposedInterface.Chain;
import io.github.adkimsm.cirno.binder.InteractionProtocol;

@RunWith(AndroidJUnit4.class)
public class TileWindowTransportTest {
    private void invoke(Bundle options, Consumer<Bundle> verify, Throwable failure, AtomicInteger calls) throws Throwable {
        var hook = new TileWindowTokenHook(getClass().getClassLoader());
        var add = TileWindowTokenHook.class.getDeclaredMethod("add", Chain.class);
        add.setAccessible(true);
        Object[] args = {new Binder(), 0, 0, options};
        Chain chain = (Chain) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Chain.class},
                (proxy, method, values) -> switch (method.getName()) {
                    case "getArgs" -> Arrays.asList(args);
                    case "proceed" -> {
                        calls.incrementAndGet();
                        Object[] actual = values == null || values.length == 0 ? args : (Object[]) values[0];
                        verify.accept((Bundle) actual[3]);
                        if (failure != null) throw failure;
                        yield null;
                    }
                    default -> throw new AssertionError(method.getName());
                });
        try { add.invoke(hook, chain); }
        catch (InvocationTargetException error) { throw error.getCause(); }
    }

    @Test public void preservesOriginalOptionsAndRemovesCandidateAndNullMarkers() throws Throwable {
        Bundle source = new Bundle();
        Binder nonce = new Binder();
        source.putBinder(InteractionProtocol.TILE_CANDIDATE_MARKER, nonce);
        source.putBoolean(InteractionProtocol.TILE_NULL_OPTIONS, true);
        source.putString("platform", "kept");
        var calls = new AtomicInteger();
        invoke(source, actual -> {
            assertNotSame(source, actual);
            assertFalse(actual.containsKey(InteractionProtocol.TILE_CANDIDATE_MARKER));
            assertFalse(actual.containsKey(InteractionProtocol.TILE_NULL_OPTIONS));
            assertEquals("kept", actual.getString("platform"));
        }, null, calls);
        assertEquals(1, calls.get());
        assertSame(nonce, source.getBinder(InteractionProtocol.TILE_CANDIDATE_MARKER));
        assertTrue(source.getBoolean(InteractionProtocol.TILE_NULL_OPTIONS));
    }

    @Test public void restoresOriginalNullOptionsAndPropagatesPlatformFailureOnce() throws Throwable {
        Bundle source = new Bundle();
        source.putBinder(InteractionProtocol.TILE_CANDIDATE_MARKER, new Binder());
        source.putBoolean(InteractionProtocol.TILE_NULL_OPTIONS, true);
        var failure = new SecurityException("platform");
        var calls = new AtomicInteger();
        try {
            invoke(source, actual -> assertNull(actual), failure, calls);
            fail();
        } catch (SecurityException actual) { assertSame(failure, actual); }
        assertEquals(1, calls.get());
        assertTrue(source.containsKey(InteractionProtocol.TILE_CANDIDATE_MARKER));
    }
}
