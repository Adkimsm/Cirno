package io.github.adkimsm.cirno.reflect;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.AbstractList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import io.github.libxposed.api.XposedInterface;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class CakeHookerTest {

    @Test
    public void specializesHookerByOverriddenCallbackMethods() {
        CakeHooker.Callback beforeOnly = new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
            }
        };
        CakeHooker.Callback afterOnly = new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
            }
        };
        CakeHooker.Callback both = new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
            }

            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
            }
        };
        CakeHooker.ReplacementCallback replacement = XposedInterface.Chain::proceed;

        assertEquals("BeforeOnlyHooker", CakeHooker.createHooker(beforeOnly).getClass().getSimpleName());
        assertEquals("BeforeOnlyHooker", CakeHooker.createHooker(CakeHooker.before(cb -> {})).getClass().getSimpleName());
        assertEquals("AfterOnlyHooker", CakeHooker.createHooker(afterOnly).getClass().getSimpleName());
        assertEquals("AfterOnlyHooker", CakeHooker.createHooker(CakeHooker.after(cb -> {})).getClass().getSimpleName());
        assertEquals("BothHooker", CakeHooker.createHooker(both).getClass().getSimpleName());
        assertEquals("ReplacementHooker", CakeHooker.createHooker(replacement).getClass().getSimpleName());
    }

    @Test
    public void getArgReadsListDirectlyWithoutCopyingToArray() throws Throwable {
        AtomicBoolean toArrayCalled = new AtomicBoolean(false);
        List<Object> args = new AbstractList<>() {
            private final Object[] data = {"hello", 42};

            @Override
            public Object get(int index) {
                return data[index];
            }

            @Override
            public int size() {
                return data.length;
            }

            @Override
            public Object[] toArray() {
                toArrayCalled.set(true);
                return super.toArray();
            }
        };

        AtomicInteger observed = new AtomicInteger();
        XposedInterface.Hooker hooker = CakeHooker.createHooker(new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                assertEquals(2, callback.getArgCount());
                assertEquals("hello", callback.getArg(0));
                observed.set((int) callback.getArg(1));
            }
        });

        Object res = hooker.intercept(mockChain(args, () -> "ok"));
        assertEquals("ok", res);
        assertEquals(42, observed.get());
        assertFalse("getArg should not trigger toArray()", toArrayCalled.get());
    }

    @Test
    public void beforeOnlySupportsProceedSkipAndThrow() throws Throwable {
        AtomicInteger proceedCount = new AtomicInteger();
        XposedInterface.Hooker skipHooker = CakeHooker.createHooker(CakeHooker.before(cb -> cb.returnAndSkip("short")));
        Object skipped = skipHooker.intercept(mockChain(List.of(), () -> {
            proceedCount.incrementAndGet();
            return "orig";
        }));
        assertEquals("short", skipped);
        assertEquals(0, proceedCount.get());

        IllegalStateException expected = new IllegalStateException("boom");
        XposedInterface.Hooker throwHooker = CakeHooker.createHooker(CakeHooker.before(cb -> {
            cb.returnAndSkip("ignored");
            cb.throwAndSkip(expected);
        }));
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> throwHooker.intercept(mockChain(List.of(), () -> "orig")));
        assertSame(expected, thrown);
    }

    @Test
    public void afterOnlyModifiesResultAndPreservesOriginalThrowable() throws Throwable {
        XposedInterface.Hooker modifyResult = CakeHooker.createHooker(CakeHooker.after(cb -> {
            assertEquals(1, cb.getArgCount());
            assertEquals("a", cb.getArg(0));
            cb.result = cb.result + "_patched";
        }));
        assertEquals("orig_patched", modifyResult.intercept(mockChain(List.of("a"), () -> "orig")));

        RuntimeException origErr = new RuntimeException("origErr");
        AtomicBoolean sawError = new AtomicBoolean();
        XposedInterface.Hooker observeErr = CakeHooker.createHooker(CakeHooker.after(cb -> {
            sawError.set(cb.throwable == origErr);
        }));
        RuntimeException rethrown = assertThrows(RuntimeException.class,
                () -> observeErr.intercept(mockChain(List.of(), () -> {
                    throw origErr;
                })));
        assertSame(origErr, rethrown);
        assertTrue(sawError.get());
    }

    private static XposedInterface.Chain mockChain(List<Object> args, Supplier<Object> proceed) {
        return (XposedInterface.Chain) Proxy.newProxyInstance(
                CakeHookerTest.class.getClassLoader(),
                new Class<?>[]{XposedInterface.Chain.class},
                (proxy, method, methodArgs) -> switch (method.getName()) {
                    case "getArgs" -> args;
                    case "proceed" -> proceed.get();
                    case "getThisObject", "getExecutable" -> null;
                    default -> null;
                });
    }
}
