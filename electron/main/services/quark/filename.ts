import type { QuarkNameHint } from '../../../../src/shared/quark';

const extension = /\.(mkv|mp4|avi|mov|m4v|ts|m2ts|webm|wmv|flv|iso)$/i;
export const isVideoName = (name: string) => extension.test(name);
const genericFolder = /^(?:season[ ._-]*\d+|s\d+|第[零一二三四五六七八九十两\d]+季|夸克网盘|影视|剧集|电影|电视剧|series|movies?|tv|videos?|4k|1080p|2160p)$/i;
const chineseDigits: Record<string, number> = { 零: 0, 一: 1, 二: 2, 两: 2, 三: 3, 四: 4, 五: 5, 六: 6, 七: 7, 八: 8, 九: 9 };
function episodeNumber(text: string): number | null {
  if (/^\d+$/.test(text)) return Number(text);
  if (text.includes('十')) {
    const [tens, units] = text.split('十');
    const value = (tens ? chineseDigits[tens] : 1) * 10 + (units ? chineseDigits[units] : 0);
    return Number.isFinite(value) ? value : null;
  }
  return chineseDigits[text] ?? null;
}

const normal = (value: string) => value.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}]/gu, '');
const seasonFolderPattern = /^(?:season[ ._-]*|s)(\d{1,2})$/i;
const chineseSeasonFolderPattern = /^第([一二三四五六七八九十两\d]{1,3})季$/;

function inferParent(name: string, memo?: Map<string, QuarkNameHint>): QuarkNameHint {
  if (!memo) return inferVideoName(name);
  let cached = memo.get(name);
  if (!cached) {
    cached = inferVideoName(name);
    memo.set(name, cached);
  }
  return cached;
}

/** Conservative extraction for display; never asserts that a TMDB match exists. */
export function inferVideoName(filename: string, parents: string[] = [], memo?: Map<string, QuarkNameHint>): QuarkNameHint {
  let text = filename.replace(extension, '').replace(/_/g, ' ').trim();
  let season: number | null = null;
  let episode: number | null = null;
  let inheritedYear: number | null = null;
  // Bare episode numbers only inherit a title when the directory establishes TV context.
  const numberOnly = /^(?:\[[^\]]+\][ .-]*)?(?:EP?\s*)?(\d{1,3})(?=$|[ .-]+(?:2160p|1080p|720p|4k|web[ .-]?dl|webrip|blu[ .-]?ray|x26[45]|h[ .]?26[45]|hevc|av1)\b)/i.exec(text);
  if (numberOnly && parents.some(part => !genericFolder.test(part))) {
    if (parents.some(part => /^(?:电视剧|tv|series|season[ ._-]*\d+|s\d+|第[一二三四五六七八九十两\d]+季)$/i.test(part))) episode = Number(numberOnly[1]);
    text = '';
  }
  const serial = /(?:^|[ .-])S(\d{1,2})(?:[ .-]*E(\d{1,3}))?(?=$|[ .-])/i.exec(text) ??
    /(?:^|[ .-])(\d{1,2})x(\d{1,3})(?=$|[ .-])/i.exec(text) ??
    /第([一二三四五六七八九十两\d]{1,3})季(?:[ .-]*第([一二三四五六七八九十两\d]{1,3})集)?/.exec(text);
  if (serial) {
    season = episodeNumber(serial[1]);
    episode = serial[2] ? episodeNumber(serial[2]) : null;
    text = text.slice(0, serial.index).trim();
  } else {
    const standaloneEpisode = /(?:^|[ .-])(?:EP|E)(\d{1,3})(?:$|[ .-])/i.exec(text) ??
      /第([一二三四五六七八九十两\d]{1,3})集/.exec(text);
    if (standaloneEpisode) { episode = episodeNumber(standaloneEpisode[1]); text = text.slice(0, standaloneEpisode.index).trim(); }
  }
  if (!text || genericFolder.test(text)) {
    const seasonFolder = parents.map((part) => seasonFolderPattern.exec(part) ?? chineseSeasonFolderPattern.exec(part)).findLast(Boolean);
    if (season == null && seasonFolder) season = episodeNumber(seasonFolder[1]);
    const parent = parents.findLast((part) => !genericFolder.test(part));
    if (parent) {
      const hint = inferParent(parent, memo);
      text = hint.title;
      inheritedYear = hint.year;
      season ??= hint.season;
    } else text = '';
  }
  // Taking the last year avoids misreading titles such as 2001 / 1917.
  const years = [...text.matchAll(/(?:^|[^\d])((?:19|20)\d{2})(?=$|[^\d])/g)];
  const yearMatch = years.at(-1);
  let year: number | null = inheritedYear;
  if (yearMatch) {
    const index = yearMatch.index! + yearMatch[0].indexOf(yearMatch[1]);
    if (text.slice(0, index).replace(/[\s.([\]-]/g, '').length > 0) {
      year = Number(yearMatch[1]);
      text = text.slice(0, index);
    }
  }
  text = text.replace(/(?:^|[ .\[(\-])(?:2160p|1080p|720p|4k|uhd|bluray|blu-ray|bdrip|web-dl|webrip|hdtv|x26[45]|h[ .]?26[45]|hevc|avc|av1|vp9|vc-1|mpeg-?2|remux|dts|aac|ddp|e-?ac-?3|truehd|atmos|hdr10\+?|hdr|dovi|dolby[ .-]?vision|hlg|dv|\d+(?:bit|fps|mbps|kbps)|国语|粤语|国英双语|国粤双语|中英双字|中英字幕|chs|cht)(?:\b|$|[ .\[\]\-]).*$/i, '');
  const title = text.replace(/\[[^\]]*\]/g, ' ').replace(/[.]/g, ' ').replace(/^[\s([\]-]+|[\s)\]\-]+$/g, '').replace(/\s+/g, ' ').trim();
  if (parents.length && (year === null || season === null)) {
    let parentHint: QuarkNameHint | undefined;
    const normalizedTitle = normal(title);
    if (year === null || season === null) {
      for (let i = parents.length - 1; i >= 0; i--) {
        const hint = inferParent(parents[i], memo);
        if (normal(hint.title) === normalizedTitle) {
          parentHint = hint;
          break;
        }
      }
    }
    year ??= parentHint?.year ?? null;
    if (season === null) {
      const seasonFolder = parents.map(part => seasonFolderPattern.exec(part) ?? chineseSeasonFolderPattern.exec(part)).findLast(Boolean);
      season = seasonFolder ? episodeNumber(seasonFolder[1]) : parentHint?.season ?? null;
    }
  }
  return { title: title || filename.replace(extension, ''), year, season, episode };
}
