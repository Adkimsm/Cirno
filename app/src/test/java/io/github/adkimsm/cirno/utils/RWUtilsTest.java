package io.github.adkimsm.cirno.utils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RWUtilsTest {
    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void writeFrozenAndReadTextHandleZeroOnePidAndLargeContent() throws Exception {
        File knob = tempFolder.newFile("cgroup.freeze");
        assertTrue(RWUtils.pathExists(knob.getAbsolutePath()));
        assertFalse(RWUtils.pathExists(new File(tempFolder.getRoot(), "missing").getAbsolutePath()));

        assertTrue(RWUtils.writeFrozen(knob.getAbsolutePath(), 1, false));
        assertEquals("1", RWUtils.readText(knob.getAbsolutePath()));

        assertTrue(RWUtils.writeFrozen(knob.getAbsolutePath(), 0, false));
        assertEquals("0", RWUtils.readText(knob.getAbsolutePath()));

        assertTrue(RWUtils.writeFrozen(knob.getAbsolutePath(), 45678, false));
        assertEquals("45678", RWUtils.readText(knob.getAbsolutePath()));

        File large = tempFolder.newFile("large.txt");
        String largeText = "x".repeat(2500);
        Files.writeString(large.toPath(), "  " + largeText + "\n", StandardCharsets.UTF_8);
        assertEquals(largeText, RWUtils.readText(large.getAbsolutePath()));
        assertNull(RWUtils.readText(new File(tempFolder.getRoot(), "missing").getAbsolutePath()));
    }
}
