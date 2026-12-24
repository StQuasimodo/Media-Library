import { createHash } from 'node:crypto';
import type { MetadataSearchResult } from '../../../../src/shared/types';
import type { QuarkMatchCandidate, QuarkMatchMode, QuarkMatchQuery } from '../../../../src/shared/quarkSync';
import policy from '../../../../src/shared/data/quark-match-policy.json';

export const normalTitle = (value: string) => value.normalize('NFKC').toLocaleLowerCase().replace(/[^\p{L}\p{N}]/gu, '');
export function groupIdentity(query: QuarkMatchQuery, season: number | null = null) {
  // Keep non-season group IDs stable so existing movie and non-episodic links survive.
  const identity = [normalTitle(query.title),query.year,query.mediaType];
  if (season !== null) identity.push(season);
  return createHash('sha256').update(JSON.stringify(identity)).digest('hex');
}
export interface MatchEvidence {
  season?: number | null;
  episode?: number | null;
  directoryTitle?: string | null;
  mode?: QuarkMatchMode;
}

function bigrams(value: string): Set<string> {
  const chars = Array.from(value);
  return new Set(chars.slice(1).map((char, index) => chars[index] + char));
}

export function rankMatches(results: MetadataSearchResult[], query: QuarkMatchQuery, evidence: MatchEvidence = {}): QuarkMatchCandidate[] {
  const seen = new Set<string>();
  const title = normalTitle(query.title);
  const folder = normalTitle(evidence.directoryTitle ?? '');
  const tokens = bigrams(title);
  const mode = evidence.mode ?? 'smart';
  const ranked = results.flatMap(result => {
    const identity = `${result.mediaType}:${result.externalId}`;
    if (seen.has(identity) || (query.mediaType !== 'all' && query.mediaType !== result.mediaType)) return [];
    seen.add(identity);
    const main = [result.title, result.originalTitle ?? ''].map(normalTitle);
    const aliases = (result.aliases ?? []).map(normalTitle).filter(Boolean);
    const names = [...main, ...aliases].filter(Boolean);
    const primary = title.length >= 2 && main.includes(title);
    const alias = !primary && title.length >= 2 && aliases.includes(title);
    const exact = primary || alias;
    const year = query.year != null && query.year === result.year;
    const season = result.mediaType === 'tv' && evidence.season != null;
    const wrongYear = query.year != null && result.year != null && !year && !season;
    const nearYear = wrongYear && Math.abs(query.year! - result.year!) === 1;
    const directory = folder.length >= 2 && names.includes(folder);
    const type = query.mediaType !== 'all';
    const fuzzy = exact ? 0 : Math.max(0, ...names.map(name => {
      const other = bigrams(name);
      const common = [...tokens].filter(token => other.has(token)).length;
      return common ? Math.round(96 * common / (tokens.size + other.size)) : 0;
    }));
    const score = (primary ? 76 : alias ? 72 : fuzzy) + (year ? 22 : nearYear ? -8 : wrongYear ? -32 : 0)
      + Number(type) * 8 + Number(season) * 14 + Number(directory) * 10;
    const strong = exact && !wrongYear && !(result.mediaType === 'tv' && evidence.episode != null && !season)
      && !(/^[a-z0-9]{1,2}$/.test(title) && !year)
      && (mode !== 'cautious' || year || directory && type);
    const reasons = [primary ? '片名或原名一致' : alias ? '别名一致' : '片名待核对'];
    if (year) reasons.push('年份一致');
    if (wrongYear) reasons.push('年份冲突');
    if (directory) reasons.push('目录一致');
    if (type) reasons.push('类型一致');
    if (season) reasons.push('有明确季号');
    else if (result.mediaType === 'tv' && evidence.episode != null) reasons.push('季号不明');
    return [{ result, strong, score, reason: reasons.join(' · ') }];
  }).sort((a,b) => b.score - a.score);
  const { score: threshold, margin } = policy[mode];
  return ranked.slice(0,20).map(({result,strong,score,reason}, index) => {
    const gap = ranked[1] ? score - ranked[1].score : Infinity;
    const high = index === 0 && strong && score >= threshold && gap >= margin;
    return { ...result, score, confidence: high ? 'high' : 'review',
      reason: index === 0 && gap < margin ? `${reason} · 候选分差小` : reason };
  });
}
