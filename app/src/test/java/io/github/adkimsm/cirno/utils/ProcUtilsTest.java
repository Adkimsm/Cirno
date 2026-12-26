package io.github.adkimsm.cirno.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ProcUtilsTest {
    @Test
    public void parseStartTimeHandlesSpacesAndParenthesesInComm() {
        String stat = "1234 (my (weird) proc) S 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 987654 20 21";
        assertEquals(987654L, ProcUtils.parseStartTime(stat));
    }

    @Test
    public void parseStartTimeAllowsZeroAsValidTick() {
        String stat = "1 (init) S 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 100 200";
        assertEquals(0L, ProcUtils.parseStartTime(stat));
        assertTrue(ProcUtils.sameInstance(0L, 0L));
        assertFalse(ProcUtils.sameInstance(ProcUtils.UNKNOWN_START_TIME, ProcUtils.UNKNOWN_START_TIME));
    }

    @Test
    public void parseStartTimeRejectsMalformedLines() {
        assertEquals(ProcUtils.UNKNOWN_START_TIME, ProcUtils.parseStartTime(null));
        assertEquals(ProcUtils.UNKNOWN_START_TIME, ProcUtils.parseStartTime(""));
        assertEquals(ProcUtils.UNKNOWN_START_TIME, ProcUtils.parseStartTime("123 (short) S 1 2 3"));
        assertEquals(ProcUtils.UNKNOWN_START_TIME, ProcUtils.parseStartTime("123 (bad) S 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 NaN"));
    }

    @Test
    public void parseCgroupV2PathExtractsUnifiedHierarchy() {
        String mixed = "4:memory:/apps/uid_10123\n"
                + "2:freezer:/thaw\n"
                + "0::/apps/uid_10123/pid_4567\n";
        assertEquals("/apps/uid_10123/pid_4567", ProcUtils.parseCgroupV2Path(mixed));
        assertEquals("/frozen", ProcUtils.parseCgroupV2Path("0::/frozen\n"));
        assertNull(ProcUtils.parseCgroupV2Path("2:freezer:/frozen\n"));
        assertNull(ProcUtils.parseCgroupV2Path(null));
    }
}
