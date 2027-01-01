package io.github.adkimsm.cirno.hooks.android.broadcast;

import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.utils.ReflectUtils;

public class AutostartBlockHook extends MethodHook {
    private static final int MAX_LOGGED_BLOCKS = 256;
    private static final Set<String> LOGGED_BLOCKS = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<Intent> PREPARATION_QUERY = new ThreadLocal<>();

    public AutostartBlockHook(ClassLoader classLoader) {
        super(classLoader);
    }

    public static void clearForHotReload() {
        LOGGED_BLOCKS.clear();
    }

    /** Return platform candidates to the internal preparer only, never to an app query. */
    public static List<?> queryForPreparation(Intent intent, Supplier<List<?>> resolve) {
        Intent previous = PREPARATION_QUERY.get();
        PREPARATION_QUERY.set(intent);
        try { return resolve.get(); }
        finally {
            if (previous == null) PREPARATION_QUERY.remove();
            else PREPARATION_QUERY.set(previous);
        }
    }

    @Override
    protected HookTarget[] getTargets() {
        Object[] params = targetParams();
        if (params == null)
            return new HookTarget[0];
        return new HookTarget[] {
                HookTarget.method(targetClass(), targetMethod(), params, targetCallback())
        };
    }

    private String targetClass() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return "com.android.server.pm.PackageManagerService";
        } else {
            return "com.android.server.pm.ResolveIntentHelper";
        }
    }

    private String targetMethod() {
        return "queryIntentReceiversInternal";
    }

    private Object[] targetParams() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // Android 15+: ResolveIntentHelper with 8 params
            return ReflectUtils.findParameterTypesOrDefault(
                    CakeReflection.findClassIfExists(targetClass(), classLoader),
                    targetMethod(), "com.android.server.pm.Computer", Intent.class, String.class, long.class, int.class, int.class, int.class, boolean.class);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13-14: ResolveIntentHelper with 7 params
            return ReflectUtils.findParameterTypesOrDefault(
                    CakeReflection.findClassIfExists(targetClass(), classLoader),
                    targetMethod(), "com.android.server.pm.Computer", Intent.class, String.class, long.class, int.class, int.class, boolean.class);
        } else {
            // Android 12: PackageManagerService with 5 params
            return ReflectUtils.findParameterTypesOrDefault(
                    CakeReflection.findClassIfExists(targetClass(), classLoader),
                    targetMethod(), Intent.class, String.class, int.class, int.class, boolean.class);
        }
    }

    private CakeHooker.Callback targetCallback() {
        final int userIdIndex = getUserIdIndex();
        final int intentIndex = Build.VERSION.SDK_INT >= 33 ? 1 : 0;
        return CakeHooker.after(callback -> {
            try {
                if (callback.result == null || !AppConfigs.hasAnyAutostartBlocked()) return;

                Intent queryIntent = (Intent) callback.getArg(intentIndex);
                if (PREPARATION_QUERY.get() != null && PREPARATION_QUERY.get() == queryIntent) return;
                int userId = (int) callback.getArg(userIdIndex);

                List<?> list = (List<?>) callback.result;
                if (list == null || list.isEmpty()) return;

                List<ResolveInfo> filtered = null;
                for (int i = 0; i < list.size(); i++) {
                    ResolveInfo info = (ResolveInfo) list.get(i);
                    String pkg = (info.activityInfo != null) ? info.activityInfo.packageName : null;
                    if (pkg != null && AppConfigs.isAutostartBlocked(pkg, userId)
                            && !InteractionBroadcastHook.allowsQuery(queryIntent, (String) callback.getArg(intentIndex + 1),
                                    userId, info.activityInfo)) {
                        if (Log.isDebugEnabled()
                                && LOGGED_BLOCKS.size() < MAX_LOGGED_BLOCKS
                                && LOGGED_BLOCKS.add(pkg + ":" + userId)) {
                            Log.d("AutostartBlockHook: blocked pkg=" + pkg + " userId=" + userId);
                        }
                        if (filtered == null) {
                            filtered = new ArrayList<>(list.size());
                            for (int j = 0; j < i; j++) {
                                filtered.add((ResolveInfo) list.get(j));
                            }
                        }
                    } else if (filtered != null) {
                        filtered.add(info);
                    }
                }

                if (filtered != null) {
                    callback.result = filtered;
                }
            } catch (Throwable e) {
                Log.e("AutostartBlockHook: error", e);
            }
        });
    }

    private int getUserIdIndex() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+: ResolveIntentHelper has Computer as first param, userId at index 4
            return 4;
        } else {
            // Android 12: PackageManagerService, userId at index 3
            return 3;
        }
    }
}
