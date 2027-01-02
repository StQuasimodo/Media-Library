package io.mycinema.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Derives trusted skip segments (recap, intro, credits) from explicitly labeled
 * embedded chapters on the current playback version's timeline.
 *
 * Manual user marks always take precedence over chapter-derived segments.
 */
final class TrustedSegments {
    private static final long MIN_SEGMENT_MS = 10_000;
    private static final long MAX_RECAP_MS = 5 * 60_000L;
    private static final long MAX_INTRO_MS = 5 * 60_000L;
    private static final long MAX_CREDITS_MS = 10 * 60_000L;

    private static final Pattern RECAP_PATTERN = Pattern.compile(
        "(?i)(?:^|[\\s\\-_:：·•|\\[\\(【（])(?:recap|previously(?:\\s+on)?|前情(?:提要|回顾)?|上集回顾)(?:$|[\\s\\-_:：·•|\\]\\)】）])");
    private static final Pattern INTRO_PATTERN = Pattern.compile(
        "(?i)(?:^|[\\s\\-_:：·•|\\[\\(【（])(?:opening(?:\\s+(?:theme|credits|sequence|title))?|intro(?:duction)?|op\\d*|title\\s+sequence|main\\s+titles?|片头(?:曲)?|主题曲)(?:$|[\\s\\-_:：·•|\\]\\)】）])");
    private static final Pattern CREDITS_PATTERN = Pattern.compile(
        "(?i)(?:^|[\\s\\-_:：·•|\\[\\(【（])(?:ending(?:\\s+(?:theme|credits|sequence))?|end\\s+credits?|credits|outro|ed\\d*|片尾(?:曲)?|演职员表?)(?:$|[\\s\\-_:：·•|\\]\\)】）])");

    private TrustedSegments() {}

    static PlaybackSegments.Kind classifyTitle(String title) {
        if (title == null) return null;
        String clean = title.trim();
        if (clean.isEmpty()) return null;
        if (RECAP_PATTERN.matcher(clean).find()) return PlaybackSegments.Kind.RECAP;
        if (INTRO_PATTERN.matcher(clean).find()) return PlaybackSegments.Kind.INTRO;
        if (CREDITS_PATTERN.matcher(clean).find()) return PlaybackSegments.Kind.CREDITS;
        return null;
    }

    static EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> fromChapters(
            List<PlaybackChapter> chapters, long durationMs) {
        EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> result = new EnumMap<>(PlaybackSegments.Kind.class);
        if (chapters == null || chapters.isEmpty() || durationMs <= MIN_SEGMENT_MS) return result;
        List<PlaybackChapter> sorted = new ArrayList<>(chapters);
        Collections.sort(sorted, (a, b) -> Long.compare(a.start, b.start));
        for (int i = 0; i < sorted.size(); i++) {
            PlaybackChapter chapter = sorted.get(i);
            PlaybackSegments.Kind kind = classifyTitle(chapter.title);
            if (kind == null || result.containsKey(kind)) continue;
            long start = Math.max(0, chapter.start);
            long end = i + 1 < sorted.size() ? sorted.get(i + 1).start : durationMs;
            end = Math.min(end, durationMs);
            long length = end - start;
            if (length < MIN_SEGMENT_MS) continue;
            if (!withinExpectedWindow(kind, start, end, durationMs)) continue;
            PlaybackSegments.Range candidate = new PlaybackSegments.Range(start, end, durationMs);
            if (!overlaps(result, candidate)) {
                result.put(kind, candidate);
            }
        }
        return result;
    }

    private static boolean withinExpectedWindow(PlaybackSegments.Kind kind, long start, long end, long durationMs) {
        long length = end - start;
        switch (kind) {
            case RECAP:
                return start <= durationMs * 0.25 && length <= MAX_RECAP_MS && end <= durationMs * 0.45;
            case INTRO:
                return start <= durationMs * 0.35 && length <= MAX_INTRO_MS && end <= durationMs * 0.50;
            case CREDITS:
                return start >= durationMs * 0.65 && length <= MAX_CREDITS_MS;
            default:
                return false;
        }
    }

    private static boolean overlaps(EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> existing,
                                    PlaybackSegments.Range candidate) {
        for (PlaybackSegments.Range other : existing.values()) {
            if (candidate.start < other.end && other.start < candidate.end) return true;
        }
        return false;
    }

    /**
     * Resolves the effective skip range with strict priority:
     * manual user marks > embedded trusted chapters > desktop-precomputed segments.
     */
    static PlaybackSegments.Range resolve(
            PlaybackSegments.Range manual,
            EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> chapters,
            EnumMap<PlaybackSegments.Kind, PlaybackSegments.Range> precomputed,
            PlaybackSegments.Kind kind) {
        if (manual != null && manual.complete()) return manual;
        if (chapters != null) {
            PlaybackSegments.Range fromChapter = chapters.get(kind);
            if (fromChapter != null && fromChapter.complete()) return fromChapter;
        }
        if (precomputed != null) {
            PlaybackSegments.Range fromPrecompute = precomputed.get(kind);
            if (fromPrecompute != null && fromPrecompute.complete()) return fromPrecompute;
        }
        return null;
    }

    static String normalizeCodecLabel(String title) {
        return title == null ? "" : title.trim().toLowerCase(Locale.ROOT);
    }
}
