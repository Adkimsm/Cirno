package org.sakion.rekernel;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class ReKernelXProtocolTest {

    private static final int NLA_F_NESTED = 0x8000;
    private static final int FAMILY_ID = 39;

    private static final class RecordingSink implements ReKernelXProtocol.EventSink {
        final List<String> events = new ArrayList<>();

        @Override
        public void onBinder(int type, boolean oneway, int fromUid, int fromPid,
                             int targetUid, int targetPid, String rpcName, int code) {
            events.add("binder:" + type + ":" + oneway + ":" + fromUid + ":" + fromPid
                    + ":" + targetUid + ":" + targetPid + ":" + rpcName + ":" + code);
        }

        @Override
        public void onSignal(int signal, int killerUid, int killerPid, int targetUid, int targetPid) {
            events.add("signal:" + signal + ":" + killerUid + ":" + killerPid
                    + ":" + targetUid + ":" + targetPid);
        }

        @Override
        public void onNetwork(int proto, int targetUid, int dataLen) {
            events.add("network:" + proto + ":" + targetUid + ":" + dataLen);
        }
    }

    private static byte[] makeAttrBytes(int type, byte[] payload) {
        int aligned = NetlinkUtils.align4(NetlinkUtils.NLA_HDRLEN + payload.length);
        ByteBuffer b = NetlinkUtils.nlBuf(aligned);
        NetlinkUtils.putAttrBytes(b, type, payload);
        return b.array();
    }

    private static byte[] makeAttrS32(int type, int value) {
        ByteBuffer b = NetlinkUtils.nlBuf(NetlinkUtils.NLA_HDRLEN + 4);
        NetlinkUtils.putAttrU32(b, type, value);
        return b.array();
    }

    private static byte[] makeAttrU16(int type, int value) {
        int aligned = NetlinkUtils.align4(NetlinkUtils.NLA_HDRLEN + 2);
        ByteBuffer b = NetlinkUtils.nlBuf(aligned);
        b.putShort((short) (NetlinkUtils.NLA_HDRLEN + 2));
        b.putShort((short) type);
        b.putShort((short) value);
        return b.array();
    }

    private static byte[] makeAttrU8(int type, int value) {
        int aligned = NetlinkUtils.align4(NetlinkUtils.NLA_HDRLEN + 1);
        ByteBuffer b = NetlinkUtils.nlBuf(aligned);
        b.putShort((short) (NetlinkUtils.NLA_HDRLEN + 1));
        b.putShort((short) type);
        b.put((byte) value);
        return b.array();
    }

    private static byte[] makeAttrNulString(int type, String str) {
        return makeAttrBytes(type, (str + "\u0000").getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] part : parts) total += part.length;
        byte[] out = new byte[total];
        int pos = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, out, pos, part.length);
            pos += part.length;
        }
        return out;
    }

    private static byte[] makeNestedAttr(int type, byte[]... children) {
        return makeAttrBytes(type | NLA_F_NESTED, concat(children));
    }

    private static byte[] makeGenlMessage(int nlmsgType, byte cmd, byte[]... topAttrs) {
        byte[] payload = concat(topAttrs);
        int total = NetlinkUtils.NLMSG_HDRLEN + NetlinkUtils.GENL_HDRLEN + payload.length;
        ByteBuffer buf = NetlinkUtils.nlBuf(total);
        NetlinkUtils.putNlMsgHdr(buf, total, nlmsgType, 0, 1, 0);
        NetlinkUtils.putGenlHdr(buf, cmd, ReKernelXProtocol.GENL_VERSION);
        buf.put(payload);
        return buf.array();
    }

    @Test
    public void parseFamilyReply_extractsFamilyAndEventsGroupWithoutMutatingGlobalState() {
        GenericUtils.familyId = 77;
        GenericUtils.mcastGroupId = 88;

        byte[] otherGrp = makeNestedAttr(1,
                makeAttrNulString(GenericUtils.CTRL_ATTR_MCAST_GRP_NAME, "other"),
                makeAttrS32(GenericUtils.CTRL_ATTR_MCAST_GRP_ID, 12));
        byte[] eventsGrp = makeNestedAttr(2,
                makeAttrNulString(GenericUtils.CTRL_ATTR_MCAST_GRP_NAME, "events"),
                makeAttrS32(GenericUtils.CTRL_ATTR_MCAST_GRP_ID, 42));
        byte[] reply = makeGenlMessage(GenericUtils.GENL_ID_CTRL, (byte) 1,
                makeAttrU16(GenericUtils.CTRL_ATTR_FAMILY_ID, FAMILY_ID),
                makeNestedAttr(GenericUtils.CTRL_ATTR_MCAST_GROUPS, otherGrp, eventsGrp));

        int[] resolved = GenericUtils.parseFamilyReply(
                ByteBuffer.wrap(reply).order(ByteOrder.nativeOrder()), reply.length, "events");
        assertNotNull(resolved);
        assertArrayEquals(new int[] { FAMILY_ID, 42 }, resolved);
        assertEquals(77, GenericUtils.familyId);
        assertEquals(88, GenericUtils.mcastGroupId);
    }

    @Test
    public void parseFamilyReply_rejectsNlmsgError() {
        byte[] errorReply = makeGenlMessage(2 /* NLMSG_ERROR */, (byte) 0);
        int[] resolved = GenericUtils.parseFamilyReply(
                ByteBuffer.wrap(errorReply).order(ByteOrder.nativeOrder()), errorReply.length, "events");
        assertNull(resolved);
    }

    @Test
    public void dispatchDatagram_parsesBinderEventsAndMapsTypes() {
        byte[] binderEvent = makeGenlMessage(FAMILY_ID, ReKernelXProtocol.RKX_C_EVENT,
                makeNestedAttr(ReKernelXProtocol.RKX_A_EVENT,
                        makeNestedAttr(ReKernelXProtocol.RKX_A_BINDER,
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_TYPE, ReKernelXProtocol.RKX_BINDER_TRANSACTION),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_ONEWAY, 0),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_FROM_PID, 1234),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_FROM_UID, 1000),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_TARGET_PID, 5678),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_TARGET_UID, 10234),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_CODE, -1),
                                makeAttrNulString(ReKernelXProtocol.RKX_A_BINDER_RPC_NAME, "SYNC_BINDER"))));

        // Verify DirectByteBuffer path (no backing array) as well as heap buffer
        ByteBuffer direct = ByteBuffer.allocateDirect(binderEvent.length).order(ByteOrder.nativeOrder());
        direct.put(binderEvent);

        RecordingSink sink = new RecordingSink();
        ReKernelXProtocol.dispatchDatagram(direct, binderEvent.length, FAMILY_ID, sink);

        assertEquals(1, sink.events.size());
        assertEquals(
                "binder:" + ReKernel.Callback.BINDER_TRANSACTION + ":false:1000:1234:10234:5678:SYNC_BINDER:-1",
                sink.events.get(0));
    }

    @Test
    public void dispatchDatagram_parsesReplyFreeBufferFullSignalNetworkAndV1EventType() {
        byte[] replyMsg = makeGenlMessage(FAMILY_ID, ReKernelXProtocol.RKX_C_EVENT,
                makeNestedAttr(ReKernelXProtocol.RKX_A_EVENT,
                        makeAttrU8(2 /* v1.0 REKERNEL_X_A_EVENT_TYPE */, 1),
                        makeNestedAttr(ReKernelXProtocol.RKX_A_BINDER,
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_TYPE, ReKernelXProtocol.RKX_BINDER_REPLY),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_ONEWAY, 0),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_FROM_PID, 10),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_FROM_UID, 10100),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_TARGET_PID, 20),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_TARGET_UID, 1000),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_CODE, -1),
                                makeAttrNulString(ReKernelXProtocol.RKX_A_BINDER_RPC_NAME, "SYNC_BINDER_REPLY"))));

        byte[] fullMsg = makeGenlMessage(FAMILY_ID, ReKernelXProtocol.RKX_C_EVENT,
                makeNestedAttr(ReKernelXProtocol.RKX_A_EVENT,
                        makeNestedAttr(ReKernelXProtocol.RKX_A_BINDER,
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_TYPE, ReKernelXProtocol.RKX_BINDER_FREE_BUFFER_FULL),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_ONEWAY, 1),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_FROM_PID, 11),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_FROM_UID, 1000),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_TARGET_PID, 22),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_TARGET_UID, 10200),
                                makeAttrS32(ReKernelXProtocol.RKX_A_BINDER_CODE, -1),
                                makeAttrNulString(ReKernelXProtocol.RKX_A_BINDER_RPC_NAME, "FREE_BUFFER_FULL"))));

        byte[] signalMsg = makeGenlMessage(FAMILY_ID, ReKernelXProtocol.RKX_C_EVENT,
                makeNestedAttr(ReKernelXProtocol.RKX_A_EVENT,
                        makeNestedAttr(ReKernelXProtocol.RKX_A_SIGNAL,
                                makeAttrS32(ReKernelXProtocol.RKX_A_SIGNAL_SIGNAL, 9),
                                makeAttrS32(ReKernelXProtocol.RKX_A_SIGNAL_KILLER_PID, 500),
                                makeAttrS32(ReKernelXProtocol.RKX_A_SIGNAL_KILLER_UID, 1000),
                                makeAttrS32(ReKernelXProtocol.RKX_A_SIGNAL_DST_PID, 600),
                                makeAttrS32(ReKernelXProtocol.RKX_A_SIGNAL_DST_UID, 10300))));

        byte[] netMsg = makeGenlMessage(FAMILY_ID, ReKernelXProtocol.RKX_C_EVENT,
                makeNestedAttr(ReKernelXProtocol.RKX_A_EVENT,
                        makeNestedAttr(ReKernelXProtocol.RKX_A_NETWORK,
                                makeAttrS32(ReKernelXProtocol.RKX_A_NETWORK_PROTO, ReKernelXProtocol.RKX_NET_PROTO_IPV6),
                                makeAttrS32(ReKernelXProtocol.RKX_A_NETWORK_TARGET_UID, 10400),
                                makeAttrS32(ReKernelXProtocol.RKX_A_NETWORK_DATA_LEN, 128))));

        byte[] combined = concat(replyMsg, fullMsg, signalMsg, netMsg);
        RecordingSink sink = new RecordingSink();
        ReKernelXProtocol.dispatchDatagram(
                ByteBuffer.wrap(combined).order(ByteOrder.nativeOrder()), combined.length, FAMILY_ID, sink);

        assertEquals(4, sink.events.size());
        assertEquals(
                "binder:" + ReKernel.Callback.BINDER_REPLY + ":false:10100:10:1000:20:SYNC_BINDER_REPLY:-1",
                sink.events.get(0));
        assertEquals(
                "binder:" + ReKernel.Callback.BINDER_FREE_BUFFER_FULL + ":true:1000:11:10200:22:FREE_BUFFER_FULL:-1",
                sink.events.get(1));
        assertEquals("signal:9:1000:500:10300:600", sink.events.get(2));
        assertEquals("network:" + ReKernel.Callback.PROTO_IPV6 + ":10400:128", sink.events.get(3));
    }

    @Test
    public void dispatchDatagram_ignoresMismatchedFamilyWrongCmdAndTruncatedMessages() {
        byte[] wrongFamily = makeGenlMessage(FAMILY_ID + 1, ReKernelXProtocol.RKX_C_EVENT,
                makeNestedAttr(ReKernelXProtocol.RKX_A_EVENT,
                        makeNestedAttr(ReKernelXProtocol.RKX_A_SIGNAL,
                                makeAttrS32(ReKernelXProtocol.RKX_A_SIGNAL_SIGNAL, 9))));
        byte[] wrongCmd = makeGenlMessage(FAMILY_ID, ReKernelXProtocol.RKX_C_ADD_MONITOR_NET,
                makeAttrS32(ReKernelXProtocol.RKX_A_UID, 10001));
        byte[] combined = concat(wrongFamily, wrongCmd);

        RecordingSink sink = new RecordingSink();
        ReKernelXProtocol.dispatchDatagram(
                ByteBuffer.wrap(combined).order(ByteOrder.nativeOrder()), combined.length, FAMILY_ID, sink);
        assertTrue(sink.events.isEmpty());

        // Truncated message should not throw or emit
        ReKernelXProtocol.dispatchDatagram(
                ByteBuffer.wrap(combined).order(ByteOrder.nativeOrder()), 8, FAMILY_ID, sink);
        assertTrue(sink.events.isEmpty());
    }

    @Test
    public void buildMonitorNetCommand_encodesExpectedHeaderAndUidAttr() {
        ByteBuffer add = ReKernelXProtocol.buildMonitorNetCommand(
                FAMILY_ID, 7, ReKernelXProtocol.RKX_C_ADD_MONITOR_NET, 10256);
        assertEquals(28, add.capacity());
        assertEquals(28, add.getInt(0));
        assertEquals(FAMILY_ID, add.getShort(4) & 0xFFFF);
        assertEquals(GenericUtils.NLM_F_REQUEST, add.getShort(6));
        assertEquals(7, add.getInt(8));
        assertEquals(0, add.getInt(12));
        assertEquals(ReKernelXProtocol.RKX_C_ADD_MONITOR_NET, add.get(16));
        assertEquals(ReKernelXProtocol.GENL_VERSION, add.get(17));
        assertEquals(8, add.getShort(20) & 0xFFFF);
        assertEquals(ReKernelXProtocol.RKX_A_UID, add.getShort(22) & 0xFFFF);
        assertEquals(10256, add.getInt(24));

        ByteBuffer del = ReKernelXProtocol.buildMonitorNetCommand(
                FAMILY_ID, 8, ReKernelXProtocol.RKX_C_DEL_MONITOR_NET, 10256);
        assertEquals(ReKernelXProtocol.RKX_C_DEL_MONITOR_NET, del.get(16));
        assertEquals(8, del.getInt(8));
        assertFalse(add.get(16) == del.get(16));
    }
}
