package io.mycinema.tv;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

import static io.mycinema.tv.PlaybackTracks.Preference;
import static io.mycinema.tv.PlaybackTracks.Track;
import static org.junit.Assert.*;

public class PlaybackTracksTest {
    @Test public void languageMatchesDifferentEngineTagsWithoutGuessingChineseScript() {
        Track english = new Track(6, "eng", "", "");
        Track chinese = new Track(8, "zho", "", "");
        Track traditional = new Track(9, "zh_TW", "", "");
        assertSame(english, PlaybackTracks.choose(Collections.singletonList(Preference.language("en")),
            Arrays.asList(chinese, english), false, -1, ""));
        assertNull(PlaybackTracks.choose(Collections.singletonList(Preference.language("zh-hans")),
            Arrays.asList(chinese, traditional), false, -1, ""));
        assertSame(chinese, PlaybackTracks.choose(Collections.singletonList(Preference.language("zh")),
            Arrays.asList(traditional, chinese), false, -1, ""));
    }

    @Test public void rememberedTrackUsesMetadataAndFallsBackWhenMissingOrAmbiguous() {
        Preference remembered = Preference.remember(new Track(2, "eng", "Commentary", ""));
        Track priorId = new Track(2, "en", "Main mix", "");
        Track newId = new Track(9, "en", "Commentary", "");
        Preference global = Preference.language("en");
        assertSame(newId, PlaybackTracks.choose(Arrays.asList(Preference.decode(remembered.encode()), global),
            Arrays.asList(priorId, newId), false, -1, ""));
        assertSame(priorId, PlaybackTracks.choose(Arrays.asList(remembered, global),
            Collections.singletonList(priorId), false, -1, ""));
        assertSame(priorId, PlaybackTracks.choose(Arrays.asList(remembered, global),
            Arrays.asList(priorId, newId, new Track(11, "eng", "Commentary", "")), false, -1, ""));
        assertNull(Preference.remember(new Track(3, null, "Track #3", "")));
        assertNull(Preference.decode("{\"kind\":\"SIDECAR\"}"));
    }

    @Test public void sidecarLookupRetainsPriorityAndSlotsDoNotShareTracks() {
        Track sidecar = Track.sidecar("chs", "episode.chs.srt", "quark:subtitle-6");
        Track primary = new Track(1, "en", "", "");
        Track alternative = new Track(2, "en-gb", "", "");
        Preference remembered = Preference.remember(sidecar);
        Preference fallback = Preference.language("en");
        assertSame(PlaybackTracks.READ_SIDECARS, PlaybackTracks.choose(Arrays.asList(remembered, fallback),
            Arrays.asList(primary, alternative), true, 1, ""));
        assertSame(sidecar, PlaybackTracks.choose(Arrays.asList(remembered, fallback),
            Arrays.asList(primary, alternative, sidecar), false, 1, ""));
        assertSame(alternative, PlaybackTracks.choose(Arrays.asList(remembered, fallback),
            Arrays.asList(primary, alternative, sidecar), false, 1, sidecar.fileKey));
        assertSame(PlaybackTracks.OFF, PlaybackTracks.choose(Arrays.asList(Preference.OFF, fallback),
            Collections.singletonList(primary), true, -1, ""));
    }
}
