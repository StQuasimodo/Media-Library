package io.mycinema.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.EnumMap;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class PrecomputeStoreTest {
    private static final String KEY_A = "0123456789abcdef0123456789abcdef";
    private static final String KEY_B = "fedcba9876543210fedcba9876543210";

    @Test
    public void parsesWebVttCuesAndBinarySearchesPosition() {
        String vtt = "WEBVTT\n\n"
            + "00:00:00.000 --> 00:00:30.000\n"
            + "sprite.jpg#xywh=0,0,160,90\n\n"
            + "00:00:30.000 --> 00:01:00.000\n"
            + "sprite.jpg#xywh=160,0,160,90\n\n"
            + "00:01:00.000 --> 00:01:30.000\n"
            + "sprite.jpg#xywh=320,0,160,90\n";
        List<PrecomputeStore.SpriteCue> cues = PrecomputeStore.parseWebVtt(vtt);
        assertEquals(3, cues.size());
        assertEquals(160, cues.get(1).x);
        assertEquals(90, cues.get(1).height);

        PrecomputeStore.Entry entry = new PrecomputeStore.Entry(
            KEY_A, "film-1", "ep01.mkv", 90_000L,
            new EnumMap<>(PlaybackSegments.Kind.class), cues, null);
        assertEquals(0, entry.cueAt(15_000L).x);
        assertEquals(160, entry.cueAt(45_000L).x);
        assertEquals(320, entry.cueAt(85_000L).x);
    }

    @Test
    public void savesFindsAndEnforcesLruQuota() throws Exception {
        File dir = Files.createTempDirectory("precompute-store-test").toFile();
        try {
            PrecomputeStore store = new PrecomputeStore(dir, 1024L * 1024L); // 1 MiB
            JSONObject manifestA = new JSONObject()
                .put("version", 1)
                .put("key", KEY_A)
                .put("filmId", "tmdb-100")
                .put("fileName", "Episode.01.mkv")
                .put("durationMs", 1_800_000L)
                .put("segments", new JSONArray()
                    .put(new JSONObject()
                        .put("kind", "intro")
                        .put("startMs", 30_000L)
                        .put("endMs", 120_000L)));
            store.saveManifest(KEY_A, manifestA);
            store.saveAsset(KEY_A, "sprite.jpg", new byte[700 * 1024]);
            store.entryDir(KEY_A).setLastModified(System.currentTimeMillis() - 60_000L);

            PrecomputeStore.Entry found = store.findForPlayback("tmdb-100", "Episode.01.mkv");
            assertNotNull(found);
            assertEquals("tmdb-100", found.filmId);
            assertNotNull(found.segments.get(PlaybackSegments.Kind.INTRO));
            assertEquals(120_000L, found.segments.get(PlaybackSegments.Kind.INTRO).end);

            // Re-backdate A so B stays newest and A is evicted when quota is exceeded.
            store.entryDir(KEY_A).setLastModified(System.currentTimeMillis() - 120_000L);
            JSONObject manifestB = new JSONObject()
                .put("version", 1)
                .put("key", KEY_B)
                .put("filmId", "tmdb-200")
                .put("fileName", "Episode.02.mkv")
                .put("durationMs", 1_800_000L)
                .put("segments", new JSONArray());
            store.saveManifest(KEY_B, manifestB);
            store.saveAsset(KEY_B, "sprite.jpg", new byte[700 * 1024]);

            assertNull(store.readEntry(KEY_A));
            assertNotNull(store.readEntry(KEY_B));
        } finally {
            deleteDir(dir);
        }
    }

    @Test
    public void trustedSegmentsResolveEnforcesManualOverChapterOverPrecomputed() {
        PlaybackSegments.Range manual = new PlaybackSegments.Range(10_000L, 80_000L, 1_800_000L);
        EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> chapters = new EnumMap<>(PlaybackSegments.Kind.class);
        chapters.put(PlaybackSegments.Kind.INTRO, new PlaybackSegments.Range(20_000L, 100_000L, 1_800_000L));
        EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> precomputed = new EnumMap<>(PlaybackSegments.Kind.class);
        precomputed.put(PlaybackSegments.Kind.INTRO, new PlaybackSegments.Range(30_000L, 120_000L, 1_800_000L));
        precomputed.put(PlaybackSegments.Kind.CREDITS, new PlaybackSegments.Range(1_680_000L, 1_800_000L, 1_800_000L));

        assertEquals(80_000L, TrustedSegments.resolve(manual, chapters, precomputed, PlaybackSegments.Kind.INTRO).end);
        assertEquals(100_000L, TrustedSegments.resolve(null, chapters, precomputed, PlaybackSegments.Kind.INTRO).end);
        assertEquals(120_000L, TrustedSegments.resolve(null, null, precomputed, PlaybackSegments.Kind.INTRO).end);
        assertEquals(1_800_000L, TrustedSegments.resolve(null, chapters, precomputed, PlaybackSegments.Kind.CREDITS).end);
        assertTrue(PrecomputeStore.isValidKey(KEY_A));
    }

    private static void deleteDir(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) deleteDir(child);
        }
        dir.delete();
    }
}
