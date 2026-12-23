package io.github.adkimsm.cirno.virtuals;

import io.github.adkimsm.cirno.reflect.CakeReflection;

public class BroadcastRecord {
    private final Object instance;

    public BroadcastRecord(Object broadcastFilter) {
        this.instance = broadcastFilter;
    }

    public void setDelivery(int index, int value) {
        ((int[]) CakeReflection.getObjectField(this.instance, "delivery"))[index] = value;
    }

    public void skippedDelivery(int index) {
        setDelivery(index, 2);
    }
}
