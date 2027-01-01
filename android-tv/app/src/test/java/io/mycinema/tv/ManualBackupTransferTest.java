package io.mycinema.tv;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class ManualBackupTransferTest {

    @Test
    public void manualArtworkPathNormalizesDesktopAndTvManualSelections() throws Exception {
        JSONObject desktopFilm = new JSONObject()
                .put("posterPath", "poster/manual/abc_123.jpg.jpg")
                .put("backdropPath", "backdrop/manual/hero-99.webp.webp");
        assertEquals("poster/manual/abc_123.jpg.img", DesktopTransfer.manualArtworkPath(desktopFilm, "poster"));
        assertEquals("backdrop/manual/hero-99.webp.img", DesktopTransfer.manualArtworkPath(desktopFilm, "backdrop"));

        JSONObject tvFilm = new JSONObject()
                .put("posterPath", "poster/manual/keep.png.img")
                .put("backdropPath", "backdrop/ab/0123456789abcdef.jpg");
        assertEquals("poster/manual/keep.png.img", DesktopTransfer.manualArtworkPath(tvFilm, "poster"));
        assertNull(DesktopTransfer.manualArtworkPath(tvFilm, "backdrop"));

        JSONObject unsafe = new JSONObject()
                .put("posterPath", "poster/manual/../../etc/passwd.jpg");
        assertNull(DesktopTransfer.manualArtworkPath(unsafe, "poster"));
    }

    @Test
    public void desktopTransferMergePreservesManualArtworkAndTvUserPreferences() throws Exception {
        JSONObject tvPrefs = new JSONObject()
                .put("tv-playback-segments", new JSONObject()
                        .put("seg:1", new JSONObject().put("t", "s").put("v", "{\"introEndMs\":90000}")));
        JSONObject existingFilm = new JSONObject()
                .put("id", "tv-film-1")
                .put("title", "测试电影")
                .put("mediaType", "movie")
                .put("metadataSource", "tmdb")
                .put("externalId", "100")
                .put("genres", new JSONArray())
                .put("posterPath", "poster/old-default.img")
                .put("backdropPath", "backdrop/old-default.img");
        JSONObject existingEntry = new JSONObject()
                .put("id", "tv-entry-1")
                .put("filmId", "tv-film-1")
                .put("watchStatus", "want");
        JSONObject current = new JSONObject()
                .put("format", "my-cinema-tv-backup")
                .put("formatVersion", 4)
                .put("collection", new JSONObject()
                        .put("format", "my-cinema-tv-backup")
                        .put("formatVersion", 1)
                        .put("films", new JSONArray().put(existingFilm))
                        .put("entries", new JSONArray().put(existingEntry))
                        .put("collections", new JSONArray())
                        .put("resources", new JSONArray())
                        .put("members", new JSONArray()))
                .put("media", new JSONObject()
                        .put("files", new JSONArray())
                        .put("progress", new JSONArray()))
                .put("cloudProgress", new JSONArray())
                .put("userPreferences", tvPrefs);

        JSONObject desktopFilm = new JSONObject()
                .put("id", "win-film-1")
                .put("title", "测试电影")
                .put("mediaType", "movie")
                .put("metadataSource", "tmdb")
                .put("externalId", "100")
                .put("genres", new JSONArray())
                .put("posterPath", "poster/manual/customPoster.jpg.jpg")
                .put("backdropPath", "backdrop/ab/defaultHash.jpg");
        JSONObject desktopEntry = new JSONObject()
                .put("id", "win-entry-1")
                .put("filmId", "win-film-1")
                .put("watchStatus", "watched");
        JSONObject desktop = new JSONObject()
                .put("format", "my-cinema-export")
                .put("formatVersion", 2)
                .put("films", new JSONArray().put(desktopFilm))
                .put("collectionEntries", new JSONArray().put(desktopEntry))
                .put("collections", new JSONArray())
                .put("collectionFilms", new JSONArray())
                .put("mediaResources", new JSONArray())
                .put("quarkTransfer", new JSONObject().put("version", 1).put("files", new JSONArray()));

        JSONObject merged = DesktopTransfer.merge(desktop, current);
        JSONObject mergedFilm = merged.getJSONObject("collection").getJSONArray("films").getJSONObject(0);
        // Desktop manual poster overrides TV default; desktop non-manual backdrop preserves TV existing backdrop.
        assertEquals("poster/manual/customPoster.jpg.img", mergedFilm.getString("posterPath"));
        assertEquals("backdrop/old-default.img", mergedFilm.getString("backdropPath"));
        // Existing TV preferences remain intact across desktop transfer merge.
        assertTrue(merged.has("userPreferences"));
        assertEquals("{\"introEndMs\":90000}",
                merged.getJSONObject("userPreferences")
                        .getJSONObject("tv-playback-segments")
                        .getJSONObject("seg:1")
                        .getString("v"));
    }

    @Test
    public void cleanUserPreferencesAcceptsTypedPortableStoresAndRejectsSecrets() throws Exception {
        JSONObject valid = new JSONObject()
                .put("tv-playback-bookmarks", new JSONObject()
                        .put("bm:1", new JSONObject().put("t", "s").put("v", "[{\"positionMs\":42000}]")))
                .put("PlayerActivity", new JSONObject()
                        .put("autoNext", new JSONObject().put("t", "b").put("v", true))
                        .put("audioDelayMs", new JSONObject().put("t", "i").put("v", 150))
                        .put("playbackSpeed", new JSONObject().put("t", "f").put("v", 1.25)));

        JSONObject cleaned = TvBackup.cleanUserPreferences(valid);
        assertEquals(true, cleaned.getJSONObject("PlayerActivity").getJSONObject("autoNext").getBoolean("v"));
        assertEquals(150, cleaned.getJSONObject("PlayerActivity").getJSONObject("audioDelayMs").getInt("v"));

        JSONObject forbidden = new JSONObject()
                .put("secrets", new JSONObject()
                        .put("tmdb", new JSONObject().put("t", "s").put("v", "secret-key")));
        try {
            TvBackup.cleanUserPreferences(forbidden);
            fail("Non-portable secret store must be rejected");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }
}
