package io.mycinema.tv;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static io.mycinema.tv.PlaybackTracks.Preference;
import static io.mycinema.tv.PlaybackTracks.Slot;
import static io.mycinema.tv.PlaybackTracks.Track;

/** Separate device-local settings keep playback choices out of collection and progress storage. */
final class PlaybackTrackPreferences {
    static final String STORE = "tv-playback-tracks";
    private final SharedPreferences settings;
    private final String series, episode;
    private final PlaybackController.SubtitleMessage notice;
    private final EnumSet<Slot> missing = EnumSet.noneOf(Slot.class);

    PlaybackTrackPreferences(Context context, String series, String episode, PlaybackController.SubtitleMessage notice) {
        settings = context.getSharedPreferences(STORE, Context.MODE_PRIVATE);
        this.series = series;
        this.episode = episode;
        this.notice = notice;
    }

    boolean hasSeries() { return !series.isEmpty(); }

    private static String key(String scope, Slot slot) { return scope + "/" + slot.name(); }

    private Preference read(String scope, Slot slot) {
        return Preference.decode(settings.getString(key(scope, slot), null));
    }

    private void write(String scope, Slot slot, Preference preference) {
        SharedPreferences.Editor change = settings.edit();
        if (preference == null) change.remove(key(scope, slot));
        else change.putString(key(scope, slot), preference.encode());
        change.apply();
    }

    Preference configured(boolean perSeries, Slot slot) {
        return read(perSeries ? "series/" + series : "global", slot);
    }

    void configure(boolean perSeries, Slot slot, Preference preference) {
        write(perSeries ? "series/" + series : "global", slot, preference);
        write("episode/" + episode, slot, null);
    }

    void remember(Slot slot, Track track) {
        write("episode/" + episode, slot, Preference.remember(track));
    }

    List<Preference> choices(Slot slot) {
        List<Preference> list = new ArrayList<>(3);
        Preference current = read("episode/" + episode, slot);
        Preference forSeries = hasSeries() ? configured(true, slot) : null;
        Preference global = configured(false, slot);
        if (current != null) list.add(current);
        if (forSeries != null) list.add(forSeries);
        if (global != null) list.add(global);
        return list;
    }

    boolean wantsSecondary() {
        List<Preference> choices = choices(Slot.SECONDARY);
        return !choices.isEmpty() && choices.get(0).kind != Preference.Kind.OFF;
    }

    void showFallback(Slot slot) {
        if (missing.add(slot)) notice.show("当前片源缺少偏好的" + slot.label + "，已保留可用选项。");
    }

    void reportChoice(Slot slot, List<Preference> choices, Track selected) {
        if (choices.isEmpty()) return;
        Preference first = choices.get(0);
        if (selected == null || (selected == PlaybackTracks.OFF ? first.kind != Preference.Kind.OFF : first.score(selected) == 0)) {
            showFallback(slot);
        }
    }
}
