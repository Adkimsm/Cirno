package io.github.adkimsm.cirno.reflect;

import androidx.annotation.NonNull;

import java.lang.reflect.Executable;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

public final class CakeHooker {
    private static XposedModule xposedModule;
    private static ClassLoader hostClassLoader;

    private CakeHooker() {
    }

    public static void setXposedModule(XposedModule module) {
        xposedModule = module;
    }

    public static void clearXposedModule() {
        xposedModule = null;
    }

    public static void setHostClassLoader(ClassLoader classLoader) {
        hostClassLoader = classLoader;
    }

    public static void clearHostClassLoader() {
        hostClassLoader = null;
    }

    public static ClassLoader getHostClassLoader() {
        return hostClassLoader;
    }

    public interface BeforeCallback {
        void call(BeforeHookCallback callback);
    }

    public interface AfterCallback {
        void call(AfterHookCallback callback);
    }

    public interface Callback {
        default void call(BeforeHookCallback callback) {
        }

        default void call(AfterHookCallback callback) {
        }
    }

    public interface ReplacementCallback extends Callback {
        Object call(XposedInterface.Chain chain) throws Throwable;
    }

    private static final class BeforeOnlyCallback implements Callback {
        final BeforeCallback delegate;

        BeforeOnlyCallback(BeforeCallback delegate) {
            this.delegate = delegate;
        }

        @Override
        public void call(BeforeHookCallback callback) {
            delegate.call(callback);
        }
    }

    private static final class AfterOnlyCallback implements Callback {
        final AfterCallback delegate;

        AfterOnlyCallback(AfterCallback delegate) {
            this.delegate = delegate;
        }

        @Override
        public void call(AfterHookCallback callback) {
            delegate.call(callback);
        }
    }

    public static Callback before(@NonNull BeforeCallback callback) {
        return new BeforeOnlyCallback(callback);
    }

    public static Callback after(@NonNull AfterCallback callback) {
        return new AfterOnlyCallback(callback);
    }

    public static final class BeforeHookCallback {
        private final XposedInterface.Chain chain;
        private boolean skipped;
        private Object skipResult;
        private boolean thrown;
        private Throwable throwable;
        private Object[] cachedArgs;

        public BeforeHookCallback(XposedInterface.Chain chain) {
            this.chain = chain;
        }

        public Object getThisObject() {
            return chain.getThisObject();
        }

        public Object getArg(int index) {
            return chain.getArgs().get(index);
        }

        public int getArgCount() {
            return chain.getArgs().size();
        }

        public Object[] getArgs() {
            Object[] args = cachedArgs;
            if (args == null) {
                args = chain.getArgs().toArray();
                cachedArgs = args;
            }
            return args;
        }

        public Object invokeOriginalMethod() throws Throwable {
            return chain.proceed();
        }

        public Executable getExecutable() {
            return chain.getExecutable();
        }

        public void returnAndSkip(Object result) {
            skipped = true;
            skipResult = result;
        }

        public void throwAndSkip(@NonNull Throwable throwable) {
            thrown = true;
            this.throwable = throwable;
        }

        public boolean isSkipped() {
            return skipped;
        }

        public Object getSkipResult() {
            return skipResult;
        }

        public boolean isThrown() {
            return thrown;
        }

        public Throwable getThrowable() {
            return throwable;
        }
    }

    public static final class AfterHookCallback {
        private final XposedInterface.Chain chain;
        public Object result;
        public Throwable throwable;
        private Object[] cachedArgs;

        public AfterHookCallback(XposedInterface.Chain chain, Object result, Throwable throwable) {
            this.chain = chain;
            this.result = result;
            this.throwable = throwable;
        }

        public Object getThisObject() {
            return chain.getThisObject();
        }

        public Object getArg(int index) {
            return chain.getArgs().get(index);
        }

        public int getArgCount() {
            return chain.getArgs().size();
        }

        public Object[] getArgs() {
            Object[] args = cachedArgs;
            if (args == null) {
                args = chain.getArgs().toArray();
                cachedArgs = args;
            }
            return args;
        }
    }

    private static final class ReplacementHooker implements XposedInterface.Hooker {
        private final ReplacementCallback callback;

        private ReplacementHooker(ReplacementCallback callback) {
            this.callback = callback;
        }

        @Override
        public Object intercept(@NonNull XposedInterface.Chain chain) throws Throwable {
            return callback.call(chain);
        }
    }

    private static final class BeforeOnlyHooker implements XposedInterface.Hooker {
        private final BeforeCallback beforeCallback;

        private BeforeOnlyHooker(BeforeCallback beforeCallback) {
            this.beforeCallback = beforeCallback;
        }

        @Override
        public Object intercept(@NonNull XposedInterface.Chain chain) throws Throwable {
            BeforeHookCallback before = new BeforeHookCallback(chain);
            try {
                beforeCallback.call(before);
            } catch (Throwable t) {
                // Hook 回调内部异常绝不能穿透进 system_server 的被 hook 方法调用方
                io.github.adkimsm.cirno.log.Log.e("Hook before 回调异常: " + chain.getExecutable(), t);
            }

            if (before.isThrown()) {
                throw before.getThrowable();
            }
            if (before.isSkipped()) {
                return before.getSkipResult();
            }
            return chain.proceed();
        }
    }

    private static final class AfterOnlyHooker implements XposedInterface.Hooker {
        private final AfterCallback afterCallback;

        private AfterOnlyHooker(AfterCallback afterCallback) {
            this.afterCallback = afterCallback;
        }

        @Override
        public Object intercept(@NonNull XposedInterface.Chain chain) throws Throwable {
            Object result = null;
            Throwable throwable = null;
            try {
                result = chain.proceed();
            } catch (Throwable t) {
                throwable = t;
            }

            AfterHookCallback after = new AfterHookCallback(chain, result, throwable);
            try {
                afterCallback.call(after);
            } catch (Throwable t) {
                io.github.adkimsm.cirno.log.Log.e("Hook after 回调异常: " + chain.getExecutable(), t);
            }

            if (after.throwable != null) {
                throw after.throwable;
            }
            return after.result;
        }
    }

    private static final class BothHooker implements XposedInterface.Hooker {
        private final Callback callback;

        private BothHooker(Callback callback) {
            this.callback = callback;
        }

        @Override
        public Object intercept(@NonNull XposedInterface.Chain chain) throws Throwable {
            Object result = null;
            Throwable throwable = null;
            boolean skipped = false;
            boolean thrown = false;

            BeforeHookCallback before = new BeforeHookCallback(chain);
            try {
                callback.call(before);
            } catch (Throwable t) {
                // Hook 回调内部异常绝不能穿透进 system_server 的被 hook 方法调用方
                io.github.adkimsm.cirno.log.Log.e("Hook before 回调异常: " + chain.getExecutable(), t);
            }

            if (before.isSkipped()) {
                result = before.getSkipResult();
                skipped = true;
            }
            if (before.isThrown()) {
                throwable = before.getThrowable();
                thrown = true;
            }

            if (!skipped && !thrown) {
                try {
                    result = chain.proceed();
                } catch (Throwable t) {
                    throwable = t;
                }
            }

            AfterHookCallback after = new AfterHookCallback(chain, result, throwable);
            try {
                callback.call(after);
            } catch (Throwable t) {
                io.github.adkimsm.cirno.log.Log.e("Hook after 回调异常: " + chain.getExecutable(), t);
            }

            if (after.throwable != null) {
                throw after.throwable;
            }
            return after.result;
        }
    }

    static XposedInterface.Hooker createHooker(Callback callback) {
        if (callback == null) {
            return XposedInterface.Chain::proceed;
        }
        if (callback instanceof ReplacementCallback replacementCallback) {
            return new ReplacementHooker(replacementCallback);
        }
        if (callback instanceof BeforeOnlyCallback beforeOnly) {
            return new BeforeOnlyHooker(beforeOnly.delegate);
        }
        if (callback instanceof AfterOnlyCallback afterOnly) {
            return new AfterOnlyHooker(afterOnly.delegate);
        }
        boolean hasBefore = overridesCallbackMethod(callback.getClass(), BeforeHookCallback.class);
        boolean hasAfter = overridesCallbackMethod(callback.getClass(), AfterHookCallback.class);
        if (hasBefore && !hasAfter) {
            return new BeforeOnlyHooker(callback::call);
        }
        if (!hasBefore && hasAfter) {
            return new AfterOnlyHooker(callback::call);
        }
        if (!hasBefore && !hasAfter) {
            return XposedInterface.Chain::proceed;
        }
        return new BothHooker(callback);
    }

    private static boolean overridesCallbackMethod(Class<?> callbackClass, Class<?> paramType) {
        try {
            return callbackClass.getMethod("call", paramType).getDeclaringClass() != Callback.class;
        } catch (Throwable ignored) {
            return true;
        }
    }

    public static XposedInterface.HookHandle hookBefore(Executable executable, BeforeCallback callback) {
        XposedInterface.Hooker hooker = callback == null ? XposedInterface.Chain::proceed : new BeforeOnlyHooker(callback);
        return requireModule().hook(executable).intercept(hooker);
    }

    public static XposedInterface.HookHandle hookAfter(Executable executable, AfterCallback callback) {
        XposedInterface.Hooker hooker = callback == null ? XposedInterface.Chain::proceed : new AfterOnlyHooker(callback);
        return requireModule().hook(executable).intercept(hooker);
    }

    public static XposedInterface.HookHandle hook(Executable executable, Callback callback) {
        return requireModule().hook(executable).intercept(createHooker(callback));
    }

    public static XposedInterface.HookHandle hook(Executable executable, ReplacementCallback callback,
            XposedInterface.ExceptionMode exceptionMode) {
        XposedInterface.Hooker hooker = callback == null ? XposedInterface.Chain::proceed : new ReplacementHooker(callback);
        return requireModule().hook(executable).setExceptionMode(exceptionMode).intercept(hooker);
    }

    public static XposedInterface.HookHandle hook(Executable executable) {
        return requireModule().hook(executable).intercept(XposedInterface.Chain::proceed);
    }

    private static XposedModule requireModule() {
        if (xposedModule == null) {
            throw new IllegalStateException("Xposed module is not initialized");
        }
        return xposedModule;
    }
}
