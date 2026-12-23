package io.github.adkimsm.cirno.services;

import java.util.ArrayDeque;

/** Only synchronous client recorderEvent forwarding; death callbacks never acquire an owner. */
public final class RecordingRequestScope implements AutoCloseable {
    private static final ThreadLocal<ArrayDeque<RecordingRequestScope>> STACK =
            ThreadLocal.withInitial(ArrayDeque::new);
    public final RecordingIndex.Owner owner;
    public final int riid;
    public final int event;
    public final long generation;
    public final Object identity;

    public RecordingRequestScope(RecordingIndex.Owner owner, int riid, int event, long generation) {
        this(owner, riid, event, generation, null);
    }

    public RecordingRequestScope(RecordingIndex.Owner owner, int riid, int event, long generation,
            Object identity) {
        this.owner = owner; this.riid = riid; this.event = event; this.generation = generation;
        this.identity = identity;
        STACK.get().push(this);
    }

    public static RecordingRequestScope current() { return STACK.get().peek(); }

    @Override public void close() {
        var stack = STACK.get();
        if (stack.peek() != this) throw new IllegalStateException("Recording scope order");
        stack.pop();
        if (stack.isEmpty()) STACK.remove();
    }
}
