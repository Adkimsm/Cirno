package io.github.adkimsm.cirno.hooks.systemui;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.adkimsm.cirno.reflect.CakeReflection;

/** Resolves optimized notification callbacks by their actual captures and exact signatures. */
final class NotificationPlatformAdapter {
    private NotificationPlatformAdapter() {}

    static Method optional(Class<?> owner, String name, Class<?> returns, Object... args) {
        Method method = CakeReflection.findMethodExactIfExists(owner, name, args);
        if (method != null && method.getReturnType() != returns)
            throw new IllegalStateException("Unexpected return: " + method);
        return method;
    }

    static Field capture(Class<?> owner, Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Field field : owner.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && field.getType() == type) fields.add(field);
        }
        if (fields.size() != 1) throw new IllegalStateException("Ambiguous capture " + owner + ": " + type);
        Field field = fields.get(0);
        field.setAccessible(true);
        return field;
    }

    static Method callback(List<Class<?>> candidates, String name, Class<?> returns,
            Class<?>[] parameters, Class<?>... captures) {
        List<Method> matches = new ArrayList<>();
        for (Class<?> candidate : candidates) {
            Method method = optional(candidate, name, returns, (Object[]) parameters);
            if (method == null || Modifier.isAbstract(method.getModifiers()) || Modifier.isStatic(method.getModifiers())) continue;
            boolean matchesCaptures = true;
            for (Class<?> type : captures) {
                try { capture(candidate, type); }
                catch (IllegalStateException ignored) { matchesCaptures = false; break; }
            }
            if (matchesCaptures) matches.add(method);
        }
        if (matches.size() != 1) throw new IllegalStateException("Notification callback " + name + ": " + matches);
        return matches.get(0);
    }

    static List<Class<?>> callbacks(ClassLoader loader, String owner) {
        Set<String> names = new HashSet<>();
        for (ClassLoader current = loader; current != null; current = current.getParent()) {
            var path = CakeReflection.findFieldIfExists(current.getClass(), "pathList");
            if (path == null) continue;
            Object list = CakeReflection.getObjectField(current, "pathList");
            Object[] elements = (Object[]) CakeReflection.getObjectField(list, "dexElements");
            for (Object element : elements) {
                Object dex = CakeReflection.getObjectField(element, "dexFile");
                if (dex == null) continue;
                var entries = (Enumeration<?>) CakeReflection.callMethod(dex, "entries");
                while (entries.hasMoreElements()) {
                    Object name = entries.nextElement();
                    if (name instanceof String text && text.startsWith(owner + "$")) names.add(text);
                }
            }
        }
        List<Class<?>> result = new ArrayList<>();
        for (String name : names) result.add(CakeReflection.findClass(name, loader));
        return result;
    }

    static Object read(Object owner, String getter, String field, Class<?> type) {
        for (Class<?> current = owner.getClass(); current != null; current = current.getSuperclass()) {
            Method method = optional(current, getter, type);
            if (method != null) return CakeReflection.callMethod(owner, getter, new Class<?>[0], new Object[0]);
        }
        Field storage = CakeReflection.findField(owner.getClass(), field);
        if (storage.getType() != type) throw new IllegalStateException("Unexpected field: " + storage);
        return CakeReflection.getObjectField(owner, field);
    }
}
