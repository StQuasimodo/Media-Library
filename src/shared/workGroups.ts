import { identifySeries } from './series';
import { parseTmdbIdentity } from './tmdbIdentity';
import type { CollectionEntry } from './types';

export interface WorkGroup {
  key: string;
  title: string;
  representative: CollectionEntry;
  episodes: CollectionEntry[];
}

/** A TV work groups its seasons. Film sequels and cross-media universes remain separate. */
export function workGroups(entries: CollectionEntry[]): WorkGroup[] {
  const identities = identifySeries(entries);
  const groups = new Map<string, WorkGroup>();
  for (const entry of entries) {
    const film = entry.film;
    const tmdb = film.metadataSource === 'tmdb' && film.externalId && film.mediaType === 'tv'
      ? parseTmdbIdentity(film.externalId, 'tv') : null;
    const identity = film.mediaType === 'tv' ? identities.get(entry.id) : undefined;
    const key = tmdb ? `tmdb:tv:${tmdb.id}` : identity?.key ?? `entry:${entry.id}`;
    const group = groups.get(key);
    if (group) group.episodes.push(entry);
    else groups.set(key, { key, title: identity?.title ?? film.title, representative: entry, episodes: [entry] });
  }
  for (const group of groups.values()) {
    group.episodes.sort((a,b) => {
      const aa = identities.get(a.id)?.order ?? Number.MAX_SAFE_INTEGER;
      const bb = identities.get(b.id)?.order ?? Number.MAX_SAFE_INTEGER;
      return aa - bb || a.film.title.localeCompare(b.film.title, 'zh-CN', { numeric:true });
    });
    if (group.episodes.length === 1) continue;
    group.representative = group.episodes.find(entry =>
      (identities.get(entry.id)?.order ?? -1) < 0 && entry.film.posterPath)
      ?? group.episodes.find(entry => (identities.get(entry.id)?.order ?? 0) > 0 && entry.film.posterPath)
      ?? group.episodes.find(entry => entry.film.posterPath)
      ?? group.episodes[0];
  }
  return [...groups.values()];
}
