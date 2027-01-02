package io.mycinema.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import okhttp3.HttpUrl;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class LanSyncClientTest {
    private static final String KEY = "0123456789abcdef0123456789abcdef";

    @Test
    public void validatesPrivateLanHostsAndPins() {
        assertTrue(LanSyncClient.isPrivateLanHost("192.168.1.15"));
        assertTrue(LanSyncClient.isPrivateLanHost("10.0.0.8"));
        assertTrue(LanSyncClient.isPrivateLanHost("172.16.0.2"));
        assertTrue(LanSyncClient.isPrivateLanHost("my-pc.local"));
        assertFalse(LanSyncClient.isPrivateLanHost("8.8.8.8"));
        assertFalse(LanSyncClient.isPrivateLanHost("example.com"));

        HttpUrl normalized = LanSyncClient.normalizeBaseUrl("192.168.1.15");
        assertEquals("http://192.168.1.15:37890/", normalized.toString());

        HttpUrl customPort = LanSyncClient.normalizeBaseUrl("192.168.1.15:40123");
        assertEquals(40123, customPort.port());

        assertEquals("123456", LanSyncClient.normalizePin(" 123456 "));
        try {
            LanSyncClient.normalizeBaseUrl("https://example.com:37890");
            fail("Expected public host to be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("地址") || expected.getMessage().contains("局域网"));
        }
        try {
            LanSyncClient.normalizePin("12ab");
            fail("Expected invalid PIN to be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("配对码"));
        }
    }

    @Test
    public void fetchesTransferAndPrecomputeAssetsIntoPrecomputeStore() throws Exception {
        File dir = Files.createTempDirectory("lan-sync-client-test").toFile();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final String pin = "654321";
        server.createContext("/api/sync/transfer", exchange -> {
            if (!pin.equals(exchange.getRequestHeaders().getFirst("X-MyCinema-Pin"))) {
                exchange.sendResponseHeaders(401, -1);
                exchange.close();
                return;
            }
            byte[] body = new JSONObject()
                .put("protocolVersion", 1)
                .put("transfer", new JSONObject().put("format", "my-cinema-export").put("formatVersion", 2))
                .put("precompute", new JSONArray().put(new JSONObject()
                    .put("key", KEY)
                    .put("vttFile", "storyboard.vtt")
                    .put("spriteFile", "sprite.jpg")))
                .toString()
                .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) { out.write(body); }
        });
        server.createContext("/api/sync/precompute/" + KEY + "/manifest", exchange -> {
            byte[] body = new JSONObject()
                .put("version", 1)
                .put("key", KEY)
                .put("filmId", "tmdb-99")
                .put("fileName", "Movie.mkv")
                .put("durationMs", 1_200_000L)
                .put("segments", new JSONArray().put(new JSONObject()
                    .put("kind", "intro").put("startMs", 5_000L).put("endMs", 95_000L)))
                .put("storyboard", new JSONObject()
                    .put("vttFile", "storyboard.vtt")
                    .put("spriteFile", "sprite.jpg"))
                .toString()
                .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) { out.write(body); }
        });
        server.createContext("/api/sync/precompute/" + KEY + "/asset/storyboard.vtt", exchange -> {
            byte[] body = ("WEBVTT\n\n00:00:00.000 --> 00:00:30.000\nsprite.jpg#xywh=0,0,160,90\n")
                .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) { out.write(body); }
        });
        server.createContext("/api/sync/precompute/" + KEY + "/asset/sprite.jpg", exchange -> {
            byte[] body = "fake-jpeg".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) { out.write(body); }
        });
        server.start();

        try {
            HttpUrl base = LanSyncClient.normalizeBaseUrl("127.0.0.1:" + server.getAddress().getPort());
            LanSyncClient client = new LanSyncClient();
            JSONObject envelope = client.fetchTransferEnvelope(base, pin);
            assertEquals(1, envelope.getInt("protocolVersion"));

            PrecomputeStore store = new PrecomputeStore(dir, 4L * 1024L * 1024L);
            int[] first = client.syncPrecomputeEntries(base, pin, envelope.getJSONArray("precompute"), store);
            assertEquals(1, first[0]);
            assertEquals(0, first[1]);

            PrecomputeStore.Entry cached = store.findForPlayback("tmdb-99", "Movie.mkv");
            assertNotNull(cached);
            assertTrue(cached.hasSprite());
            assertEquals(1, cached.cues.size());

            // Second sync skips already cached precompute entry.
            int[] second = client.syncPrecomputeEntries(base, pin, envelope.getJSONArray("precompute"), store);
            assertEquals(0, second[0]);
            assertEquals(1, second[1]);
        } finally {
            server.stop(0);
            deleteDir(dir);
        }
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
