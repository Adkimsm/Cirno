package io.github.adkimsm.cirno.hooks.android.optimizer;

import android.os.Build;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.CachedAppOptimizer;

public class CacheEnableFreezerHook extends MethodHook {
    public CacheEnableFreezerHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.am.CachedAppOptimizer", "enableFreezer", new Object[]{ boolean.class }, (CakeHooker.ReplacementCallback) chain -> {
            synchronized (CachedAppOptimizer.class) {
                Object object = chain.getThisObject();
                if (CachedAppOptimizer.getInstance() == null)
                    CachedAppOptimizer.setInstance(object);
                if (CakeReflection.getBooleanField(object, "mUseFreezer"))
                    CakeReflection.setObjectField(object, "mUseFreezer", false);
            }
            return false;
        })
        };
    }

    @Override
    public int getMinVersion() {
        return Build.VERSION_CODES.S;
    }
}
