package io.mycinema.tv;

import org.junit.Test;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TrustedSegmentsAndProfileTest {
    private static DeviceCapabilityProfile memoryProfile() {
        Map<String, String> backing = new HashMap<>();
        return new DeviceCapabilityProfile(new DeviceCapabilityProfile.Store() {
            @Override public String getString(String key, String fallback) {
                return backing.containsKey(key) ? backing.get(key) : fallback;
            }
            @Override public void putString(String key, String value) {
                backing.put(key, value);
            }
        });
    }

    @Test public void trustedSegmentsDeriveExplicitChineseAndEnglishChapters() {
        long duration = 2_400_000L; // 40 minutes
        List<PlaybackChapter> chapters = Arrays.asList(
            new PlaybackChapter(0, "前情提要"),
            new PlaybackChapter(45_000, "Opening Theme"),
            new PlaybackChapter(135_000, "第一幕"),
            new PlaybackChapter(1_200_000, "Chapter 2"),
            new PlaybackChapter(2_220_000, "End Credits")
        );
        EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> derived = TrustedSegments.fromChapters(chapters, duration);
        assertEquals(3, derived.size());
        assertEquals(0L, derived.get(PlaybackSegments.Kind.RECAP).start);
        assertEquals(45_000L, derived.get(PlaybackSegments.Kind.RECAP).end);
        assertEquals(45_000L, derived.get(PlaybackSegments.Kind.INTRO).start);
        assertEquals(135_000L, derived.get(PlaybackSegments.Kind.INTRO).end);
        assertEquals(2_220_000L, derived.get(PlaybackSegments.Kind.CREDITS).start);
        assertEquals(duration, derived.get(PlaybackSegments.Kind.CREDITS).end);
    }

    @Test public void trustedSegmentsRejectGenericTitlesAndOutOfWindowChapters() {
        long duration = 1_800_000L; // 30 minutes
        List<PlaybackChapter> chapters = Arrays.asList(
            new PlaybackChapter(0, "第一幕"),
            new PlaybackChapter(90_000, "第二幕"),
            new PlaybackChapter(150_000, "Credits"), // too early (at 8% of video)
            new PlaybackChapter(1_400_000, "OP"), // too late (at 77% of video)
            new PlaybackChapter(1_795_000, "片尾") // too short (5s < 10s min)
        );
        EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> derived = TrustedSegments.fromChapters(chapters, duration);
        assertTrue(derived.isEmpty());
    }

    @Test public void deviceCapabilityProfileRecordsAndGuidesRecommendation() {
        DeviceCapabilityProfile profile = memoryProfile();
        assertEquals("hevc", DeviceCapabilityProfile.normalizeCodec("H265 / HEVC"));
        assertEquals("h264", DeviceCapabilityProfile.normalizeCodec("avc1"));
        assertEquals("4k", DeviceCapabilityProfile.heightTier(2160));
        assertEquals("1080p", DeviceCapabilityProfile.heightTier(1080));

        assertFalse(profile.isPenalized("hevc", 2160));
        profile.record("hevc", 2160, "libvlc", false, DeviceCapabilityProfile.Outcome.FAILED);
        assertTrue(profile.isPenalized("hevc", 2160));

        profile.record("h264", 1080, "libvlc", false, DeviceCapabilityProfile.Outcome.SMOOTH);
        assertFalse(profile.isPenalized("h264", 1080));

        QuarkCloudVersions.Version v4k = new QuarkCloudVersions.Version(
            "4k", "HLS", "hevc", "aac", "服务端提供地址", 3840, 2160, 2, 12_000_000L, 24.0);
        QuarkCloudVersions.Version v1080 = new QuarkCloudVersions.Version(
            "super", "HLS", "h264", "aac", "服务端提供地址", 1920, 1080, 2, 6_000_000L, 24.0);
        List<QuarkCloudVersions.Version> versions = Arrays.asList(v4k, v1080);

        // Without profile, 4K is preferred at 30 Mbps.
        assertEquals(v4k, PlaybackVersionPolicy.recommend(versions, 30.0, v -> true, null));
        // With profile penalizing 4K HEVC, 1080p H264 is recommended instead.
        assertEquals(v1080, PlaybackVersionPolicy.recommend(versions, 30.0, v -> true, profile));

        DeviceCapabilityProfile.VideoInfo parsed = DeviceCapabilityProfile.parseCloudVariant("4k|3840|2160|hevc|aac|2|HLS");
        assertNotNull(parsed);
        assertEquals("hevc", parsed.codec);
        assertEquals(2160, parsed.height);
        assertNull(DeviceCapabilityProfile.parseCloudVariant(""));
        assertNull(DeviceCapabilityProfile.parseCloudVariant("bad|selector"));
    }

    @Test public void subtitleAppearanceExtendedStyleEnumsResolveSafely() {
        assertEquals(SubtitleAppearance.TextColor.WHITE, SubtitleAppearance.TextColor.fromKey("invalid"));
        assertEquals(SubtitleAppearance.TextColor.WARM_YELLOW, SubtitleAppearance.TextColor.fromKey("yellow"));
        assertEquals(SubtitleAppearance.BorderStyle.NORMAL, SubtitleAppearance.BorderStyle.fromKey(null));
        assertEquals(SubtitleAppearance.BorderStyle.BOLD, SubtitleAppearance.BorderStyle.fromKey("bold"));
        assertEquals(SubtitleAppearance.BackgroundStyle.NONE, SubtitleAppearance.BackgroundStyle.fromKey(""));
        assertEquals(SubtitleAppearance.BackgroundStyle.TRANSLUCENT, SubtitleAppearance.BackgroundStyle.fromKey("translucent"));
        assertNotNull(SubtitleAppearance.TextColor.ICE_CYAN.mpvValue);
        assertNull(TrustedSegments.classifyTitle("Chapter 1"));
    }
}
