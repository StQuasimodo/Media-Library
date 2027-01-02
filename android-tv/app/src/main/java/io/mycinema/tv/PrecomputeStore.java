package io.mycinema.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Bounded LRU disk store for desktop-precomputed manifests, WebVTT storyboard
 * cues, and JPEG sprite sheets. Safe for 1 GB / Android 5.1 TVs.
 */
final class PrecomputeStore {
    static final long DEFAULT_MAX_BYTES = 32L * 1024L * 1024L;
    private static final Pattern KEY_PATTERN = Pattern.compile("^[a-f0-9]{16,64}$");
    private static final Pattern FILE_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    private static final Pattern VTT_TIME = Pattern.compile(
        "^(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})(?:\\.(\\d{1,3}))?\\s*-->\\s*(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})(?:\\.(\\d{1,3}))?");
    private static final Pattern XYWH = Pattern.compile("#xywh=(\\d+),(\\d+),(\\d+),(\\d+)");

    static final class SpriteCue {
        final long startMs;
        final long endMs;
        final int x;
        final int y;
        final int width;
        final int height;

        SpriteCue(long startMs, long endMs, int x, int y, int width, int height) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }
    }

    static final class Entry {
        final String key;
        final String filmId;
        final String fileName;
        final long durationMs;
        final EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> segments;
        final List<SpriteCue> cues;
        final File spriteFile;

        Entry(String key, String filmId, String fileName, long durationMs,
              EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> segments,
              List<SpriteCue> cues, File spriteFile) {
            this.key = key;
            this.filmId = filmId;
            this.fileName = fileName;
            this.durationMs = durationMs;
            this.segments = segments;
            this.cues = cues;
            this.spriteFile = spriteFile;
        }

        SpriteCue cueAt(long positionMs) {
            if (cues.isEmpty() || positionMs < 0) return null;
            int lo = 0, hi = cues.size() - 1;
            SpriteCue best = null;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                SpriteCue cue = cues.get(mid);
                if (positionMs < cue.startMs) {
                    hi = mid - 1;
                } else if (positionMs >= cue.endMs) {
                    best = cue;
                    lo = mid + 1;
                } else {
                    return cue;
                }
            }
            return best != null ? best : cues.get(0);
        }

        boolean hasSprite() {
            return spriteFile != null && spriteFile.isFile() && !cues.isEmpty();
        }
    }

    private final File rootDir;
    private final long maxBytes;

    PrecomputeStore(Context context) {
        this(new File(context.getApplicationContext().getFilesDir(), "precompute"), DEFAULT_MAX_BYTES);
    }

    PrecomputeStore(File rootDir, long maxBytes) {
        this.rootDir = rootDir;
        this.maxBytes = Math.max(1024L * 1024L, maxBytes);
    }

    static boolean isValidKey(String key) {
        return key != null && KEY_PATTERN.matcher(key).matches();
    }

    static boolean isValidFileName(String name) {
        return name != null && !name.contains("..") && FILE_PATTERN.matcher(name).matches();
    }

    File entryDir(String key) {
        if (!isValidKey(key)) throw new IllegalArgumentException("Invalid precompute key: " + key);
        return new File(rootDir, key);
    }

    void saveManifest(String key, JSONObject manifest) throws IOException {
        if (!isValidKey(key) || manifest == null || manifest.optInt("version") != 1) {
            throw new IllegalArgumentException("Invalid precompute manifest.");
        }
        File dir = entryDir(key);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create precompute directory.");
        writeAtomic(new File(dir, "manifest.json"), manifest.toString().getBytes(StandardCharsets.UTF_8));
        dir.setLastModified(System.currentTimeMillis());
        enforceQuota();
    }

    void saveAsset(String key, String fileName, byte[] data) throws IOException {
        if (!isValidKey(key) || !isValidFileName(fileName) || data == null || data.length > 8 * 1024 * 1024) {
            throw new IllegalArgumentException("Invalid precompute asset.");
        }
        File dir = entryDir(key);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create precompute directory.");
        writeAtomic(new File(dir, fileName), data);
        dir.setLastModified(System.currentTimeMillis());
        enforceQuota();
    }

    Entry readEntry(String key) {
        if (!isValidKey(key)) return null;
        File dir = entryDir(key);
        File manifestFile = new File(dir, "manifest.json");
        if (!manifestFile.isFile()) return null;
        try {
            String raw = readText(manifestFile);
            JSONObject manifest = new JSONObject(raw);
            if (manifest.optInt("version") != 1 || !key.equals(manifest.optString("key"))) return null;
            dir.setLastModified(System.currentTimeMillis());
            return parseEntry(manifest, dir);
        } catch (Exception ignored) {
            return null;
        }
    }

    Entry findForPlayback(String filmId, String mediaTitleOrFileName) {
        File[] dirs = rootDir.listFiles();
        if (dirs == null || dirs.length == 0) return null;
        String normFilm = filmId == null ? "" : filmId.trim();
        String normFile = normalizeName(mediaTitleOrFileName);
        Entry fallbackByFilm = null;
        for (File dir : dirs) {
            if (!dir.isDirectory() || !isValidKey(dir.getName())) continue;
            Entry entry = readEntry(dir.getName());
            if (entry == null) continue;
            if (!normFile.isEmpty() && !entry.fileName.isEmpty() && normalizeName(entry.fileName).equals(normFile)) {
                return entry;
            }
            if (!normFilm.isEmpty() && normFilm.equals(entry.filmId) && fallbackByFilm == null) {
                fallbackByFilm = entry;
            }
        }
        return fallbackByFilm;
    }

    int enforceQuota() {
        File[] dirs = rootDir.listFiles();
        if (dirs == null || dirs.length == 0) return 0;
        List<File> valid = new ArrayList<>();
        long total = 0;
        for (File dir : dirs) {
            if (!dir.isDirectory()) continue;
            valid.add(dir);
            total += dirSize(dir);
        }
        Collections.sort(valid, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        int evicted = 0;
        for (File dir : valid) {
            if (total <= maxBytes) break;
            long size = dirSize(dir);
            deleteRecursive(dir);
            total -= size;
            evicted++;
        }
        return evicted;
    }

    static List<SpriteCue> parseWebVtt(String vttText) {
        List<SpriteCue> cues = new ArrayList<>();
        if (vttText == null || vttText.isEmpty()) return cues;
        String[] lines = vttText.split("\\r?\\n");
        long pendingStart = -1, pendingEnd = -1;
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.equals("WEBVTT")) {
                if (line.isEmpty()) { pendingStart = -1; pendingEnd = -1; }
                continue;
            }
            Matcher tm = VTT_TIME.matcher(line);
            if (tm.find()) {
                pendingStart = parseTimestampMs(tm.group(1), tm.group(2), tm.group(3), tm.group(4));
                pendingEnd = parseTimestampMs(tm.group(5), tm.group(6), tm.group(7), tm.group(8));
                continue;
            }
            if (pendingStart >= 0 && pendingEnd > pendingStart) {
                Matcher xy = XYWH.matcher(line);
                if (xy.find()) {
                    int x = Integer.parseInt(xy.group(1));
                    int y = Integer.parseInt(xy.group(2));
                    int w = Integer.parseInt(xy.group(3));
                    int h = Integer.parseInt(xy.group(4));
                    if (w > 0 && h > 0) {
                        cues.add(new SpriteCue(pendingStart, pendingEnd, x, y, w, h));
                    }
                    pendingStart = -1;
                    pendingEnd = -1;
                }
            }
        }
        return cues;
    }

    static Bitmap cropCue(File spriteFile, SpriteCue cue) {
        if (spriteFile == null || !spriteFile.isFile() || cue == null || cue.width <= 0 || cue.height <= 0) return null;
        BitmapRegionDecoder decoder = null;
        try {
            decoder = BitmapRegionDecoder.newInstance(spriteFile.getAbsolutePath(), false);
            int right = Math.min(decoder.getWidth(), cue.x + cue.width);
            int bottom = Math.min(decoder.getHeight(), cue.y + cue.height);
            if (cue.x < 0 || cue.y < 0 || right <= cue.x || bottom <= cue.y) return null;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            return decoder.decodeRegion(new Rect(cue.x, cue.y, right, bottom), opts);
        } catch (Exception ignored) {
            return null;
        } finally {
            if (decoder != null) decoder.recycle();
        }
    }

    static Entry parseEntry(JSONObject manifest, File dir) {
        String key = manifest.optString("key", "");
        String filmId = manifest.optString("filmId", "");
        String fileName = manifest.optString("fileName", "");
        long durationMs = Math.max(0L, manifest.optLong("durationMs", 0L));
        EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> segments = parseSegments(manifest.optJSONArray("segments"), durationMs);

        List<SpriteCue> cues = new ArrayList<>();
        File spriteFile = null;
        JSONObject storyboard = manifest.optJSONObject("storyboard");
        if (storyboard != null) {
            String spriteName = storyboard.optString("spriteFile", "");
            String vttName = storyboard.optString("vttFile", "");
            if (dir != null && isValidFileName(spriteName)) {
                File candidate = new File(dir, spriteName);
                if (candidate.isFile()) spriteFile = candidate;
            }
            if (dir != null && isValidFileName(vttName)) {
                File vttFile = new File(dir, vttName);
                if (vttFile.isFile()) {
                    try {
                        cues.addAll(parseWebVtt(readText(vttFile)));
                    } catch (Exception ignored) {}
                }
            }
            if (cues.isEmpty()) {
                JSONObject plan = storyboard.optJSONObject("plan");
                JSONArray planCues = plan != null ? plan.optJSONArray("cues") : null;
                if (planCues != null) {
                    for (int i = 0; i < planCues.length(); i++) {
                        JSONObject c = planCues.optJSONObject(i);
                        if (c == null) continue;
                        long s = Math.max(0L, Math.round(c.optDouble("startSec", 0) * 1000.0));
                        long e = Math.max(s, Math.round(c.optDouble("endSec", 0) * 1000.0));
                        int w = c.optInt("width", 0), h = c.optInt("height", 0);
                        if (e > s && w > 0 && h > 0) {
                            cues.add(new SpriteCue(s, e, c.optInt("x", 0), c.optInt("y", 0), w, h));
                        }
                    }
                }
            }
        }
        return new Entry(key, filmId, fileName, durationMs, segments, cues, spriteFile);
    }

    private static PlaybackSegments.Kind parseKind(String key) {
        if (key == null) return null;
        String clean = key.trim().toLowerCase(Locale.ROOT);
        if ("recap".equals(clean)) return PlaybackSegments.Kind.RECAP;
        if ("intro".equals(clean)) return PlaybackSegments.Kind.INTRO;
        if ("credits".equals(clean)) return PlaybackSegments.Kind.CREDITS;
        return null;
    }

    static EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> parseSegments(JSONArray array, long durationMs) {
        EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> result = new EnumMap<>(PlaybackSegments.Kind.class);
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            PlaybackSegments.Kind kind = parseKind(item.optString("kind", ""));
            if (kind == null || result.containsKey(kind)) continue;
            long start = item.optLong("startMs", -1L);
            long end = item.optLong("endMs", -1L);
            if (start >= 0 && end - start >= 10_000L) {
                result.put(kind, new PlaybackSegments.Range(start, end, Math.max(durationMs, end)));
            }
        }
        return result;
    }

    private static long parseTimestampMs(String h, String m, String s, String ms) {
        long hours = h == null || h.isEmpty() ? 0 : Long.parseLong(h);
        long minutes = Long.parseLong(m);
        long seconds = Long.parseLong(s);
        long millis = 0;
        if (ms != null && !ms.isEmpty()) {
            String padded = (ms + "000").substring(0, 3);
            millis = Long.parseLong(padded);
        }
        return ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L + millis;
    }

    private static String normalizeName(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        if (slash >= 0) trimmed = trimmed.substring(slash + 1);
        return trimmed;
    }

    private static long dirSize(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return 0;
        long bytes = 0;
        for (File f : files) bytes += f.isFile() ? f.length() : dirSize(f);
        return bytes;
    }

    private static void deleteRecursive(File target) {
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) for (File c : children) deleteRecursive(c);
        }
        target.delete();
    }

    private static void writeAtomic(File target, byte[] data) throws IOException {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new IOException("Failed to commit " + target.getName());
        }
    }

    private static String readText(File file) throws IOException {
        byte[] buf = new byte[(int) Math.min(file.length(), 4 * 1024 * 1024)];
        try (FileInputStream in = new FileInputStream(file)) {
            int offset = 0, read;
            while (offset < buf.length && (read = in.read(buf, offset, buf.length - offset)) != -1) {
                offset += read;
            }
            return new String(Arrays.copyOf(buf, offset), StandardCharsets.UTF_8);
        }
    }
}
