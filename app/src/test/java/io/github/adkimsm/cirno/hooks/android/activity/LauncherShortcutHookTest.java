package io.github.adkimsm.cirno.hooks.android.activity;

import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.IBinder;

import org.junit.Test;

import static org.junit.Assert.*;

public class LauncherShortcutHookTest {
    @Test public void sdk37EntryPrependsActivityTokenAndKeepsPublisherAndUserPositions() {
        for (int sdk = 31; sdk <= 37; sdk++) {
            var args = LauncherShortcutHook.entryArgs(sdk);
            int offset = sdk >= 37 ? 1 : 0;
            assertEquals(7 + offset, args.length);
            if (sdk >= 37) assertSame(IBinder.class, args[0]);
            for (int i = 0; i < 4; i++) assertSame(String.class, args[offset + i]);
            assertSame(Rect.class, args[offset + 4]);
            assertSame(Bundle.class, args[offset + 5]);
            assertSame(int.class, args[offset + 6]);
        }
    }

    @Test public void sdk37PublisherPrependsTheSameActivityToken() {
        for (int sdk = 31; sdk <= 37; sdk++) {
            var args = LauncherShortcutHook.publisherArgs(sdk);
            int offset = sdk >= 37 ? 1 : 0;
            assertEquals(5 + offset, args.length);
            if (sdk >= 37) assertSame(IBinder.class, args[0]);
            assertSame(Intent[].class, args[offset]);
            assertSame(String.class, args[offset + 1]);
            assertSame(String.class, args[offset + 2]);
            assertSame(Bundle.class, args[offset + 3]);
            assertSame(int.class, args[offset + 4]);
        }
    }
}
