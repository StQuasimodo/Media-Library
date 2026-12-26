package io.mycinema.tv;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class TvUpdatesExportTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void sanitizeExportFilenameAcceptsOnlyExpectedApkNames() {
        assertEquals("My-Cinema-TV-0.3.13-alpha.1-debug.apk",
            TvUpdates.sanitizeExportFilename("My-Cinema-TV-0.3.13-alpha.1-debug.apk"));
        String[] bad = {null, "", "../My-Cinema-TV-1.0.0.apk", "My-Cinema-TV-..apk", "other.apk", "My-Cinema-TV-1.0.0.zip"};
        for (String name : bad) {
            try {
                TvUpdates.sanitizeExportFilename(name);
                fail("Expected rejection for " + name);
            } catch (IllegalArgumentException expected) {
                // expected
            }
        }
    }

    @Test public void copyAndVerifyExportCopiesExactBytesAndRejectsHashMismatch() throws Exception {
        File source = temp.newFile("private.apk");
        byte[] payload = "signed-apk-bytes-v0.3.13".getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream out = new FileOutputStream(source)) {
            out.write(payload);
        }
        String sha256 = TvUpdates.hex(MessageDigest.getInstance("SHA-256").digest(payload));
        File exportDir = new File(temp.getRoot(), "Download/MyCinema");

        File exported = TvUpdates.copyAndVerifyExport(source, exportDir, "My-Cinema-TV-0.3.13-alpha.1-debug.apk", sha256);
        assertTrue(exported.isFile());
        assertEquals(payload.length, exported.length());
        assertFalse(new File(exportDir, "My-Cinema-TV-0.3.13-alpha.1-debug.apk.part").exists());

        try {
            TvUpdates.copyAndVerifyExport(source, exportDir, "My-Cinema-TV-0.3.14-alpha.1-debug.apk", "0000000000000000000000000000000000000000000000000000000000000000");
            fail("Expected hash mismatch failure");
        } catch (IllegalStateException expected) {
            assertFalse(new File(exportDir, "My-Cinema-TV-0.3.14-alpha.1-debug.apk").exists());
            assertFalse(new File(exportDir, "My-Cinema-TV-0.3.14-alpha.1-debug.apk.part").exists());
        }
    }

    @Test public void cleanupOldExportsRemovesStaleApksButPreservesBackups() throws Exception {
        File dir = temp.newFolder("MyCinema");
        File oldApk = new File(dir, "My-Cinema-TV-0.3.11-alpha.1-debug.apk");
        File stalePart = new File(dir, "My-Cinema-TV-0.3.12-alpha.1-debug.apk.part");
        File currentApk = new File(dir, "My-Cinema-TV-0.3.13-alpha.1-debug.apk");
        File backupJson = new File(dir, "my-cinema-backup.json");
        assertTrue(oldApk.createNewFile());
        assertTrue(stalePart.createNewFile());
        assertTrue(currentApk.createNewFile());
        assertTrue(backupJson.createNewFile());

        int removed = TvUpdates.cleanupOldExports(dir, currentApk.getName());
        assertEquals(2, removed);
        assertFalse(oldApk.exists());
        assertFalse(stalePart.exists());
        assertTrue(currentApk.exists());
        assertTrue(backupJson.exists());
    }
}
