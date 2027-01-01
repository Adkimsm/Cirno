package io.github.adkimsm.cirno.handlers;

import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.FileDescriptor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CopyOnWriteArrayList;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class OverlayHandlerMemoryTest {
    private static final String PKG = "com.example.overlay";
    private static final int USER_ID = 0;

    @Before
    public void setUp() {
        OverlayHandler.resetForTest();
        AppService.clearRecords();
    }

    @After
    public void tearDown() {
        OverlayHandler.resetForTest();
        AppService.clearRecords();
    }

    @Test
    public void addAndRemoveConsumesPendingMapsAndUnlinksDeathRecipient() throws Exception {
        AppRecord record = registerRecord(PKG, 10123);
        FakeBinder token = new FakeBinder(true, false);

        OverlayHandler.markPending(token);
        OverlayHandler.onWindowAppVisibilityChanged(PKG, USER_ID, token, false);
        OverlayHandler.onWindowAppOpVisibilityChanged(PKG, USER_ID, token, true);
        assertEquals(2, OverlayHandler.pendingVisibilityCountForTest());
        assertTrue(OverlayHandler.isTrackedOrPending(token));

        OverlayHandler.onWindowAdded(PKG, USER_ID, token);
        assertEquals(0, OverlayHandler.pendingVisibilityCountForTest());
        assertEquals(1, OverlayHandler.deathRecipientCountForTest());
        assertEquals(1, token.linkCount);
        assertEquals(0, token.unlinkCount);

        OverlayHandler.onWindowRemoved(PKG, USER_ID, token);
        assertEquals(0, OverlayHandler.deathRecipientCountForTest());
        assertEquals(0, OverlayHandler.pendingVisibilityCountForTest());
        assertFalse(OverlayHandler.isTrackedOrPending(token));
        assertEquals(1, token.unlinkCount);
        assertFalse(record.getAppState().isOverlay());
    }

    @Test
    public void failedLinkToDeathRollsBackAllTrackingState() throws Exception {
        registerRecord(PKG, 10124);
        FakeBinder deadToken = new FakeBinder(false, true);

        OverlayHandler.markPending(deadToken);
        OverlayHandler.onWindowAppOpVisibilityChanged(PKG, USER_ID, deadToken, false);
        OverlayHandler.onWindowAdded(PKG, USER_ID, deadToken);

        assertEquals(0, OverlayHandler.deathRecipientCountForTest());
        assertEquals(0, OverlayHandler.pendingVisibilityCountForTest());
        assertFalse(OverlayHandler.isTrackedOrPending(deadToken));
    }

    @Test
    public void failedAddWindowCleansPendingTokenAndVisibility() throws Exception {
        registerRecord(PKG, 10125);
        FakeBinder token = new FakeBinder(true, false);

        OverlayHandler.markPending(token);
        OverlayHandler.onWindowAppOpVisibilityChanged(PKG, USER_ID, token, false);
        assertTrue(OverlayHandler.isTrackedOrPending(token));
        assertEquals(1, OverlayHandler.pendingVisibilityCountForTest());

        OverlayHandler.onWindowAddFailed(token);
        assertFalse(OverlayHandler.isTrackedOrPending(token));
        assertEquals(0, OverlayHandler.pendingVisibilityCountForTest());
    }

    @Test
    public void stopForHotReloadUnlinksAllRecipientsAndBlocksLateAdds() throws Exception {
        registerRecord(PKG, 10126);
        FakeBinder token = new FakeBinder(true, false);
        OverlayHandler.onWindowAdded(PKG, USER_ID, token);
        assertEquals(1, token.linkCount);
        assertEquals(1, OverlayHandler.deathRecipientCountForTest());

        OverlayHandler.stopForHotReload();
        assertEquals(1, token.unlinkCount);
        assertEquals(0, OverlayHandler.deathRecipientCountForTest());
        assertFalse(OverlayHandler.isTrackedOrPending(token));

        FakeBinder lateToken = new FakeBinder(true, false);
        OverlayHandler.onWindowAdded(PKG, USER_ID, lateToken);
        assertEquals(0, lateToken.linkCount);
        assertEquals(0, OverlayHandler.deathRecipientCountForTest());
    }

    private static AppRecord registerRecord(String pkg, int uid) throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field f = unsafeClass.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Object unsafe = f.get(null);
        Method allocate = unsafeClass.getMethod("allocateInstance", Class.class);
        Method offset = unsafeClass.getMethod("objectFieldOffset", Field.class);
        Method putObject = unsafeClass.getMethod("putObject", Object.class, long.class, Object.class);
        Method putInt = unsafeClass.getMethod("putInt", Object.class, long.class, int.class);

        AppRecord record = (AppRecord) allocate.invoke(unsafe, AppRecord.class);
        putObject.invoke(unsafe, record, offset.invoke(unsafe, AppRecord.class.getDeclaredField("packageName")), pkg);
        putInt.invoke(unsafe, record, offset.invoke(unsafe, AppRecord.class.getDeclaredField("userId")), USER_ID);
        putInt.invoke(unsafe, record, offset.invoke(unsafe, AppRecord.class.getDeclaredField("uid")), uid);
        putObject.invoke(unsafe, record, offset.invoke(unsafe, AppRecord.class.getDeclaredField("appState")), new AppState());
        putObject.invoke(unsafe, record, offset.invoke(unsafe, AppRecord.class.getDeclaredField("processRecords")),
                new CopyOnWriteArrayList<ProcessRecord>());
        Method put = AppService.class.getDeclaredMethod("putRecordForTest", int.class, String.class, AppRecord.class);
        put.setAccessible(true);
        put.invoke(null, USER_ID, pkg, record);
        return record;
    }

    private static final class FakeBinder implements IBinder {
        private final boolean alive;
        private final boolean failLink;
        int linkCount;
        int unlinkCount;

        FakeBinder(boolean alive, boolean failLink) {
            this.alive = alive;
            this.failLink = failLink;
        }

        @Override public String getInterfaceDescriptor() { return null; }
        @Override public boolean pingBinder() { return alive; }
        @Override public boolean isBinderAlive() { return alive; }
        @Override public IInterface queryLocalInterface(String descriptor) { return null; }
        @Override public void dump(FileDescriptor fd, String[] args) {}
        @Override public void dumpAsync(FileDescriptor fd, String[] args) {}
        @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) { return false; }

        @Override
        public void linkToDeath(DeathRecipient recipient, int flags) throws RemoteException {
            if (failLink) {
                throw new RemoteException("dead");
            }
            linkCount++;
        }

        @Override
        public boolean unlinkToDeath(DeathRecipient recipient, int flags) {
            unlinkCount++;
            return true;
        }
    }
}
