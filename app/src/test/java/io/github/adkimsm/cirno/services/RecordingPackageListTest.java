package io.github.adkimsm.cirno.services;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;

public class RecordingPackageListTest {
    static class OldPackageList {
        private String[] getPackageList() {
            return new String[]{"old"};
        }
    }

    static class ParentPackageList {
        String[] getPackageNames() {
            return new String[]{"new"};
        }
    }

    static class NewPackageList extends ParentPackageList {}

    @Test public void supportsLegacyAndRenamedPackageListMethods() throws Exception {
        assertArrayEquals(new String[]{"old"},
                RecordingEvidence.packageNames(new OldPackageList()));
        assertArrayEquals(new String[]{"new"},
                RecordingEvidence.packageNames(new NewPackageList()));
    }
}
