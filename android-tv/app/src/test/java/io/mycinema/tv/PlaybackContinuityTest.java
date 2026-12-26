package io.mycinema.tv;

import org.junit.Test;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PlaybackContinuityTest {
    @Test public void capabilitiesDeclareHonestPerEngineSupport(){
        assertFalse(PlaybackCapabilities.LIBVLC.dualSubtitles);
        assertFalse(PlaybackCapabilities.LIBVLC.audioPresets);
        assertTrue(PlaybackCapabilities.LIBVLC.audioSync);
        assertTrue(PlaybackCapabilities.LIBVLC.playbackSpeed);
        assertTrue(PlaybackCapabilities.LIBVLC.aspectRatio);
        assertTrue(PlaybackCapabilities.LIBVLC.chapters);
        assertTrue(PlaybackCapabilities.LIBVLC.bookmarks);
        assertTrue(PlaybackCapabilities.LIBVLC.sleepTimer);

        assertTrue(PlaybackCapabilities.MPV.dualSubtitles);
        assertTrue(PlaybackCapabilities.MPV.subtitleAppearance);
        assertTrue(PlaybackCapabilities.MPV.audioSync);
        assertTrue(PlaybackCapabilities.MPV.playbackSpeed);
        assertTrue(PlaybackCapabilities.MPV.audioPresets);
        assertTrue(PlaybackCapabilities.MPV.aspectRatio);
        assertTrue(PlaybackCapabilities.MPV.chapters);
        assertTrue(PlaybackCapabilities.MPV.bookmarks);
        assertTrue(PlaybackCapabilities.MPV.sleepTimer);
        assertTrue(PlaybackCapabilities.MPV.summary().contains("mpv"));
    }

    @Test public void picturePresetsAspectModesAndArtworkPauseGateWork(){
        assertEquals(PlaybackPicturePreset.STANDARD,PlaybackPicturePreset.fromKey(null));
        assertEquals(PlaybackPicturePreset.CINEMA,PlaybackPicturePreset.fromKey("cinema"));
        assertEquals(0,PlaybackPicturePreset.STANDARD.brightness);
        assertEquals(PlaybackPicturePreset.AspectMode.AUTO,PlaybackPicturePreset.AspectMode.fromKey("unknown"));
        assertEquals(PlaybackPicturePreset.AspectMode.FILL,PlaybackPicturePreset.AspectMode.fromKey("fill"));
        assertEquals(1.0,PlaybackPicturePreset.AspectMode.FILL.mpvPanscan,0.001);

        Artwork.setPlaybackActive(true);
        assertTrue(Artwork.isPlaybackActive());
        Artwork.setPlaybackActive(false);
        assertFalse(Artwork.isPlaybackActive());
    }

    @Test public void audioPresetsResolveSafelyWithPeakLimiters(){
        assertEquals(PlaybackAudioPreset.ORIGINAL,PlaybackAudioPreset.fromKey(null));
        assertEquals(PlaybackAudioPreset.ORIGINAL,PlaybackAudioPreset.fromKey("unknown"));
        assertEquals(PlaybackAudioPreset.DIALOGUE,PlaybackAudioPreset.fromKey("dialogue"));
        assertEquals(PlaybackAudioPreset.NIGHT,PlaybackAudioPreset.fromKey("night"));
        assertEquals("",PlaybackAudioPreset.ORIGINAL.mpvFilter);
        assertTrue(PlaybackAudioPreset.DIALOGUE.mpvFilter.contains("alimiter"));
        assertTrue(PlaybackAudioPreset.NIGHT.mpvFilter.contains("alimiter"));
    }

    @Test public void sleepTimerPolicyFormatsRemainingTimeAndModes(){
        assertEquals(0L,SleepTimerPolicy.Mode.OFF.durationMs());
        assertEquals(900_000L,SleepTimerPolicy.Mode.MIN_15.durationMs());
        assertEquals(0L,SleepTimerPolicy.Mode.END_OF_EPISODE.durationMs());
        assertEquals("睡眠定时",SleepTimerPolicy.menuLabel(SleepTimerPolicy.Mode.OFF,0,1000));
        assertEquals("睡眠定时 · 本集播完后停止",SleepTimerPolicy.menuLabel(SleepTimerPolicy.Mode.END_OF_EPISODE,0,1000));
        assertEquals("睡眠定时 · 剩余 2 分钟",SleepTimerPolicy.menuLabel(SleepTimerPolicy.Mode.MIN_15,121_000,60_000));
        assertEquals("睡眠定时 · 即将停止",SleepTimerPolicy.menuLabel(SleepTimerPolicy.Mode.MIN_15,50_000,60_000));
    }

    @Test public void bookmarksSortMergeNearbyAndRespectCapacity(){
        List<PlaybackBookmarks.Bookmark> list=Collections.emptyList();
        list=PlaybackBookmarks.insert(list,90_000,300_000,"后段");
        assertNotNull(list);
        list=PlaybackBookmarks.insert(list,30_000,300_000,"前段");
        assertNotNull(list);
        assertEquals(2,list.size());
        assertEquals(30_000,list.get(0).positionMs);
        assertEquals(90_000,list.get(1).positionMs);

        // Nearby bookmark within 3 seconds updates in place rather than duplicating.
        list=PlaybackBookmarks.insert(list,31_500,300_000,"更新前段");
        assertNotNull(list);
        assertEquals(2,list.size());
        assertEquals(31_500,list.get(0).positionMs);
        assertEquals("更新前段",list.get(0).label);

        // Negative positions are rejected; overflow clamps to duration.
        assertNull(PlaybackBookmarks.insert(list,-1,300_000,"无效"));
        list=PlaybackBookmarks.insert(list,500_000,300_000,"末尾");
        assertNotNull(list);
        assertEquals(300_000,list.get(2).positionMs);

        // Capacity cap enforced at MAX_BOOKMARKS.
        List<PlaybackBookmarks.Bookmark> full=Collections.emptyList();
        for(int i=0;i<PlaybackBookmarks.MAX_BOOKMARKS;i++){
            full=PlaybackBookmarks.insert(full,i*10_000L,500_000L,"书签 "+i);
            assertNotNull(full);
        }
        assertNull(PlaybackBookmarks.insert(full,400_000L,500_000L,"超出上限"));
    }
}
