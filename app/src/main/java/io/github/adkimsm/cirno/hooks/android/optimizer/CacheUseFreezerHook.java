package io.github.adkimsm.cirno.hooks.android.optimizer;

import android.os.Build;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.services.CachedAppOptimizer;

public class CacheUseFreezerHook extends MethodHook {
    public CacheUseFreezerHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.am.CachedAppOptimizer", "useFreezer", new Object[0], (CakeHooker.ReplacementCallback) chain -> {
            if (CachedAppOptimizer.getInstance() == null)
                synchronized (CachedAppOptimizer.class) {
                    CachedAppOptimizer.setInstance(chain.getThisObject());
                }

            return false;
        })
        };
    }

    @Override
    public int getMinVersion() {
        return Build.VERSION_CODES.R;
    }
}
