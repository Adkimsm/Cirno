package io.github.adkimsm.cirno.binder;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.os.IBinder;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.After;
import org.junit.Test;

public class BinderServiceInvalidationTest {

    @After
    public void tearDown() {
        BinderService.invalidateHookService();
    }

    @Test
    public void invalidateHookServiceUnlinksAndClearsAllCachedBinderRefs() throws Exception {
        AtomicReference<IBinder.DeathRecipient> unlinked = new AtomicReference<>();
        IBinder fakeBinder = (IBinder) Proxy.newProxyInstance(
                IBinder.class.getClassLoader(),
                new Class<?>[]{IBinder.class},
                (proxy, method, args) -> {
                    if ("unlinkToDeath".equals(method.getName())) {
                        unlinked.set((IBinder.DeathRecipient) args[0]);
                        return true;
                    }
                    if ("isBinderAlive".equals(method.getName())) {
                        return true;
                    }
                    return null;
                });
        IBinder.DeathRecipient recipient = () -> {};

        setStaticField("hookBinder", fakeBinder);
        setStaticField("hookDeathRecipient", recipient);
        setStaticField("unsupportedBatteryBatchBinder", fakeBinder);

        BinderService.invalidateHookService();

        assertSame(recipient, unlinked.get());
        assertNull(getStaticField("hookService"));
        assertNull(getStaticField("hookBinder"));
        assertNull(getStaticField("hookDeathRecipient"));
        assertNull(getStaticField("unsupportedBatteryBatchBinder"));
        assertTrue(true);
    }

    private static void setStaticField(String name, Object value) throws Exception {
        Field field = BinderService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    private static Object getStaticField(String name) throws Exception {
        Field field = BinderService.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }
}
