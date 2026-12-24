package io.mycinema.tv;

import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/** Match track metadata across files and engines without persisting decoder track IDs. */
final class PlaybackTracks {
    enum Slot {
        AUDIO("音轨"), PRIMARY("主字幕"), SECONDARY("副字幕");

        final String label;

        Slot(String label) { this.label = label; }
    }

    static final class Track {
        final int id;
        final String language, title, fileKey;

        Track(int id, String language, String title, String fileKey) {
            this.id = id;
            this.language = normalizeLanguage(language);
            this.title = title == null ? "" : title.trim();
            this.fileKey = fileKey;
        }

        static Track sidecar(String language, String name, String key) {
            return new Track(0, language, name, key);
        }
    }

    static final class Preference {
        enum Kind { OFF, LANGUAGE, EMBEDDED, SIDECAR }

        static final Preference OFF = new Preference(Kind.OFF, "", "");
        final Kind kind;
        final String language, identity;

        private Preference(Kind kind, String language, String identity) {
            this.kind = kind;
            this.language = language;
            this.identity = identity;
        }

        static Preference language(String language) {
            return new Preference(Kind.LANGUAGE, normalizeLanguage(language), "");
        }

        static Preference remember(Track track) {
            if (track.id == -1) return OFF;
            if (!track.fileKey.isEmpty()) return new Preference(Kind.SIDECAR, "", track.fileKey);
            String title = track.title;
            if (title.matches("(?i)(?:track|audio|subtitle|轨道|音轨|字幕)\\s*#?\\s*\\d+(?:\\s*[-·].*)?")) title = "";
            return track.language.isEmpty() && title.isEmpty() ? null
                : new Preference(Kind.EMBEDDED, track.language, title);
        }

        String encode() {
            JSONObject value = new JSONObject();
            Json.put(value, "kind", kind.name());
            Json.put(value, "language", language);
            Json.put(value, "identity", identity);
            return value.toString();
        }

        static Preference decode(String value) {
            if (value == null) return null;
            try {
                JSONObject object = Json.object(value);
                Kind kind = Kind.valueOf(Json.text(object, "kind"));
                String language = normalizeLanguage(Json.text(object, "language"));
                String identity = Json.text(object, "identity");
                if (kind == Kind.LANGUAGE && language.isEmpty() || kind == Kind.SIDECAR && identity.isEmpty()
                        || kind == Kind.EMBEDDED && language.isEmpty() && identity.isEmpty()) return null;
                return new Preference(kind, language, identity);
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }

        int score(Track track) {
            switch (kind) {
                case SIDECAR: return identity.equals(track.fileKey) ? 2 : 0;
                case EMBEDDED:
                    if (!track.fileKey.isEmpty() || !identity.isEmpty() && !identity.equalsIgnoreCase(track.title)) return 0;
                    return language.isEmpty() ? 2 : languageScore(track.language, language);
                case LANGUAGE: return languageScore(track.language, language);
                default: return 0;
            }
        }
    }

    static final Track OFF = new Track(-1, "", "", "");
    static final Track READ_SIDECARS = new Track(-2, "", "", "");

    static Track choose(List<Preference> preferences, List<Track> tracks, boolean canReadSidecars,
                        int excludedId, String excludedFile) {
        for (Preference preference : preferences) {
            if (preference.kind == Preference.Kind.OFF) return OFF;
            Track selected = null;
            int best = 0;
            boolean ambiguous = false;
            for (Track track : tracks) {
                if (track.id == -1 || track.id == excludedId
                        || !excludedFile.isEmpty() && excludedFile.equals(track.fileKey)) continue;
                int score = preference.score(track);
                if (score > best) {
                    selected = track;
                    best = score;
                    ambiguous = false;
                } else if (score > 0 && score == best && preference.kind == Preference.Kind.EMBEDDED) {
                    ambiguous = true;
                }
            }
            if (selected != null && !ambiguous) return selected;
            if (canReadSidecars && (preference.kind == Preference.Kind.SIDECAR || preference.kind == Preference.Kind.LANGUAGE))
                return READ_SIDECARS;
        }
        return null;
    }

    private static int languageScore(String actual, String preferred) {
        if (actual.isEmpty() || preferred.isEmpty()) return 0;
        if (actual.equals(preferred)) return 2;
        return actual.startsWith(preferred + "-") ? 1 : 0;
    }

    private static String normalizeLanguage(String raw) {
        if (raw == null) return "";
        String tag = raw.trim().replace('_', '-').toLowerCase(Locale.ROOT);
        switch (tag) {
            case "zh-cn": case "zh-sg": case "zh-hans": case "chs": case "sc": case "简体": case "简中": return "zh-hans";
            case "zh-tw": case "zh-hk": case "zh-mo": case "zh-hant": case "cht": case "tc": case "繁体": case "繁中": return "zh-hant";
            case "中文": return "zh";
            case "英文": return "en";
            case "und": case "": return "";
            default: return tag.matches("[a-z]{2,3}(?:-[a-z0-9]{2,8})*") ? canonical(tag) : "";
        }
    }

    private static String canonical(String tag) {
        int split = tag.indexOf('-');
        String base = split < 0 ? tag : tag.substring(0, split);
        if ("und".equals(base)) return "";
        if (base.length() == 2) return tag;
        if ("chi".equals(base) || "zho".equals(base)) return "zh" + (split < 0 ? "" : tag.substring(split));
        for (String language : Locale.getISOLanguages()) {
            try {
                if (new Locale(language).getISO3Language().equals(base))
                    return language + (split < 0 ? "" : tag.substring(split));
            } catch (java.util.MissingResourceException ignored) { }
        }
        return tag;
    }
}
