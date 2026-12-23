package io.github.adkimsm.cirno.hooks.android.audio;

import org.junit.Test;

import static org.junit.Assert.*;

public class MediaComponentTypeTest {
    static class Holder {
        static final int COMPONENT_TYPE_ACTIVITY = 12;
        static final int COMPONENT_TYPE_BROADCAST = 11;
        static final int COMPONENT_TYPE_SERVICE = 13;
    }

    @Test public void optimizedHolderUsesPlatformInlinedTypes() {
        assertEquals(2, SendMediaButtonHook.readComponentType(Object.class, "COMPONENT_TYPE_ACTIVITY", 2));
        assertEquals(1, SendMediaButtonHook.readComponentType(Object.class, "COMPONENT_TYPE_BROADCAST", 1));
        assertEquals(3, SendMediaButtonHook.readComponentType(Object.class, "COMPONENT_TYPE_SERVICE", 3));
    }

    @Test public void declaredComponentTypesRemainAuthoritative() {
        assertEquals(12, SendMediaButtonHook.readComponentType(Holder.class, "COMPONENT_TYPE_ACTIVITY", 2));
        assertEquals(11, SendMediaButtonHook.readComponentType(Holder.class, "COMPONENT_TYPE_BROADCAST", 1));
        assertEquals(13, SendMediaButtonHook.readComponentType(Holder.class, "COMPONENT_TYPE_SERVICE", 3));
    }
}
