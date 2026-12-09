import { createHash } from 'node:crypto';
import type { MetadataSearchResult } from '../../../../src/shared/types';
import type { QuarkMatchCandidate, QuarkMatchQuery } from '../../../../src/shared/quarkSync';

export const normalTitle = (value: string) => value.normalize('NFKC').toLocaleLowerCase().replace(/[^\p{L}\p{N}]/gu, '');
export function groupIdentity(query: QuarkMatchQuery, season: number | null = null) {
  // Keep non-season group IDs stable so existing movie and non-episodic links survive.
  const identity = [normalTitle(query.title),query.year,query.mediaType];
  if (season !== null) identity.push(season);
  return createHash('sha256').update(JSON.stringify(identity)).digest('hex');
}
function bigramDice(a: string, b: string): number {
  if (!a || !b) return 0;
  if (a === b) return 1;
  if (a.length < 2 || b.length < 2) return 0;
  const counts = new Map<string, number>();
  for (let i = 0; i < a.length - 1; i++) {
    const gram = a.slice(i, i + 2);
    counts.set(gram, (counts.get(gram) ?? 0) + 1);
  }
  let shared = 0;
  for (let i = 0; i < b.length - 1; i++) {
    const gram = b.slice(i, i + 2);
    const remaining = counts.get(gram) ?? 0;
    if (remaining > 0) {
      shared++;
      counts.set(gram, remaining - 1);
    }
  }
  return (2 * shared) / (a.length - 1 + (b.length - 1));
}

function titleScore(queryNorm: string, candidateNorm: string): number {
  if (!queryNorm || !candidateNorm) return 0;
  if (queryNorm === candidateNorm) return 100;
  if (candidateNorm.startsWith(queryNorm) || queryNorm.startsWith(candidateNorm)) return 55;
  if (candidateNorm.includes(queryNorm) || queryNorm.includes(candidateNorm)) return 40;
  return Math.round(bigramDice(queryNorm, candidateNorm) * 35);
}

export function rankMatches(results: MetadataSearchResult[], query: QuarkMatchQuery): QuarkMatchCandidate[] {
  const seen = new Set<string>();
  const queryNorm = normalTitle(query.title);
  const ranked = results.filter(result => {
    const identity = `${result.mediaType}:${result.externalId}`;
    if (seen.has(identity) || (query.mediaType !== 'all' && query.mediaType !== result.mediaType)) return false;
    seen.add(identity); return true;
  }).map(result => {
    const mainNorm = normalTitle(result.title);
    const origNorm = result.originalTitle ? normalTitle(result.originalTitle) : '';
    const exact = queryNorm === mainNorm || Boolean(origNorm && queryNorm === origNorm);
    const bestTitle = exact ? 100 : Math.max(titleScore(queryNorm, mainNorm), origNorm ? titleScore(queryNorm, origNorm) : 0);
    const exactYear = query.year !== null && query.year === result.year;
    const nearYear = !exactYear && query.year !== null && result.year !== null && Math.abs(query.year - result.year) === 1;
    const popularityTie = Math.min(Math.max(result.popularity ?? 0, 0), 500) / 1000;
    const score = bestTitle + (exactYear ? 25 : nearYear ? 12 : 0) + popularityTie;
    return { result, high: exact && exactYear, score };
  }).sort((a, b) => b.score - a.score);
  const unique = ranked.filter(result => result.high).length === 1;
  return ranked.slice(0, 20).map(({ result, high }) => ({ ...result, confidence: high && unique ? 'high' : 'review' }));
}
