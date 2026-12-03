package io.mycinema.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

/** A work groups collected TV seasons. Franchise folders also contain films. */
final class WorkGroup {
    final String key;
    final List<Library.Item> seasons = new ArrayList<>();
    String title;
    Library.Item cover;

    private WorkGroup(String key) { this.key = key; }

    static String key(Library.Item item) {
        if ("tv".equals(Json.text(item.film, "mediaType"))) {
            String external = Json.text(item.film, "externalId");
            if (external.matches("[0-9]+(?::season:[0-9]+)?")) return "tmdb:tv:" + external.split(":", 2)[0];
            String series = item.seriesKey();
            if (!series.isEmpty() && !series.startsWith("work:")) return series;
        }
        return "film:" + item.id();
    }

    static List<WorkGroup> of(List<Library.Item> items) {
        LinkedHashMap<String, WorkGroup> works = new LinkedHashMap<>();
        for (Library.Item item : items) {
            String key = key(item);
            WorkGroup work = works.get(key);
            if (work == null) works.put(key, work = new WorkGroup(key));
            work.seasons.add(item);
        }
        for (WorkGroup work : works.values()) {
            Collections.sort(work.seasons, (a, b) -> Integer.compare(a.order(), b.order()));
            work.cover = work.seasons.get(0);
            for (Library.Item item : work.seasons) {
                if (!Json.text(item.film, "posterPath").isEmpty()) {
                    if (Json.text(work.cover.film, "posterPath").isEmpty()) work.cover = item;
                    if (item.order() != 0) { work.cover = item; break; }
                }
            }
            String series = work.cover.seriesTitle();
            work.title = work.seasons.size() > 1 && !series.isEmpty() ? FolderTitle.label(series) : work.cover.title();
        }
        return new ArrayList<>(works.values());
    }
}
