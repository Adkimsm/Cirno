package io.github.adkimsm.cirno.services;

import java.util.ArrayDeque;

/** Public LMS requests are context only; provider registrations remain the source of truth. */
public final class LocationRequestScope implements AutoCloseable {
    private static final ThreadLocal<ArrayDeque<LocationRequestScope>> STACK =
            ThreadLocal.withInitial(ArrayDeque::new);
    public final int uid;
    public final int pid;
    public final Object listener;

    public LocationRequestScope(int uid, int pid, Object listener) {
        this.uid = uid;
        this.pid = pid;
        this.listener = listener;
        STACK.get().push(this);
    }

    public static LocationRequestScope current() { return STACK.get().peek(); }

    @Override public void close() {
        ArrayDeque<LocationRequestScope> stack = STACK.get();
        if (stack.peek() == this) stack.pop();
        if (stack.isEmpty()) STACK.remove();
    }
}
