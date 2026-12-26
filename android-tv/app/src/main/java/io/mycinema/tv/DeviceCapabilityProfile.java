package io.mycinema.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Tracks device video playback capability by separating:
 * - System-declared MediaCodec capabilities (DECLARED)
 * - Locally observed playback outcomes per codec/tier/engine (VERIFIED)
 * - Unverified/unknown capabilities (UNKNOWN)
 *
 * Diagnostics omit any account, URL, filename, or credential information.
 */
final class DeviceCapabilityProfile {
    enum Evidence {
        DECLARED("系统声明"),
        VERIFIED("本机实测"),
        UNKNOWN("未知");

        final String label;
        Evidence(String label) { this.label = label; }
    }

    enum Outcome {
        SMOOTH("流畅"),
        STUTTER("偏卡顿"),
        FAILED("失败");

        final String label;
        Outcome(String label) { this.label = label; }
    }

    static final class Observation {
        final String codec;
        final String tier;
        final String engine;
        final boolean software;
        final Outcome outcome;
        final int samples;
        final int failCount;
        final int stutterCount;

        Observation(String codec, String tier, String engine, boolean software,
                    Outcome outcome, int samples, int failCount, int stutterCount) {
            this.codec = codec;
            this.tier = tier;
            this.engine = engine;
            this.software = software;
            this.outcome = outcome;
            this.samples = samples;
            this.failCount = failCount;
            this.stutterCount = stutterCount;
        }

        boolean shouldAvoid() {
            return failCount >= 2 || (outcome == Outcome.FAILED && samples == 1)
                || (stutterCount >= 2 && samples >= 2 && stutterCount * 2 >= samples);
        }
    }

    static final class VideoInfo {
        final String codec;
        final int height;

        VideoInfo(String codec, int height) {
            this.codec = normalizeCodec(codec);
            this.height = Math.max(0, height);
        }

        boolean valid() {
            return !"unknown".equals(codec) && height > 0;
        }
    }

    static VideoInfo parseCloudVariant(String selector) {
        if (selector == null || selector.isEmpty()) return null;
        String[] parts = selector.split("\\|");
        if (parts.length < 4) return null;
        try {
            int height = Integer.parseInt(parts[2]);
            VideoInfo info = new VideoInfo(parts[3], height);
            return info.valid() ? info : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    interface Store {
        String getString(String key, String fallback);
        void putString(String key, String value);
    }

    private static final String PREFS = "tv-device-capability-profile";
    private static final String[] TRACKED_MIMES = {"video/avc", "video/hevc", "video/x-vnd.on2.vp9", "video/av01"};
    private final Store store;

    DeviceCapabilityProfile(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.store = new Store() {
            @Override public String getString(String key, String fallback) { return prefs.getString(key, fallback); }
            @Override public void putString(String key, String value) { prefs.edit().putString(key, value).apply(); }
        };
    }

    DeviceCapabilityProfile(Store store) {
        this.store = store;
    }

    static String normalizeCodec(String raw) {
        if (raw == null) return "unknown";
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("hevc") || lower.contains("h265") || lower.contains("h.265") || lower.contains("hvc1") || lower.contains("hev1")) return "hevc";
        if (lower.contains("avc") || lower.contains("h264") || lower.contains("h.264")) return "h264";
        if (lower.contains("vp9") || lower.contains("vp09")) return "vp9";
        if (lower.contains("av01") || lower.equals("av1") || lower.contains("av1 ")) return "av1";
        if (lower.contains("mpeg2")) return "mpeg2";
        if (lower.contains("mpeg4")) return "mpeg4";
        return "unknown";
    }

    static String heightTier(int height) {
        if (height >= 2000) return "4k";
        if (height >= 1000) return "1080p";
        if (height >= 700) return "720p";
        if (height > 0) return "sd";
        return "unknown";
    }

    private static String observationKey(String codec, String tier, String engine, boolean software) {
        return "obs/" + normalizeCodec(codec) + "/" + tier + "/" + engine + "/" + (software ? "sw" : "hw");
    }

    void record(String rawCodec, int height, String engine, boolean software, Outcome outcome) {
        if (outcome == null) return;
        String codec = normalizeCodec(rawCodec);
        String tier = heightTier(height);
        if ("unknown".equals(codec) || "unknown".equals(tier)) return;
        String safeEngine = engine == null || engine.isEmpty() ? "unknown" : engine.toLowerCase(Locale.ROOT);
        Observation previous = get(codec, tier, safeEngine, software);
        int samples = (previous == null ? 0 : previous.samples) + 1;
        int fails = (previous == null ? 0 : previous.failCount) + (outcome == Outcome.FAILED ? 1 : 0);
        int stutters = (previous == null ? 0 : previous.stutterCount) + (outcome == Outcome.STUTTER ? 1 : 0);
        String encoded = outcome.name() + "|" + samples + "|" + fails + "|" + stutters;
        store.putString(observationKey(codec, tier, safeEngine, software), encoded);
    }

    Observation get(String rawCodec, String tier, String engine, boolean software) {
        String codec = normalizeCodec(rawCodec);
        String safeEngine = engine == null || engine.isEmpty() ? "unknown" : engine.toLowerCase(Locale.ROOT);
        String raw = store.getString(observationKey(codec, tier, safeEngine, software), "");
        if (raw == null || raw.isEmpty()) return null;
        String[] parts = raw.split("\\|");
        if (parts.length < 4) return null;
        try {
            Outcome outcome = Outcome.valueOf(parts[0]);
            int samples = Integer.parseInt(parts[1]);
            int fails = Integer.parseInt(parts[2]);
            int stutters = Integer.parseInt(parts[3]);
            return new Observation(codec, tier, safeEngine, software, outcome, samples, fails, stutters);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    boolean isPenalized(String rawCodec, int height) {
        String codec = normalizeCodec(rawCodec);
        String tier = heightTier(height);
        if ("unknown".equals(codec) || "unknown".equals(tier)) return false;
        String[] engines = {"libvlc", "mpv"};
        boolean[] modes = {false, true};
        for (String engine : engines) {
            for (boolean sw : modes) {
                Observation obs = get(codec, tier, engine, sw);
                if (obs != null && obs.shouldAvoid()) return true;
            }
        }
        return false;
    }

    String summary() {
        StringBuilder out = new StringBuilder();
        out.append("设备：").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
            .append(" · Android ").append(Build.VERSION.RELEASE)
            .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        out.append("ABI：").append(Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "未知").append("\n\n");
        out.append("【").append(Evidence.DECLARED.label).append("】硬件视频解码：\n");
        Map<String, String> declared = inspectDeclaredCodecs();
        for (Map.Entry<String, String> entry : declared.entrySet()) {
            out.append("· ").append(entry.getKey()).append("：").append(entry.getValue()).append("\n");
        }
        out.append("\n【").append(Evidence.VERIFIED.label).append("】本机播放记录：\n");
        String[] codecs = {"h264", "hevc", "vp9", "av1"};
        String[] tiers = {"4k", "1080p", "720p"};
        String[] engines = {"libvlc", "mpv"};
        boolean[] modes = {false, true};
        int count = 0;
        for (String codec : codecs) {
            for (String tier : tiers) {
                for (String engine : engines) {
                    for (boolean sw : modes) {
                        Observation obs = get(codec, tier, engine, sw);
                        if (obs == null) continue;
                        count++;
                        out.append("· ").append(codec.toUpperCase(Locale.ROOT)).append(" ")
                            .append(tier).append(" (").append(engine).append("/")
                            .append(sw ? "软解" : "硬解").append(")：")
                            .append(obs.outcome.label).append(" · ")
                            .append(obs.samples).append(" 次\n");
                    }
                }
            }
        }
        if (count == 0) {
            out.append("· 暂无本机实测记录（").append(Evidence.UNKNOWN.label).append("）\n");
        }
        out.append("\n说明：系统声明仅代表 MediaCodec 上报能力，实际流畅度以本机实测为准。");
        return out.toString();
    }

    private static Map<String, String> inspectDeclaredCodecs() {
        Map<String, String> result = new LinkedHashMap<>();
        MediaCodecInfo[] infos;
        try {
            infos = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
        } catch (RuntimeException unavailable) {
            for (String mime : TRACKED_MIMES) result.put(mimeLabel(mime), Evidence.UNKNOWN.label);
            return result;
        }
        for (String mime : TRACKED_MIMES) {
            boolean hwFound = false;
            boolean swFound = false;
            boolean supports4k = false;
            boolean supports1080 = false;
            boolean main10 = false;
            for (MediaCodecInfo info : infos) {
                if (info.isEncoder()) continue;
                MediaCodecInfo.CodecCapabilities caps;
                try {
                    caps = info.getCapabilitiesForType(mime);
                } catch (RuntimeException ignored) {
                    continue;
                }
                if (caps == null) continue;
                boolean sw = isSoftwareDecoder(info.getName());
                if (sw) swFound = true;
                else hwFound = true;
                if (!sw) {
                    MediaCodecInfo.VideoCapabilities video = caps.getVideoCapabilities();
                    if (video != null) {
                        if (video.isSizeSupported(3840, 2160)) supports4k = true;
                        if (video.isSizeSupported(1920, 1080)) supports1080 = true;
                    }
                    if ("video/hevc".equals(mime) && caps.profileLevels != null) {
                        for (MediaCodecInfo.CodecProfileLevel pl : caps.profileLevels) {
                            if (pl.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10) {
                                main10 = true;
                                break;
                            }
                        }
                    }
                }
            }
            String desc;
            if (hwFound) {
                String res = supports4k ? "最高 4K" : supports1080 ? "最高 1080p" : "基础分辨率";
                desc = "硬解支持 · " + res + (main10 ? " · Main10" : "");
            } else if (swFound) {
                desc = "仅软件解码";
            } else {
                desc = "未声明";
            }
            result.put(mimeLabel(mime), desc);
        }
        return result;
    }

    private static boolean isSoftwareDecoder(String name) {
        if (name == null) return true;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.startsWith("omx.google.") || lower.startsWith("c2.android.")
            || lower.contains("ffmpeg") || lower.contains(".sw.") || lower.contains("software");
    }

    private static String mimeLabel(String mime) {
        switch (mime) {
            case "video/avc": return "H.264 / AVC";
            case "video/hevc": return "H.265 / HEVC";
            case "video/x-vnd.on2.vp9": return "VP9";
            case "video/av01": return "AV1";
            default: return mime;
        }
    }
}
