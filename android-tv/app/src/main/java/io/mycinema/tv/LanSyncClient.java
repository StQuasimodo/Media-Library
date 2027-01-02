package io.mycinema.tv;

import android.content.Context;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Read-only LAN incremental sync client (Desktop -> Android TV).
 * Reuses TvBackup + DesktopTransfer non-destructive merge so TV playback
 * progress, manual marks, and local preferences remain intact.
 */
final class LanSyncClient {
    static final int DEFAULT_PORT = 37890;
    private static final int MAX_PRECOMPUTE_PER_SYNC = 24;
    private static final int MAX_ASSET_BYTES = 8 * 1024 * 1024;

    static final class Result {
        final int filmsCount;
        final int precomputeSynced;
        final int precomputeSkipped;

        Result(int filmsCount, int precomputeSynced, int precomputeSkipped) {
            this.filmsCount = filmsCount;
            this.precomputeSynced = precomputeSynced;
            this.precomputeSkipped = precomputeSkipped;
        }
    }

    private final OkHttpClient client;

    LanSyncClient() {
        this(new OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build());
    }

    LanSyncClient(OkHttpClient client) {
        this.client = client;
    }

    static boolean isPrivateLanHost(String host) {
        if (host == null) return false;
        String clean = host.trim().toLowerCase(Locale.ROOT);
        if (clean.isEmpty()) return false;
        if (clean.equals("localhost") || clean.equals("127.0.0.1") || clean.endsWith(".local")) return true;
        String[] parts = clean.split("\\.");
        if (parts.length != 4) return false;
        int[] nums = new int[4];
        for (int i = 0; i < 4; i++) {
            try {
                nums[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException bad) {
                return false;
            }
            if (nums[i] < 0 || nums[i] > 255) return false;
        }
        int a = nums[0], b = nums[1];
        if (a == 10 || a == 127) return true;
        if (a == 192 && b == 168) return true;
        if (a == 172 && b >= 16 && b <= 31) return true;
        return a == 169 && b == 254;
    }

    static HttpUrl normalizeBaseUrl(String rawHost) {
        if (rawHost == null) throw new IllegalArgumentException("请输入电脑局域网地址（例如 192.168.1.10:37890）。");
        String trimmed = rawHost.trim();
        if (trimmed.isEmpty()) throw new IllegalArgumentException("请输入电脑局域网地址（例如 192.168.1.10:37890）。");
        String withScheme = trimmed.startsWith("http://") || trimmed.startsWith("https://")
            ? trimmed
            : "http://" + trimmed;
        HttpUrl parsed = HttpUrl.parse(withScheme);
        if (parsed == null || !"http".equals(parsed.scheme())) {
            throw new IllegalArgumentException("地址格式无效，请使用 局域网IP:端口（例如 192.168.1.10:37890）。");
        }
        if (!parsed.username().isEmpty() || !parsed.password().isEmpty()) {
            throw new IllegalArgumentException("地址不能包含用户名或密码。");
        }
        if (!isPrivateLanHost(parsed.host())) {
            throw new IllegalArgumentException("仅允许连接同一局域网内的电脑地址。");
        }
        int port = trimmed.contains(":") && !trimmed.endsWith(":") ? parsed.port() : DEFAULT_PORT;
        if (!withScheme.replace("http://", "").contains(":")) {
            port = DEFAULT_PORT;
        }
        return new HttpUrl.Builder()
            .scheme("http")
            .host(parsed.host())
            .port(port)
            .build();
    }

    static String normalizePin(String rawPin) {
        String clean = rawPin == null ? "" : rawPin.trim();
        if (!clean.matches("^[0-9]{6}$")) {
            throw new IllegalArgumentException("请输入电脑端显示的 6 位数字配对码。");
        }
        return clean;
    }

    Result sync(Context context, String rawHost, String rawPin) throws Exception {
        HttpUrl base = normalizeBaseUrl(rawHost);
        String pin = normalizePin(rawPin);
        JSONObject envelope = fetchTransferEnvelope(base, pin);
        JSONObject transfer = envelope.optJSONObject("transfer");
        if (transfer == null) throw new IllegalArgumentException("电脑端返回的同步数据不完整。");

        new TvBackup(context).restore(transfer);

        JSONArray films = transfer.optJSONArray("films");
        int filmsCount = films == null ? 0 : films.length();
        PrecomputeStore store = new PrecomputeStore(context);
        int[] precomputeCounts = syncPrecomputeEntries(base, pin, envelope.optJSONArray("precompute"), store);
        return new Result(filmsCount, precomputeCounts[0], precomputeCounts[1]);
    }

    JSONObject fetchTransferEnvelope(HttpUrl base, String pin) throws Exception {
        HttpUrl url = base.newBuilder().addPathSegments("api/sync/transfer").build();
        byte[] bytes = getBytes(url, pin, TvBackup.MAX_BYTES);
        return new JSONObject(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
    }

    int[] syncPrecomputeEntries(HttpUrl base, String pin, JSONArray list, PrecomputeStore store) {
        if (list == null || list.length() == 0 || store == null) return new int[]{0, 0};
        int synced = 0;
        int skipped = 0;
        int limit = Math.min(list.length(), MAX_PRECOMPUTE_PER_SYNC);
        for (int i = 0; i < limit; i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            String key = Json.text(item, "key");
            if (!PrecomputeStore.isValidKey(key)) continue;
            if (store.readEntry(key) != null) {
                skipped++;
                continue;
            }
            try {
                HttpUrl manifestUrl = base.newBuilder()
                    .addPathSegments("api/sync/precompute")
                    .addPathSegment(key)
                    .addPathSegment("manifest")
                    .build();
                byte[] manifestBytes = getBytes(manifestUrl, pin, 512 * 1024);
                JSONObject manifest = new JSONObject(new String(manifestBytes, java.nio.charset.StandardCharsets.UTF_8));
                store.saveManifest(key, manifest);

                String vttFile = Json.text(item, "vttFile");
                if (PrecomputeStore.isValidFileName(vttFile)) {
                    byte[] vttBytes = tryGetAsset(base, pin, key, vttFile, 256 * 1024);
                    if (vttBytes != null) store.saveAsset(key, vttFile, vttBytes);
                }
                String spriteFile = Json.text(item, "spriteFile");
                if (PrecomputeStore.isValidFileName(spriteFile)) {
                    byte[] spriteBytes = tryGetAsset(base, pin, key, spriteFile, MAX_ASSET_BYTES);
                    if (spriteBytes != null) store.saveAsset(key, spriteFile, spriteBytes);
                }
                synced++;
            } catch (Exception ignored) {
                // Precompute assets are optional accelerators; never fail library sync on one missing asset.
            }
        }
        return new int[]{synced, skipped};
    }

    private byte[] tryGetAsset(HttpUrl base, String pin, String key, String fileName, int maxBytes) {
        try {
            HttpUrl url = base.newBuilder()
                .addPathSegments("api/sync/precompute")
                .addPathSegment(key)
                .addPathSegment("asset")
                .addPathSegment(fileName)
                .build();
            return getBytes(url, pin, maxBytes);
        } catch (Exception ignored) {
            return null;
        }
    }

    private byte[] getBytes(HttpUrl url, String pin, int maxBytes) throws IOException {
        Request request = new Request.Builder()
            .url(url)
            .header("X-MyCinema-Pin", pin)
            .get()
            .build();
        try (Response response = client.newCall(request).execute()) {
            int code = response.code();
            if (code == 401) throw new IOException("配对码不正确，请核对电脑端显示的 6 位配对码。");
            if (code == 429) throw new IOException("配对码错误次数过多，请在电脑端刷新配对码后重试。");
            if (code == 403) throw new IOException("电脑端拒绝了连接，请确认电脑与电视在同一局域网。");
            if (!response.isSuccessful()) throw new IOException("同步失败（HTTP " + code + "）。");
            ResponseBody body = response.body();
            if (body == null) throw new IOException("电脑端返回了空响应。");
            try {
                return TmdbClient.read(body.byteStream(), maxBytes);
            } catch (IllegalArgumentException oversized) {
                throw new IOException("同步数据超过电视端体积上限。");
            } catch (IOException io) {
                throw io;
            } catch (Exception failure) {
                throw new IOException("读取同步数据失败。", failure);
            }
        }
    }
}
