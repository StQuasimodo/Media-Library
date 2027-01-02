package io.mycinema.tv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

public final class MpvAdvancedControlsTest {

    @Test
    public void capabilitiesDeclareMpvOnlyFeaturesTruthfully() {
        PlaybackCapabilities mpv = PlaybackCapabilities.MPV;
        assertTrue(mpv.loudnessNormalization);
        assertTrue(mpv.audioEqualizer);
        assertTrue(mpv.subtitleLineSeek);
        assertTrue(mpv.secondarySubtitleQuickToggle);
        assertTrue(mpv.frameStep);
        assertTrue(mpv.abLoop);

        PlaybackCapabilities vlc = PlaybackCapabilities.LIBVLC;
        assertFalse(vlc.loudnessNormalization);
        assertFalse(vlc.audioEqualizer);
        assertFalse(vlc.subtitleLineSeek);
        assertFalse(vlc.secondarySubtitleQuickToggle);
        assertFalse(vlc.frameStep);
        assertFalse(vlc.abLoop);
    }

    @Test
    public void composesNonNestedAudioFilterChainWithLimiter() {
        assertEquals("", PlaybackAudioPreset.buildMpvFilterChain(PlaybackAudioPreset.ORIGINAL, false, PlaybackAudioPreset.flatEq()));

        String loudOnly = PlaybackAudioPreset.buildMpvFilterChain(PlaybackAudioPreset.ORIGINAL, true, null);
        assertEquals("lavfi=[dynaudnorm=f=150:g=15:p=0.9:m=10,alimiter=limit=0.95]", loudOnly);

        String combined = PlaybackAudioPreset.buildMpvFilterChain(
            PlaybackAudioPreset.DIALOGUE,
            true,
            new int[]{2, 0, -4, 4, 0});
        assertTrue(combined.startsWith("lavfi=[highpass=f=120,equalizer=f=2500:t=q:w=1.2:g=4,dynaudnorm="));
        assertTrue(combined.contains("equalizer=f=60:t=q:w=1.0:g=2"));
        assertTrue(combined.contains("equalizer=f=910:t=q:w=1.0:g=-4"));
        assertTrue(combined.contains("equalizer=f=3600:t=q:w=1.0:g=4"));
        assertTrue(combined.endsWith(",alimiter=limit=0.95]"));
        // Never nest lavfi=[ inside lavfi=[
        assertEquals(combined.indexOf("lavfi=["), combined.lastIndexOf("lavfi=["));

        String night = PlaybackAudioPreset.buildMpvFilterChain(PlaybackAudioPreset.NIGHT, false, new int[]{0, 0, 0, 0, 2});
        assertTrue(night.endsWith(",alimiter=limit=0.9]"));
    }

    @Test
    public void clampsAndRoundTripsFiveBandEqPreferences() {
        int[] parsed = PlaybackAudioPreset.parseEq("12,-10,2,bad,4");
        assertArrayEquals(new int[]{6, -6, 2, 0, 4}, parsed);
        assertEquals("6,-6,2,0,4", PlaybackAudioPreset.encodeEq(parsed));
        assertFalse(PlaybackAudioPreset.isFlatEq(parsed));
        assertEquals("已调节 4 段", PlaybackAudioPreset.eqSummary(parsed));

        int[] flat = PlaybackAudioPreset.flatEq();
        assertTrue(PlaybackAudioPreset.isFlatEq(flat));
        assertEquals("0,0,0,0,0", PlaybackAudioPreset.encodeEq(flat));
        assertEquals("默认（平直）", PlaybackAudioPreset.eqSummary(flat));

        // PlayerActivity prefs store is automatically backed up by TvBackup.
        assertTrue(Arrays.asList(TvBackup.PORTABLE_PREFS).contains("PlayerActivity"));
    }
}
