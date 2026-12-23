package io.github.adkimsm.cirno.provide;

public interface StatusBinderFacade {
    String getSignal(String key);
    String getStatusSnapshot();
    boolean isPacketAvailable();
    String getHookVersion();
}
