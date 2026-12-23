package io.github.adkimsm.cirno.hooks.systemui.tile;

import android.content.ComponentName;

/** Same-thread bridge from the SystemUI tile lifecycle call to ContextImpl's Binder arguments. */
final class TileBindContext {
    record Binding(Object manager, ComponentName component, int user, Object operation) {
        Binding(Object manager, ComponentName component, int user) { this(manager, component, user, null); }
    }
    private static final ThreadLocal<Binding> CURRENT = new ThreadLocal<>();
    static Binding current() { return CURRENT.get(); }
    static Binding replace(Binding value) {
        Binding previous = CURRENT.get();
        if (value == null) CURRENT.remove(); else CURRENT.set(value);
        return previous;
    }
    private TileBindContext() {}
}
