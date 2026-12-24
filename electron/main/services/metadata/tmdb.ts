import type {
  MediaType,
  MetadataCandidate,
  MetadataLanguage,
  MetadataSearchOptions,
  MetadataSearchResult,
  MetadataSeasonList,
  FilmSeries,
  FilmPresentation,
} from '../../../../src/shared/types';
import { AppError } from '../../errors';
import { parseTmdbIdentity } from '../../../../src/shared/tmdbIdentity';
import type { Logger } from '../logger';
import { selectBackdrop, selectSeriesBackdrop, selectPoster, selectLogo, type TmdbImages } from './artwork';
import type {RelationshipHints} from '../../../../src/shared/relatedTv';

const POSTER_BASE = 'https://image.tmdb.org/t/p/w500';
const BACKDROP_BASE = 'https://image.tmdb.org/t/p/w1280';

/**
 * TMDB answers on both hostnames; some networks resolve one of them to a black
 * hole, so the next host is tried when a connection fails outright.
 */
const DEFAULT_HOSTS = ['https://api.tmdb.org/3', 'https://api.themoviedb.org/3'];

export interface TmdbConfig {
  apiKey: string;
  language: MetadataLanguage;
}

export interface TmdbProviderOptions {
  getConfig: () => TmdbConfig | null;
  fetchImpl?: typeof fetch;
  logger?: Logger;
  timeoutMs?: number;
  hosts?: string[];
}

interface RawSearchItem {
  id?: number;
  media_type?: string;
  title?: string;
  name?: string;
  original_title?: string;
  original_name?: string;
  release_date?: string;
  first_air_date?: string;
  overview?: string;
  poster_path?: string | null;
  popularity?: number;
}

interface RawSearchResponse {
  page?: number;
  results?: RawSearchItem[];
  total_results?: number;
  status_code?: number;
  status_message?: string;
}

interface RawRelationships {created_by?:Array<{id:number}>;credits?:{cast?:Array<{id:number;order?:number}>;crew?:Array<{id:number;job?:string}>};keywords?:{keywords?:Array<{name:string}>;results?:Array<{name:string}>}}
function decodeRelationshipHints(raw:RawRelationships):RelationshipHints|undefined{
  if(!Array.isArray(raw.credits?.cast))return undefined;
  const ids=(rows:Array<{id:number}>|undefined)=>[...new Set((rows??[]).map(row=>row?.id).filter(id=>Number.isSafeInteger(id)&&id>0))];
  const creators=Array.isArray(raw.created_by)?raw.created_by:[],crew=Array.isArray(raw.credits?.crew)?raw.credits.crew:[],tags=raw.keywords?.keywords??raw.keywords?.results??[];
  return {cast:ids(raw.credits.cast.slice(0,20)),creators:ids([...creators,...crew.filter(row=>row&&['Creator','Writer','Screenplay','Story','Director'].includes(row.job??''))]),keywords:(Array.isArray(tags)?tags:[]).map(row=>row?.name).filter(name=>typeof name==='string')};
}
interface RawDetail extends RawRelationships {
  belongs_to_collection?: { id?: number; name?: string } | null;
  seasons?: Array<{ season_number?: number; name?: string; air_date?: string; episode_count?: number; overview?: string; poster_path?: string | null }>;
  id?: number;
  title?: string;
  name?: string;
  original_title?: string;
  original_name?: string;
  release_date?: string;
  first_air_date?: string;
  overview?: string;
  tagline?: string;
  poster_path?: string | null;
  backdrop_path?: string | null;
  runtime?: number | null;
  episode_run_time?: number[];
  genres?: Array<{ id?: number; name?: string }>;
  original_language?: string;
  popularity?: number;
  status_code?: number;
  status_message?: string;
}

function parseYear(date: string | undefined): number | null {
  if (!date) return null;
  const match = /^(\d{4})/.exec(date);
  if (!match) return null;
  const year = Number.parseInt(match[1], 10);
  return Number.isFinite(year) ? year : null;
}

function posterUrl(path: string | null | undefined): string | null {
  return path ? `${POSTER_BASE}${path}` : null;
}

function backdropUrl(path: string | null | undefined): string | null {
  return path ? `${BACKDROP_BASE}${path}` : null;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null;
}

export class TmdbProvider {
  private galleries = new Map<string, { expires: number; value: Promise<TmdbImages | null> }>();
  private galleryRetryAt = 0;
  private galleryFailures = 0;
  private relationshipCache=new Map<string,Promise<RelationshipHints>>();
  clearRelationshipHints(){this.relationshipCache.clear();}
  private touchLru<K, V>(map: Map<K, V>, key: K, value: V, limit = 128) {
    map.delete(key);
    if (map.size >= limit) map.delete(map.keys().next().value!);
    map.set(key, value);
  }
  async relationshipHints(id:string,type:MediaType):Promise<RelationshipHints>{
    if(!/^\d+$/.test(id))throw new AppError('VALIDATION','关联资料标识无效。');const config=this.requireConfig(),key=`${config.apiKey}:${type}:${id}`;
    let pending=this.relationshipCache.get(key);
    if(pending){this.touchLru(this.relationshipCache,key,pending);return pending;}
    pending=this.request<RawRelationships>(`/${type}/${id}`,config,{append_to_response:'credits,keywords',language:'en-US'}).then(raw=>{
      const hints=decodeRelationshipHints(raw);if(!hints)throw new AppError('BAD_RESPONSE','关联主创资料暂不可用，保留已有归类。');return hints;
    }).catch(error=>{if(this.relationshipCache.get(key)===pending)this.relationshipCache.delete(key);throw error;});
    this.touchLru(this.relationshipCache,key,pending);return pending;
  }

  get presentationLanguage(): MetadataLanguage | null { return this.options.getConfig()?.language ?? null; }

  async presentation(externalId: string, mediaType: MediaType, full: boolean) {
    const identity = parseTmdbIdentity(externalId, mediaType);
    if (!identity) throw new AppError('VALIDATION','影视资料标识无效。');
    const config = this.requireConfig();
    const path = `/${mediaType}/${identity.id}`;
    const season = mediaType === 'tv' ? identity.season ?? 1 : null;
    type Person = { id?:number; name?:string; character?:string; job?:string; profile_path?:string };
    type Episode = { episode_number?:number; name?:string; overview?:string; runtime?:number };
    const [images, names, episodeData] = await Promise.all([
      this.images(path,config),
      full ? this.request<{ cast?:Person[]; crew?:Person[] }>(`${path}/credits`,config) : Promise.resolve(null),
      full && season !== null ? this.request<{ episodes?:Episode[] }>(`${path}/season/${season}`,config)
        .catch((error:unknown) => {
          if (error instanceof AppError && error.code === 'NOT_FOUND') return null;
          throw error;
        }) : Promise.resolve(null),
    ]);
    const logo = selectLogo(images?.logos);
    const crew = (Array.isArray(names?.crew) ? names.crew : []).filter(person=>person?.job === 'Director').slice(0,3);
    const cast = (Array.isArray(names?.cast) ? names.cast : []).slice(0,12);
    const credits = [...crew,...cast].flatMap(person => {
      if (!person || !person.name || typeof person.name!=='string' || !Number.isSafeInteger(person.id) || person.id!<=0) return [];
      const profileUrl = typeof person.profile_path==='string' && /^\/[A-Za-z0-9_.-]+\.(jpg|png|webp)$/.test(person.profile_path)
        ? `https://image.tmdb.org/t/p/w185${person.profile_path}` : null;
      return [{id:person.id!,name:person.name,role:person.job==='Director'?'导演':typeof person.character==='string'?person.character:'演员',profileUrl}];
    });
    const episodes:FilmPresentation['episodes'] = (Array.isArray(episodeData?.episodes) ? episodeData.episodes : []).slice(0,400).flatMap(episode => {
      const number = episode?.episode_number;
      return typeof number === 'number' && Number.isSafeInteger(number) && number >= 0
        ? [{number,title:typeof episode.name==='string'?episode.name:`第 ${number} 集`,overview:typeof episode.overview==='string'?episode.overview:null,runtime:typeof episode.runtime==='number'?episode.runtime:null}]
        : [];
    });
    return {logoUrl:logo ? `https://image.tmdb.org/t/p/w500${logo}` : null,logoResolved:images!==null,credits,episodes};
  }

  private async images(path: string, config: TmdbConfig): Promise<TmdbImages | null> {
    const key = `${config.apiKey}:${path}`;
    const cached = this.galleries.get(key);
    if (cached && cached.expires > Date.now()) {
      this.touchLru(this.galleries, key, cached);
      return cached.value;
    }
    if (cached) this.galleries.delete(key);
    if (Date.now() < this.galleryRetryAt) return null;
    const value = this.request<TmdbImages>(`${path}/images`, { ...config, language: 'en-US' },
      { include_image_language: 'zh,en,null' }).then(payload => {
        if (!Array.isArray(payload.posters) && !Array.isArray(payload.backdrops) && !Array.isArray(payload.logos)) throw new Error('Invalid image gallery');
        this.galleryFailures = 0;
        return payload;
      }).catch((error) => {
        if (this.galleries.get(key)?.value === value) this.galleries.delete(key);
        // Never let a single missing item (404) circuit-break galleries for other titles.
        const isNotFound = error instanceof AppError && error.code === 'NOT_FOUND';
        if (!isNotFound) {
          this.galleryFailures++;
          const rateLimited = error instanceof AppError && error.code === 'RATE_LIMITED';
          if (rateLimited || this.galleryFailures >= 2) {
            this.galleryRetryAt = Date.now() + 30_000;
          }
        }
        return null;
      });
    this.touchLru(this.galleries, key, { expires: Date.now() + 120_000, value });
    return value;
  }

  private async withPosters<T>(items: T[], path: (item: T) => string, assign: (item: T, url: string | null) => void, config: TmdbConfig): Promise<void> {
    let index = 0;
    const worker = async () => {
      while (index < items.length) {
        const item = items[index++];
        const gallery = await this.images(path(item), config);
        assign(item, posterUrl(selectPoster(gallery?.posters)));
      }
    };
    await Promise.all(Array.from({ length: Math.min(4, items.length) }, worker));
  }
  private readonly fetchImpl: typeof fetch;
  private readonly timeoutMs: number;
  private readonly hosts: string[];
  private preferredHost: string | null = null;
  private readonly logger?: Logger;

  constructor(private readonly options: TmdbProviderOptions) {
    this.fetchImpl = options.fetchImpl ?? fetch;
    this.timeoutMs = options.timeoutMs ?? 12_000;
    this.hosts = options.hosts ?? DEFAULT_HOSTS;
    this.logger = options.logger;
  }

  get configured(): boolean {
    const config = this.options.getConfig();
    return Boolean(config?.apiKey);
  }

  /** Validates the stored key with a cheap authenticated call. */
  async verifyKey(apiKey: string, language: MetadataLanguage = 'zh-CN'): Promise<void> {
    await this.request<RawSearchResponse>('/configuration', { apiKey, language });
  }

  async search(options: MetadataSearchOptions): Promise<MetadataSearchResult[]> {
    const query = options.query.trim();
    if (!query) return [];

    const config = this.requireConfig();
    const wantsAll = options.mediaType === 'all';
    const path = wantsAll ? '/search/multi' : `/search/${options.mediaType}`;
    const params: Record<string, string> = {
      query,
      language: config.language,
      include_adult: 'false',
    };
    if (options.year) {
      if (options.mediaType === 'tv') params.first_air_date_year = String(options.year);
      else params.year = String(options.year);
    }

    const payload = await this.request<RawSearchResponse>(
      path,
      { apiKey: config.apiKey, language: config.language },
      params,
    );

    const items = Array.isArray(payload.results) ? payload.results : [];
    const results: MetadataSearchResult[] = [];
    for (const item of items) {
      if (typeof item.id !== 'number') continue;
      const mediaType = wantsAll ? item.media_type : options.mediaType;
      if (mediaType !== 'movie' && mediaType !== 'tv') continue;
      const title = (mediaType === 'movie' ? item.title : item.name) ?? item.title ?? item.name;
      if (!title) continue;
      results.push({
        source: 'tmdb',
        externalId: String(item.id),
        mediaType,
        title,
        originalTitle: (mediaType === 'movie' ? item.original_title : item.original_name) ?? null,
        year: parseYear(mediaType === 'movie' ? item.release_date : item.first_air_date),
        overview: item.overview?.trim() ? item.overview.trim() : null,
        posterUrl: null,
        popularity: typeof item.popularity === 'number' ? item.popularity : 0,
      });
    }

    results.sort((a, b) => b.popularity - a.popularity);
    const visible = results.slice(0, 40);
    if (options.includeArtwork !== false && options.includePosters !== false) {
      await this.withPosters(visible, item => `/${item.mediaType}/${item.externalId}`,
        (item, url) => { item.posterUrl = url; }, config);
    }
    return visible;
  }

  private collections = new Map<string, Promise<Array<{id:number;release_date?:string}>>>();
  async movieSeries(id: string): Promise<FilmSeries | null> {
    if (!/^\d+$/.test(id)) throw new AppError('VALIDATION','电影标识无效。');
    const config=this.requireConfig();
    const detail=await this.request<RawDetail>(`/movie/${id}`,config);
    return this.seriesFromMovie(id,detail,config);
  }
  private async seriesFromMovie(id: string, detail: RawDetail, config: TmdbConfig): Promise<FilmSeries | null> {
    const collection=detail.belongs_to_collection;
    if (!collection || typeof collection.id!=='number' || !Number.isSafeInteger(collection.id) || collection.id<=0 || !collection.name) return null;
    const key=`${config.apiKey}:${collection.id}`;
    let pending=this.collections.get(key);
    if (pending) {
      this.touchLru(this.collections, key, pending);
    } else {
      pending=this.request<{parts?:Array<{id:number;release_date?:string}>}>(`/collection/${collection.id}`,config)
        .then(payload=>(payload.parts ?? []).filter(part=>Number.isInteger(part.id))
          .sort((a,b)=>(a.release_date || '9999').localeCompare(b.release_date || '9999') || a.id-b.id));
      this.touchLru(this.collections, key, pending);
    }
    try {
      const parts=await pending;const index=parts.findIndex(part=>String(part.id)===id);
      return {key:`tmdb:collection:${collection.id}`,title:collection.name,order:index<0?null:index+1};
    } catch { if (this.collections.get(key) === pending) this.collections.delete(key); return {key:`tmdb:collection:${collection.id}`,title:collection.name,order:null}; }
  }

  async seasons(seriesId: string): Promise<MetadataSeasonList> {
    if (!/^\d+$/.test(seriesId)) throw new AppError('VALIDATION','剧集标识无效。');
    const config = this.requireConfig();
    const payload=await this.request<RawDetail>(`/tv/${seriesId}`,config);
    if (!payload.name || !Array.isArray(payload.seasons)) throw new AppError('BAD_RESPONSE','TMDB 未返回有效的季列表，请重试或手动建档。');
    const seen=new Set<number>();
    const seasons=payload.seasons.flatMap(season=>{
      const number=season.season_number;
      if (typeof number !== 'number' || !Number.isInteger(number) || number < 0 || number > 9999 || seen.has(number)) return [];
      seen.add(number);
      return [{number,name:season.name?.trim() || (number===0?'特别篇':`第${number}季`),
        year:parseYear(season.air_date),episodeCount:Number.isInteger(season.episode_count) && season.episode_count!>=0 ? season.episode_count! : null,
        overview:season.overview?.trim() || null,posterUrl:null as string | null}];
    }).sort((a,b)=>a.number-b.number);
    await this.withPosters(seasons, season => `/tv/${seriesId}/season/${season.number}`,
      (season, url) => { season.posterUrl = url; }, config);
    return {seriesId,title:payload.name,seasons};
  }

  async matchAliases(externalId: string, mediaType: MediaType): Promise<string[]> {
    const identity = parseTmdbIdentity(externalId, mediaType);
    if (!identity || identity.season !== null) return [];
    const raw = await this.request<{ titles?: Array<{title?: string}>; results?: Array<{title?: string}> }>(
      `/${mediaType}/${externalId}/alternative_titles`, this.requireConfig());
    return (Array.isArray(raw.titles) ? raw.titles : Array.isArray(raw.results) ? raw.results : [])
      .slice(0, 120).flatMap(item => typeof item?.title === 'string' && item.title.length <= 200 ? [item.title] : []);
  }

  async getCandidate(externalId: string, mediaType: MediaType, shows?: Map<string, MetadataCandidate>): Promise<MetadataCandidate> {
    const config = this.requireConfig();
    const identity = parseTmdbIdentity(externalId, mediaType);
    if (!identity) throw new AppError('VALIDATION', '影视资料标识无效。');
    if (identity.season !== null) {
      const path = `/tv/${identity.id}/season/${identity.season}`;
      type Season = { season_number?: number; air_date?: string; overview?: string; poster_path?: string | null; episodes?: Array<{ runtime?: number; still_path?: string | null }> };
      const cachedSeries = shows?.get(identity.id);
      const [series, season, seasonImages] = await Promise.all([
        cachedSeries ? Promise.resolve(cachedSeries) : this.fetchCandidate(identity.id, 'tv', config.apiKey, config.language),
        this.request<Season>(path, config),
        this.images(path, config),
      ]);
      shows?.set(identity.id, series);
      if (season.season_number !== identity.season) throw new AppError('BAD_RESPONSE', 'TMDB 季资料不完整，请手动建档或重试。');
      let overview = season.overview?.trim() ?? '';
      if (!overview && config.language !== 'en-US') {
        try { overview = (await this.request<Season>(path, { ...config, language: 'en-US' })).overview?.trim() ?? ''; }
        catch (error) { this.logger?.warn(`TMDB season overview fallback failed: ${String(error)}`); }
      }
      const label = identity.season === 0 ? '特别篇' : `第${identity.season}季`;
      const seasonBackdrop=backdropUrl(selectBackdrop(seasonImages?.backdrops));
      const seriesImages=seasonBackdrop?null:await this.images(`/tv/${identity.id}`,config);
      const selectedBackdrop=seasonBackdrop??backdropUrl(selectSeriesBackdrop(seriesImages?.backdrops,identity.season));
      return { ...series, externalId, title: `${series.title} · ${label}`,
        series:{key:`tmdb:tv:${identity.id}`,title:series.title,order:identity.season,...(series.series?.relationshipHints?{relationshipHints:series.series.relationshipHints}:{})},
        originalTitle: series.originalTitle ? `${series.originalTitle} · ${label}` : null,
        year: parseYear(season.air_date), overview: overview || null,
        posterUrl: posterUrl(selectPoster(seasonImages?.posters)),
        posterSelection: Array.isArray(seasonImages?.posters) ? 'resolved' : 'unavailable',
        backdropUrl: selectedBackdrop,
        backdropScope: seasonBackdrop?'season':'series',
        backdropSelection: selectedBackdrop || (seasonImages!==null && series.backdropSelection==='resolved') ? 'resolved' : 'unavailable',
        runtime: season.episodes?.find(episode => typeof episode.runtime === 'number' && episode.runtime > 0)?.runtime ?? series.runtime };
    }
    return this.fetchCandidate(externalId, mediaType, config.apiKey, config.language);
  }

  private async fetchCandidate(
    externalId: string,
    mediaType: MediaType,
    apiKey: string,
    language: MetadataLanguage,
  ): Promise<MetadataCandidate> {
    const payload = await this.request<RawDetail>(
      `/${mediaType}/${encodeURIComponent(externalId)}`,
      { apiKey, language },
      {append_to_response:'credits,keywords'},
    );

    let overview = payload.overview?.trim() ?? '';
    if (!overview && language !== 'en-US') {
      // A missing localised synopsis is common; fall back once rather than
      // showing an empty detail page for a film that does have a description.
      try {
        const fallback = await this.request<RawDetail>(
          `/${mediaType}/${encodeURIComponent(externalId)}`,
          { apiKey, language: 'en-US' },
        );
        overview = fallback.overview?.trim() ?? '';
      } catch (error) {
        this.logger?.warn(`TMDB overview fallback failed: ${String(error)}`);
      }
    }

    const title = (mediaType === 'movie' ? payload.title : payload.name) ?? null;
    if (!title) throw new AppError('BAD_RESPONSE', '影视资料返回内容不完整。');

    const runtime =
      mediaType === 'movie'
        ? typeof payload.runtime === 'number'
          ? payload.runtime
          : null
        : Array.isArray(payload.episode_run_time) && payload.episode_run_time.length > 0
          ? payload.episode_run_time[0]
          : null;

    const images = await this.images(`/${mediaType}/${externalId}`, { apiKey, language });
    const canonical=mediaType==='movie'?await this.seriesFromMovie(externalId,payload,{apiKey,language}):undefined,hints=decodeRelationshipHints(payload);
    const series=hints?{...(canonical??{key:mediaType==='tv'?`tmdb:tv:${externalId}`:`work:tmdb:movie:${externalId}`,title,order:mediaType==='tv'?-1:null}),relationshipHints:hints}:canonical;
    return {
      source: 'tmdb',
      series,
      externalId,
      mediaType,
      title,
      originalTitle:
        (mediaType === 'movie' ? payload.original_title : payload.original_name) ?? null,
      year: parseYear(mediaType === 'movie' ? payload.release_date : payload.first_air_date),
      overview: overview || null,
      posterUrl: posterUrl(selectPoster(images?.posters)),
      backdropUrl: backdropUrl(selectBackdrop(images?.backdrops)),
      posterSelection: Array.isArray(images?.posters) ? 'resolved' : 'unavailable',
      backdropSelection: Array.isArray(images?.backdrops) ? 'resolved' : 'unavailable',
      tagline: payload.tagline?.trim() ? payload.tagline.trim() : null,
      runtime: runtime && runtime > 0 ? runtime : null,
      genres: Array.isArray(payload.genres)
        ? payload.genres
            .map((genre) => genre?.name)
            .filter((name): name is string => typeof name === 'string' && name.length > 0)
        : [],
      originalLanguage: payload.original_language ?? null,
      popularity: typeof payload.popularity === 'number' ? payload.popularity : 0,
    };
  }

  async artwork(externalId: string, mediaType: MediaType): Promise<import('../../../../src/shared/artwork').ArtworkChoice[]> {
    const identity = parseTmdbIdentity(externalId, mediaType);
    if (!identity) throw new AppError('VALIDATION', '作品标识无效。');
    const config=this.requireConfig(), base=`/${mediaType}/${identity.id}`;
    const path=identity.season===null?base:`${base}/season/${identity.season}`;
    const own=await this.images(path,config);
    if (!own) throw new AppError('NETWORK','图片库暂不可用，请稍后重试。');
    const result: import('../../../../src/shared/artwork').ArtworkChoice[]=[];
    const add=(images: import('./artwork').TmdbImage[] | undefined,kind:'poster'|'backdrop'|'still',scope:string)=>{
      for (const image of (images ?? []).slice(0,100)) {
        const valid=kind==='poster'?selectPoster([image]):selectBackdrop([image]);
        if (valid) result.push({path:valid,kind,scope,label:scope,url:`mycinema://transient${valid}`});
      }
    };
    add(own.posters,'poster',identity.season===null?'作品海报':`本季海报 · S${identity.season}`);
    add(own.backdrops,'backdrop',identity.season===null?'作品横版图库':`本季横版图库 · S${identity.season}`);
    if (identity.season!==null) {
      const show=await this.images(base,config);add(show?.backdrops,'backdrop','全剧图库 · 季份未标注，需人工确认');
      const detail=await this.request<{episodes?:Array<{episode_number?:number;still_path?:string|null}>}>(path,config);
      for (const episode of (detail.episodes ?? []).slice(0,200)) if (episode.still_path && /^\/[A-Za-z0-9_-]+\.(jpg|png|webp)$/.test(episode.still_path))
        result.push({kind:'still',path:episode.still_path,scope:'episode',label:`S${identity.season} · E${episode.episode_number ?? ''}`,url:`mycinema://transient${episode.still_path}`});
    } else add(own.backdrops,'still','作品剧照与宣传图库');
    return result;
  }

  private requireConfig(): TmdbConfig {
    const config = this.options.getConfig();
    if (!config || !config.apiKey) {
      throw new AppError('NO_API_KEY', '尚未配置 TMDB API Key。请到「设置」填写后再搜索。');
    }
    return config;
  }

  private buildUrl(host: string, path: string, params: Record<string, string>): string {
    const search = new URLSearchParams(params);
    return `${host}${path}?${search.toString()}`;
  }

  private headersFor(apiKey: string): Record<string, string> {
    // v4 read tokens are JWTs; v3 keys go in the query string.
    if (apiKey.startsWith('eyJ')) {
      return { Authorization: `Bearer ${apiKey}`, accept: 'application/json' };
    }
    return { accept: 'application/json' };
  }

  private async request<T>(
    path: string,
    auth: { apiKey: string; language: MetadataLanguage },
    extraParams: Record<string, string> = {},
  ): Promise<T> {
    const isBearer = auth.apiKey.startsWith('eyJ');
    const params: Record<string, string> = {
      language: auth.language,
      ...extraParams,
    };
    if (!isBearer) params.api_key = auth.apiKey;

    const hosts = this.preferredHost
      ? [this.preferredHost, ...this.hosts.filter((host) => host !== this.preferredHost)]
      : this.hosts;

    let lastNetworkError: unknown = null;
    for (const host of hosts) {
      const url = this.buildUrl(host, path, params);
      let response: Response;
      try {
        response = await this.fetchImpl(url, {
          headers: this.headersFor(auth.apiKey),
          signal: AbortSignal.timeout(this.timeoutMs),
        });
      } catch (error) {
        lastNetworkError = error;
        const name = error instanceof Error ? error.name : '';
        this.logger?.warn(`TMDB request failed on ${host}: ${name}`);
        continue;
      }

      this.preferredHost = host;
      if (response.status === 429) {
        const retryAfterRaw = response.headers.get('retry-after');
        const retrySeconds = retryAfterRaw && /^\d+(?:\.\d+)?$/.test(retryAfterRaw.trim())
          ? Number(retryAfterRaw.trim())
          : NaN;
        if (Number.isFinite(retrySeconds) && retrySeconds > 0 && retrySeconds <= 5) {
          await new Promise((resolve) => setTimeout(resolve, Math.round(retrySeconds * 1000)));
          try {
            response = await this.fetchImpl(url, {
              headers: this.headersFor(auth.apiKey),
              signal: AbortSignal.timeout(this.timeoutMs),
            });
          } catch (error) {
            lastNetworkError = error;
            continue;
          }
        }
      }
      return this.parseResponse<T>(response, path);
    }

    if (lastNetworkError instanceof Error && lastNetworkError.name === 'TimeoutError') {
      throw new AppError('TIMEOUT', '连接 TMDB 超时，请检查网络后重试。');
    }
    if (lastNetworkError instanceof Error && lastNetworkError.name === 'AbortError') {
      throw new AppError('TIMEOUT', '连接 TMDB 超时，请检查网络后重试。');
    }
    throw new AppError('NETWORK', '无法连接 TMDB，请检查网络连接后重试。');
  }

  private async parseResponse<T>(response: Response, path: string): Promise<T> {
    if (response.status === 401) {
      throw new AppError('INVALID_API_KEY', 'TMDB API Key 无效，请到「设置」更新。');
    }
    if (response.status === 429) {
      throw new AppError('RATE_LIMITED', 'TMDB 请求过于频繁，请稍后再试。');
    }
    if (response.status === 404) {
      throw new AppError('NOT_FOUND', '在 TMDB 上没有找到这条资料。');
    }
    if (!response.ok) {
      throw new AppError('BAD_RESPONSE', `TMDB 返回了错误（HTTP ${response.status}）。`);
    }
    try {
      const json: unknown = await response.json();
      if (isRecord(json) && typeof json.success === 'boolean' && json.success === false) {
        const message = typeof json.status_message === 'string' ? json.status_message : '请求失败';
        throw new AppError('BAD_RESPONSE', `TMDB 拒绝了请求：${message}`);
      }
      return json as T;
    } catch (error) {
      if (error instanceof AppError) throw error;
      this.logger?.error(`TMDB response could not be parsed (${path})`, error);
      throw new AppError('BAD_RESPONSE', 'TMDB 返回内容无法解析。');
    }
  }
}
