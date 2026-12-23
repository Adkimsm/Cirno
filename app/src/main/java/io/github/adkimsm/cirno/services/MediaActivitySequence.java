package io.github.adkimsm.cirno.services;

import java.util.ArrayList;
import java.util.List;

/** A hardware send may use only its platform-resolved starters, once and in order. */
public final class MediaActivitySequence {
    public record Target(String pkg, String name, int uid, int user, long version) {}
    private record Step(Object starter, Target target) {}
    private final int expected;
    private final List<Step> steps = new ArrayList<>();
    private Object request;
    private int next;
    private boolean failed;

    public MediaActivitySequence(int expected) {
        if (expected < 1 || expected > 32) throw new IllegalArgumentException("Media stack size");
        this.expected = expected;
    }

    public boolean add(Object starter, Target target) {
        if (failed || request != null || steps.size() >= expected || starter == null || target == null
                || steps.stream().anyMatch(step -> step.starter() == starter)) { failed = true; return false; }
        steps.add(new Step(starter, target));
        return true;
    }

    public boolean take(Object starter, Object request, Target target) {
        if (failed || this.request != null || request == null || steps.size() != expected || next >= expected
                || steps.get(next).starter() != starter || !steps.get(next).target().equals(target)) {
            failed = true;
            return false;
        }
        this.request = request;
        return true;
    }

    public boolean matches(Object request, Target target) {
        return !failed && request != null && this.request == request && next < steps.size()
                && steps.get(next).target().equals(target);
    }

    public void finish(Object request, boolean success) {
        if (failed || !success || this.request != request || request == null) { failed = true; return; }
        this.request = null;
        next++;
    }

    public void reject() { failed = true; }
}
