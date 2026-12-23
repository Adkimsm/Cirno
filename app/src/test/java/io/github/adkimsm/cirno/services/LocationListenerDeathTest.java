package io.github.adkimsm.cirno.services;

import android.os.IBinder;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class LocationListenerDeathTest {
    static final class BinderFixture {
        int links;
        int unlinks;
        boolean alive = true;
        boolean failLink;
        Runnable duringLink;
        IBinder.DeathRecipient recipient;
        final IBinder binder = (IBinder) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{IBinder.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "linkToDeath" -> {
                        links++;
                        if (failLink) throw new IllegalStateException("dead binder");
                        recipient = (IBinder.DeathRecipient) args[0];
                        if (duringLink != null) duringLink.run();
                        yield null;
                    }
                    case "unlinkToDeath" -> { unlinks++; yield true; }
                    case "isBinderAlive" -> alive;
                    default -> throw new AssertionError(method);
                });
    }

    @Test public void everyBinderLinksIndependentlyAndDeathOnlyClearsItsOwnRegistrations() {
        var index = new LocationRegistrationIndex();
        BinderFixture first = new BinderFixture(), second = new BinderFixture();
        Object registration = new Object();
        index.add(new LocationRegistrationIndex.Entry(new Object(), new Object(), first.binder,
                "gps", "owner", 10001, 12, 0, 1000, null, null, null), 0);
        index.add(new LocationRegistrationIndex.Entry(new Object(), registration, second.binder,
                "network", "owner", 10001, 12, 0, 1000, null, null, null), 0);
        var firstDeath = new LocationListenerDeath(first.binder, death -> index.removeBinder(first.binder));
        var secondDeath = new LocationListenerDeath(second.binder, death -> index.removeBinder(second.binder));
        assertTrue(firstDeath.link());
        assertTrue(secondDeath.link());
        assertEquals(1, first.links);
        assertEquals(1, second.links);
        first.recipient.binderDied();
        first.recipient.binderDied();
        assertEquals(1, index.size());
        assertSame(registration, index.snapshot().getFirst().registration());
        assertTrue(secondDeath.alive());
        firstDeath.close();
        secondDeath.close();
        firstDeath.close();
        assertEquals(1, first.unlinks);
        assertEquals(1, second.unlinks);
    }

    @Test public void failedLinkAndAlreadyDeadBinderNeverCountAsLive() {
        BinderFixture failed = new BinderFixture();
        failed.failLink = true;
        List<LocationListenerDeath> deaths = new ArrayList<>();
        var failedDeath = new LocationListenerDeath(failed.binder, deaths::add);
        assertFalse(failedDeath.link());
        assertFalse(failedDeath.alive());
        assertEquals(List.of(failedDeath), deaths);
        failedDeath.close();
        assertEquals(0, failed.unlinks);

        BinderFixture dead = new BinderFixture();
        dead.alive = false;
        var deadDeath = new LocationListenerDeath(dead.binder, deaths::add);
        assertFalse(deadDeath.link());
        assertFalse(deadDeath.alive());
        deadDeath.close();
        assertEquals(1, dead.unlinks);
    }

    @Test public void stopRacingLinkUnlinksTheLateRecipientAndDoesNotNotifyNewRuntime() {
        BinderFixture binder = new BinderFixture();
        int[] deaths = {0};
        var death = new LocationListenerDeath(binder.binder, ignored -> deaths[0]++);
        binder.duringLink = death::close;
        assertFalse(death.link());
        assertEquals(1, binder.unlinks);
        binder.recipient.binderDied();
        assertEquals(0, deaths[0]);
        death.close();
        assertEquals(1, binder.unlinks);
    }

    @Test public void callbackCarriesRecipientIdentityForOldFailureIsolation() {
        BinderFixture binder = new BinderFixture();
        List<LocationListenerDeath> deaths = new ArrayList<>();
        var old = new LocationListenerDeath(binder.binder, deaths::add);
        assertTrue(old.link());
        old.close();
        var replacement = new LocationListenerDeath(binder.binder, deaths::add);
        assertTrue(replacement.link());
        old.binderDied();
        assertTrue(deaths.isEmpty());
        binder.recipient.binderDied();
        assertEquals(List.of(replacement), deaths);
        replacement.close();
    }
}
