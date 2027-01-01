package org.sakion.rekernel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

public class ReKernelProtocolTest {
    private static final int FAMILY = 48;
    private final int previousFamily = GenericUtils.familyId;
    private final int previousGroup = GenericUtils.mcastGroupId;
    private final byte previousCommand = GenericUtils.versionCommand;

    @After
    public void restoreFamily() {
        GenericUtils.familyId = previousFamily;
        GenericUtils.mcastGroupId = previousGroup;
        GenericUtils.versionCommand = previousCommand;
    }

    // nlctrl advertises operation IDs inside an array of nested attributes.
    private static ByteBuffer family(String group, int... commands) {
        ByteBuffer buf = NetlinkUtils.nlBuf(256);
        NetlinkUtils.putNlMsgHdr(buf, 0, 16, 0, 1, 0);
        NetlinkUtils.putGenlHdr(buf, 1, 2);
        NetlinkUtils.putAttrBytes(buf, 1, NetlinkUtils.nlBuf(2).putShort((short) FAMILY).array());
        ByteBuffer ops = NetlinkUtils.nlBuf(commands.length * 12);
        for (int i = 0; i < commands.length; i++) {
            ops.putShort((short) 12).putShort((short) (0x8001 + i));
            NetlinkUtils.putAttrU32(ops, 1, commands[i]);
        }
        NetlinkUtils.putAttrBytes(buf, 0x8006, ops.array());
        byte[] name = (group + "\0").getBytes(StandardCharsets.US_ASCII);
        ByteBuffer groups = NetlinkUtils.nlBuf(16 + NetlinkUtils.align4(name.length));
        groups.putShort((short) groups.capacity()).putShort((short) 1);
        NetlinkUtils.putAttrBytes(groups, 1, name);
        NetlinkUtils.putAttrU32(groups, 2, 51);
        NetlinkUtils.putAttrBytes(buf, 7, groups.array());
        buf.putInt(0, buf.position());
        buf.flip();
        return buf;
    }

    private static ByteBuffer message(int cmd, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.US_ASCII);
        int size = 24 + NetlinkUtils.align4(bytes.length);
        ByteBuffer buf = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
        NetlinkUtils.putNlMsgHdr(buf, size, FAMILY, 0, 1, 0);
        NetlinkUtils.putGenlHdr(buf, cmd, 1);
        NetlinkUtils.putAttrBytes(buf, 1, bytes);
        return buf;
    }

    @Test
    public void negotiatesVersionCommandOnEachConnection() {
        ByteBuffer old = family("events", 2, 3, 4, 5);
        assertTrue(GenericUtils.parseFamilyReply(old, old.limit()));
        assertEquals(5, GenericUtils.versionCommand);
        ByteBuffer legacyVersion = message(5, "10.0\0");
        assertEquals("10.0", GenericUtils.extractVersion(legacyVersion, legacyVersion.limit()));

        ByteBuffer current = family("events", 2, 3, 4);
        assertTrue(GenericUtils.parseFamilyReply(current, current.limit()));
        assertEquals(FAMILY, GenericUtils.familyId);
        assertEquals(51, GenericUtils.mcastGroupId);
        assertEquals(4, GenericUtils.versionCommand);
        assertNull(GenericUtils.extractVersion(legacyVersion, legacyVersion.limit()));
        for (String version : new String[] {"11.7-rust", "11.7"}) {
            ByteBuffer reply = message(4, version + "\0");
            assertEquals(version, GenericUtils.extractVersion(reply, reply.limit()));
            assertEquals(-1L, GenericUtils.extractEventRegion(reply, reply.limit()));
        }
    }

    @Test
    public void rejectsMissingGroupWrongFamilyAndTruncatedMessages() {
        ByteBuffer wrong = family("report", 2, 3, 4);
        assertFalse(GenericUtils.parseFamilyReply(wrong, wrong.limit()));
        ByteBuffer current = family("events", 2, 3, 4);
        assertFalse(GenericUtils.parseFamilyReply(current, current.limit() - 1));
        assertTrue(GenericUtils.parseFamilyReply(current, current.limit()));
        ByteBuffer event = message(1, "type=Binder,bindertype=transaction;");
        assertEquals(-1L, GenericUtils.extractEventRegion(event, event.limit() - 1));
        event.putShort(4, (short) (FAMILY + 1));
        assertEquals(-1L, GenericUtils.extractEventRegion(event, event.limit()));
        event.putShort(4, (short) FAMILY);
        event.putShort(20, (short) 1024);
        assertEquals(-1L, GenericUtils.extractEventRegion(event, event.limit()));
    }

    @Test
    public void readsRustBinderNetlinkAndEbpfPayloads() {
        ByteBuffer current = family("events", 2, 3, 4);
        assertTrue(GenericUtils.parseFamilyReply(current, current.limit()));
        checkBinder("transaction", 0, "SYNC_BINDER", -1, ReKernel.Callback.BINDER_TRANSACTION);
        checkBinder("reply", 0, "SYNC_BINDER_REPLY", -1, ReKernel.Callback.BINDER_REPLY);
        checkBinder("transaction", 1, "", 42, ReKernel.Callback.BINDER_TRANSACTION);
        checkBinder("transaction", 1, "", Integer.MIN_VALUE, ReKernel.Callback.BINDER_TRANSACTION);
        checkBinder("oneway_spam_suspect", 1, "ONEWAY_SPAM_SUSPECT", -1,
                ReKernel.Callback.BINDER_ONEWAY_SPAM_SUSPECT);
        checkBinder("free_buffer_full", 1, "FREE_BUFFER_FULL", -1, ReKernel.Callback.BINDER_FREE_BUFFER_FULL);
    }

    private static void checkBinder(String subtype, int oneway, String rpc, int code, int expectedType) {
        String line = "type=Binder,bindertype=" + subtype + ",oneway=" + oneway
                + ",from_pid=12,from=1000,target_pid=34,target=10001,rpc_name=" + rpc + ",code=" + code + ";";
        ByteBuffer event = message(1, line);
        long region = GenericUtils.extractEventRegion(event, event.limit());
        assertTrue(region >= 0);
        ReKernel.AsciiView payload = new ReKernel.AsciiView().set(event, (int) (region >>> 32), (int) region);
        byte[] stream = (line + "\n").getBytes(StandardCharsets.US_ASCII);
        ReKernel.AsciiView ebpf = new ReKernel.AsciiView().set(ByteBuffer.wrap(stream), 0, stream.length - 1);
        for (ReKernel.AsciiView data : new ReKernel.AsciiView[]{payload, ebpf}) {
            ReKernel.KvScan kv = data.scanner(data.indexOf("type"), data.lastIndexOf(';'));
            assertTrue(kv.has("type") && kv.valueIs("Binder"));
            assertEquals(expectedType, kv.binderType());
            assertEquals(oneway, kv.getInt("oneway"));
            assertEquals(10001, kv.getInt("target"));
            assertEquals(34, kv.getInt("target_pid"));
            assertEquals(rpc, kv.getOrEmpty("rpc_name"));
            assertEquals(code, kv.getInt("code"));
        }
    }
}
