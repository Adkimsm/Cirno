package org.sakion.rekernel;

import java.nio.ByteBuffer;

/**
 * Pure-Java Generic Netlink wire codec for myflavor/ReKernel-X (v1.0–v1.6).
 */
final class ReKernelXProtocol {
    private ReKernelXProtocol() {}

    static final String[] GENL_FAMILY_NAMES = { "rekernel_x2", "rekernel_x" };
    static final String GENL_MCGRP_NAME = "events";
    static final byte GENL_VERSION = 1;

    static final byte RKX_C_EVENT = 1;
    static final byte RKX_C_ADD_MONITOR_NET = 2;
    static final byte RKX_C_DEL_MONITOR_NET = 3;

    static final int RKX_A_EVENT = 1;

    static final int RKX_A_BINDER = 10;
    static final int RKX_A_BINDER_TYPE = 11;
    static final int RKX_A_BINDER_ONEWAY = 12;
    static final int RKX_A_BINDER_FROM_PID = 13;
    static final int RKX_A_BINDER_FROM_UID = 14;
    static final int RKX_A_BINDER_TARGET_PID = 15;
    static final int RKX_A_BINDER_TARGET_UID = 16;
    static final int RKX_A_BINDER_CODE = 17;
    static final int RKX_A_BINDER_RPC_NAME = 18;

    static final int RKX_A_SIGNAL = 20;
    static final int RKX_A_SIGNAL_SIGNAL = 21;
    static final int RKX_A_SIGNAL_KILLER_PID = 22;
    static final int RKX_A_SIGNAL_KILLER_UID = 23;
    static final int RKX_A_SIGNAL_DST_PID = 24;
    static final int RKX_A_SIGNAL_DST_UID = 25;

    static final int RKX_A_NETWORK = 30;
    static final int RKX_A_NETWORK_PROTO = 31;
    static final int RKX_A_NETWORK_TARGET_UID = 32;
    static final int RKX_A_NETWORK_DATA_LEN = 33;

    static final int RKX_A_UID = 40;

    static final int RKX_BINDER_TRANSACTION = 1;
    static final int RKX_BINDER_REPLY = 2;
    static final int RKX_BINDER_FREE_BUFFER_FULL = 3;

    static final int RKX_NET_PROTO_IPV4 = 4;
    static final int RKX_NET_PROTO_IPV6 = 6;

    interface EventSink {
        void onBinder(int type, boolean oneway, int fromUid, int fromPid,
                      int targetUid, int targetPid, String rpcName, int code);

        void onSignal(int signal, int killerUid, int killerPid, int targetUid, int targetPid);

        void onNetwork(int proto, int targetUid, int dataLen);
    }

    static ByteBuffer buildMonitorNetCommand(int familyId, int seq, byte cmd, int uid) {
        int total = NetlinkUtils.NLMSG_HDRLEN + NetlinkUtils.GENL_HDRLEN + NetlinkUtils.NLA_HDRLEN + 4;
        ByteBuffer buf = NetlinkUtils.nlBuf(total);
        NetlinkUtils.putNlMsgHdr(buf, total, familyId, GenericUtils.NLM_F_REQUEST, seq, 0);
        NetlinkUtils.putGenlHdr(buf, cmd, GENL_VERSION);
        NetlinkUtils.putAttrU32(buf, RKX_A_UID, uid);
        return buf;
    }

    static void dispatchDatagram(ByteBuffer buf, int length, int expectedFamilyId, EventSink sink) {
        int offset = 0;
        while (offset + NetlinkUtils.NLMSG_HDRLEN <= length) {
            int nlmsgLen = buf.getInt(offset);
            if (nlmsgLen < NetlinkUtils.NLMSG_HDRLEN || offset + nlmsgLen > length)
                break;

            int nlmsgType = buf.getShort(offset + 4) & 0xFFFF;
            int msgEnd = offset + nlmsgLen;
            if (nlmsgType == expectedFamilyId && nlmsgLen >= NetlinkUtils.NLMSG_HDRLEN + NetlinkUtils.GENL_HDRLEN) {
                int genlCmd = buf.get(offset + NetlinkUtils.NLMSG_HDRLEN) & 0xFF;
                if (genlCmd == RKX_C_EVENT) {
                    parseEventMessage(buf, offset + NetlinkUtils.NLMSG_HDRLEN + NetlinkUtils.GENL_HDRLEN, msgEnd, sink);
                }
            }

            int step = NetlinkUtils.align4(nlmsgLen);
            if (step <= 0)
                break;
            offset += step;
        }
    }

    private static void parseEventMessage(ByteBuffer buf, int start, int end, EventSink sink) {
        NetlinkUtils.AttrCursor top = new NetlinkUtils.AttrCursor(buf, start, end);
        while (top.next()) {
            if (top.type != RKX_A_EVENT)
                continue;
            int evtEnd = Math.min(top.dataPos + top.dataLen, end);
            NetlinkUtils.AttrCursor evt = new NetlinkUtils.AttrCursor(buf, top.dataPos, evtEnd);
            while (evt.next()) {
                int subEnd = Math.min(evt.dataPos + evt.dataLen, evtEnd);
                if (evt.type == RKX_A_BINDER) {
                    parseBinder(buf, evt.dataPos, subEnd, sink);
                } else if (evt.type == RKX_A_SIGNAL) {
                    parseSignal(buf, evt.dataPos, subEnd, sink);
                } else if (evt.type == RKX_A_NETWORK) {
                    parseNetwork(buf, evt.dataPos, subEnd, sink);
                }
            }
        }
    }

    private static void parseBinder(ByteBuffer buf, int start, int end, EventSink sink) {
        int rawType = -1;
        int rawOneway = 0;
        int fromPid = -1;
        int fromUid = -1;
        int targetPid = -1;
        int targetUid = -1;
        int code = -1;
        String rpcName = "";

        NetlinkUtils.AttrCursor attr = new NetlinkUtils.AttrCursor(buf, start, end);
        while (attr.next()) {
            int dataEnd = Math.min(attr.dataPos + attr.dataLen, end);
            int available = dataEnd - attr.dataPos;
            switch (attr.type) {
                case RKX_A_BINDER_TYPE -> {
                    if (available >= 4) rawType = buf.getInt(attr.dataPos);
                }
                case RKX_A_BINDER_ONEWAY -> {
                    if (available >= 4) rawOneway = buf.getInt(attr.dataPos);
                }
                case RKX_A_BINDER_FROM_PID -> {
                    if (available >= 4) fromPid = buf.getInt(attr.dataPos);
                }
                case RKX_A_BINDER_FROM_UID -> {
                    if (available >= 4) fromUid = buf.getInt(attr.dataPos);
                }
                case RKX_A_BINDER_TARGET_PID -> {
                    if (available >= 4) targetPid = buf.getInt(attr.dataPos);
                }
                case RKX_A_BINDER_TARGET_UID -> {
                    if (available >= 4) targetUid = buf.getInt(attr.dataPos);
                }
                case RKX_A_BINDER_CODE -> {
                    if (available >= 4) code = buf.getInt(attr.dataPos);
                }
                case RKX_A_BINDER_RPC_NAME -> {
                    if (available > 0) rpcName = NetlinkUtils.readString(buf, attr.dataPos, available);
                }
            }
        }

        int mappedType = switch (rawType) {
            case RKX_BINDER_TRANSACTION -> ReKernel.Callback.BINDER_TRANSACTION;
            case RKX_BINDER_REPLY -> ReKernel.Callback.BINDER_REPLY;
            case RKX_BINDER_FREE_BUFFER_FULL -> ReKernel.Callback.BINDER_FREE_BUFFER_FULL;
            default -> ReKernel.Callback.BINDER_UNKNOWN;
        };

        sink.onBinder(mappedType, rawOneway == 1, fromUid, fromPid, targetUid, targetPid, rpcName, code);
    }

    private static void parseSignal(ByteBuffer buf, int start, int end, EventSink sink) {
        int signal = -1;
        int killerPid = -1;
        int killerUid = -1;
        int dstPid = -1;
        int dstUid = -1;

        NetlinkUtils.AttrCursor attr = new NetlinkUtils.AttrCursor(buf, start, end);
        while (attr.next()) {
            int dataEnd = Math.min(attr.dataPos + attr.dataLen, end);
            int available = dataEnd - attr.dataPos;
            if (available < 4)
                continue;
            switch (attr.type) {
                case RKX_A_SIGNAL_SIGNAL -> signal = buf.getInt(attr.dataPos);
                case RKX_A_SIGNAL_KILLER_PID -> killerPid = buf.getInt(attr.dataPos);
                case RKX_A_SIGNAL_KILLER_UID -> killerUid = buf.getInt(attr.dataPos);
                case RKX_A_SIGNAL_DST_PID -> dstPid = buf.getInt(attr.dataPos);
                case RKX_A_SIGNAL_DST_UID -> dstUid = buf.getInt(attr.dataPos);
            }
        }

        sink.onSignal(signal, killerUid, killerPid, dstUid, dstPid);
    }

    private static void parseNetwork(ByteBuffer buf, int start, int end, EventSink sink) {
        int rawProto = -1;
        int targetUid = -1;
        int dataLen = ReKernel.Callback.DATA_LEN_UNKNOWN;

        NetlinkUtils.AttrCursor attr = new NetlinkUtils.AttrCursor(buf, start, end);
        while (attr.next()) {
            int dataEnd = Math.min(attr.dataPos + attr.dataLen, end);
            int available = dataEnd - attr.dataPos;
            if (available < 4)
                continue;
            switch (attr.type) {
                case RKX_A_NETWORK_PROTO -> rawProto = buf.getInt(attr.dataPos);
                case RKX_A_NETWORK_TARGET_UID -> targetUid = buf.getInt(attr.dataPos);
                case RKX_A_NETWORK_DATA_LEN -> dataLen = buf.getInt(attr.dataPos);
            }
        }

        int mappedProto = switch (rawProto) {
            case RKX_NET_PROTO_IPV4 -> ReKernel.Callback.PROTO_IPV4;
            case RKX_NET_PROTO_IPV6 -> ReKernel.Callback.PROTO_IPV6;
            default -> ReKernel.Callback.PROTO_UNKNOWN;
        };

        sink.onNetwork(mappedProto, targetUid, dataLen);
    }
}
