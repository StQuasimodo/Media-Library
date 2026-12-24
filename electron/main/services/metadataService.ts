import { mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { ImageCache } from './imageCache';
import { parseTmdbIdentity } from '../../../src/shared/tmdbIdentity';
import type { Film, FilmPresentation, MediaType, MetadataCandidate, MetadataSearchOptions, MetadataSearchResult } from '../../../src/shared/types';
import { AppError } from '../errors';
import type { LibraryRepository } from '../data/repository';
import type { LibraryService } from './library';
import type { TmdbProvider } from './metadata/tmdb';
import {chooseRelatedTv,relatedTvCandidate,relationWritable,titleEvidence,tvTargets,hasContinuationHint,validRelationshipHints} from '../../../src/shared/relatedTv';
import {franchise} from '../../../src/shared/franchises';

/**
 * Coordinates metadata lookups. Search results are only ever returned to the
 * user for confirmation: nothing is written to the library from here.
 */
export class MetadataService {
  constructor(
    private readonly provider: TmdbProvider,
    private readonly repo: LibraryRepository,
    private readonly library: LibraryService,
    private readonly images?: ImageCache,
  ) {}

  private disposed=false;
  private seriesPaused=false;
  private attempted=new Set<string>();
  private relatedAttempts=new Set<string>();private relationsPaused=false;private relationTargetsSignature='';
  private rerunSeries=false;
  private seriesJob: Promise<{updated:number;failed:number}> | null=null;
  dispose() { this.disposed=true; }
  resolveSeries(): Promise<{updated:number;failed:number}> {
    if(this.seriesJob){this.rerunSeries=true;return this.seriesJob;}
    if(this.disposed || this.seriesPaused || !this.hasApiKey)return Promise.resolve({updated:0,failed:0});
    const work=async()=>{
      const films=this.repo.listAllFilms().filter(film=>film.mediaType==='movie' && film.metadataSource==='tmdb' && film.externalId && film.series===undefined && !this.attempted.has(film.id));
      let updated=0,failed=0,index=0;
      const worker=async()=>{
        while(index<films.length && !this.disposed && !this.seriesPaused) {
          const film=films[index++];this.attempted.add(film.id);
          try {
            const series=await this.provider.movieSeries(film.externalId!);
            if(this.disposed)break;
            const current=this.repo.getFilm(film.id);
            if(current && current.series===undefined) {this.repo.updateFilm(film.id,{series});updated++;}
          } catch(error) {failed++;if(!(error instanceof AppError) || error.code!=='NOT_FOUND')this.seriesPaused=true;}
        }
      };
      await Promise.all([worker(),worker()]);
      const relations=this.seriesPaused?{updated:0,failed:0}:await this.resolveRelatedTv();return {updated:updated+relations.updated,failed:failed+relations.failed};
    };
    const run=async()=>{const total={updated:0,failed:0};do{this.rerunSeries=false;const pass=await work();total.updated+=pass.updated;total.failed+=pass.failed;}while(this.rerunSeries&&!this.disposed&&!this.seriesPaused);return total;};
    this.seriesJob=run().finally(()=>{this.seriesJob=null;});return this.seriesJob;
  }

  private async resolveRelatedTv():Promise<{updated:number;failed:number}>{
    if(this.disposed||this.relationsPaused)return {updated:0,failed:0};
    const all=this.repo.listAllFilms(),targets=tvTargets(all);let updated=0,failed=0,index=0;
    const tvSignature=(rows:Array<{id:string;externalId:string|null;title:string;originalTitle:string|null;metadataUpdatedAt:string|null}>)=>
      JSON.stringify(rows.map(f=>[f.id,f.externalId,f.title,f.originalTitle,f.metadataUpdatedAt]));
    const initialTv=this.repo.listTvSnapshot();
    const snapshot=tvSignature(initialTv);
    const targetIds=new Set(targets.map(tv=>tv.id));
    const signature=JSON.stringify([targets.map(({id,title,aliases,hintsAt})=>({id,title,aliases,hintsAt})),snapshot]);
    const movies=all.filter(relationWritable);
    if(signature!==this.relationTargetsSignature||this.relatedAttempts.size>4096){this.relatedAttempts.clear();this.relationTargetsSignature=signature;}
    const worker=async()=>{while(index<movies.length&&!this.disposed&&!this.relationsPaused){const movie=movies[index++];
      if(franchise({...movie,series:movie.series?{...movie.series,relatedTv:undefined}:movie.series}))continue;
      const stored=validRelationshipHints(movie.series?.relationshipHints)?movie.series.relationshipHints:null;
      const namedTargets=targets.filter(tv=>titleEvidence(movie,tv).matches>0),candidates=namedTargets.length?namedTargets:stored&&hasContinuationHint(stored)?targets:[],key=JSON.stringify([movie.id,movie.title,movie.originalTitle,movie.metadataUpdatedAt]);
      if(this.relatedAttempts.has(key))continue;
      try{
        let related=null;
        if(candidates.length){const hints=stored??await this.provider.relationshipHints(movie.externalId!,'movie');const matches=[];
          if(hints.cast.length)for(const tv of candidates){if(this.disposed||this.relationsPaused)break;const match=relatedTvCandidate(movie,tv,hints,tv.hints??await this.provider.relationshipHints(tv.id,'tv'));if(match)matches.push(match);}related=chooseRelatedTv(matches);
        }
        if(this.disposed)return;const current=this.repo.getFilm(movie.id);if(!current||!relationWritable(current)||current.externalId!==movie.externalId||current.title!==movie.title||current.originalTitle!==movie.originalTitle||current.metadataUpdatedAt!==movie.metadataUpdatedAt)continue;
        const freshTv=this.repo.listTvSnapshot();if(tvSignature(freshTv)!==snapshot)continue;
        if(related&&!targetIds.has(related.tvId))continue;
        this.relatedAttempts.add(key);if(JSON.stringify(current.series?.relatedTv??null)===JSON.stringify(related))continue;
        const series={...(current.series??{key:'work:'+current.id,title:current.title,order:null})};if(related)series.relatedTv=related;else delete series.relatedTv;
        this.repo.updateFilm(current.id,{series:!related&&series.key.startsWith('work:')&&series.franchise===undefined?null:series});updated++;
      }catch(error){failed++;if(!(error instanceof AppError)||error.code!=='NOT_FOUND')this.relationsPaused=true;}
    }};await Promise.all([worker(),worker()]);return {updated,failed};
  }

  get hasApiKey(): boolean {
    return this.provider.configured;
  }

  async verifyApiKey(key: string): Promise<void> {
    const trimmed = key.trim();
    if (!trimmed) throw new AppError('VALIDATION', 'API Key 不能为空。');
    await this.provider.verifyKey(trimmed);
    this.seriesPaused=false;this.attempted.clear();this.relationsPaused=false;this.relatedAttempts.clear();this.provider.clearRelationshipHints?.();
  }

  async search(options: MetadataSearchOptions): Promise<MetadataSearchResult[]> {
    const query = options.query?.trim() ?? '';
    if (query.length < 1) throw new AppError('VALIDATION', '请输入要搜索的作品名称。');
    if (query.length > 200) throw new AppError('VALIDATION', '搜索关键词过长。');
    const mediaType: MediaType | 'all' =
      options.mediaType === 'movie' || options.mediaType === 'tv' ? options.mediaType : 'all';
    const results = await this.provider.search({
      query,
      mediaType,
      year: options.year ?? null,
      ...(options.includeArtwork === false ? { includeArtwork: false } : {}),
      includePosters: options.includePosters,
    });
    if (results.length === 0) {
      throw new AppError('NO_RESULTS', `没有找到与「${query}」匹配的影视资料。`);
    }
    return results;
  }

  matchAliases(externalId: string, mediaType: MediaType): Promise<string[]> {
    return this.provider.matchAliases(externalId, mediaType);
  }

  async getCandidate(externalId: string, mediaType: MediaType, shows?: Map<string, MetadataCandidate>): Promise<MetadataCandidate> {
    if (!parseTmdbIdentity(externalId, mediaType)) throw new AppError('VALIDATION', '影视资料标识无效。');
    if (mediaType !== 'movie' && mediaType !== 'tv') {
      throw new AppError('VALIDATION', '作品类型无效。');
    }
    return this.provider.getCandidate(externalId, mediaType, shows);
  }

  async seasons(seriesId: string) {
    if (!/^\d+$/.test(seriesId)) throw new AppError('VALIDATION','剧集标识无效。');
    const list=await this.provider.seasons(seriesId);
    return {...list,seasons:list.seasons.map(season=>({...season,
      collectedFilmId:this.repo.getFilmByExternal('tmdb',`${seriesId}:season:${season.number}`,'tv')?.id ?? null}))};
  }

  private presentations = new Map<string,Promise<FilmPresentation | null>>();

  async presentation(filmId: string, full: boolean): Promise<FilmPresentation | null> {
    const film = this.repo.getFilm(filmId), cache = this.images;
    if (!film?.externalId || film.metadataSource !== 'tmdb' || !cache) return null;
    const identity = parseTmdbIdentity(film.externalId,film.mediaType);
    if (!identity) return null;
    const language = this.provider.presentationLanguage;
    const key = full ? `${film.mediaType}-${identity.id}-${identity.season ?? 'work'}-${language ?? this.repo.getSettings().metadataLanguage}` : `${film.mediaType}-${identity.id}-logo`;
    const pending = this.presentations.get(key);
    if (pending) return pending;
    const folder = join(cache.cacheRoot,'presentation'), file = join(folder,key+'.json');
    const read = async ():Promise<FilmPresentation | null> => {
      let stored: { fetchedAt:number; data:FilmPresentation } | undefined;
      try { stored = JSON.parse(await readFile(file,'utf8')); } catch { /* Cache miss. */ }
      const saved = stored?.data;
      if (!language || stored && Date.now()-stored.fetchedAt < 7*86400_000 && (!saved?.logoPath || cache.resolveRelative(saved.logoPath))) return saved ?? null;
      try {
        const remote = await this.provider.presentation(film.externalId!,film.mediaType,full);
        const logoPath = remote.logoUrl ? await cache.store(remote.logoUrl,'poster').catch(()=>saved?.logoPath ?? null)
          : remote.logoResolved ? null : saved?.logoPath ?? null;
        const credits: FilmPresentation['credits'] = remote.credits.map(({profileUrl: _,...person})=>({...person,profilePath:null}));
        let portrait = 0;
        const avatars = async () => {
          while (portrait < Math.min(6,credits.length)) {
            const index = portrait++, url = remote.credits[index].profileUrl;
            if (url) credits[index].profilePath = await cache.store(url,'poster').catch(()=>null);
          }
        };
        await Promise.all([avatars(),avatars(),avatars()]);
        const data:FilmPresentation = { logoPath, credits, episodes:remote.episodes };
        if (remote.logoResolved && (!remote.logoUrl || logoPath)) {
          const temporary = file + '.tmp';
          try {
            await mkdir(folder,{recursive:true});
            await writeFile(temporary,JSON.stringify({fetchedAt:Date.now(),data}));
            await rename(temporary,file);
          } catch { await rm(temporary,{force:true}).catch(()=>{}); }
        }
        return data;
      } catch { return saved ?? null; }
    };
    const request = read().finally(()=>this.presentations.delete(key));
    this.presentations.set(key,request);
    return request;
  }

  async artwork(filmId:string) {
    const film=this.repo.getFilm(filmId);
    if(!film || film.metadataSource!=='tmdb' || !film.externalId) throw new AppError('VALIDATION','此作品没有TMDB图片库。');
    return this.provider.artwork(film.externalId,film.mediaType);
  }
  async selectArtwork(filmId:string,kind:'poster'|'backdrop',path:string|null) {
    if(kind!=='poster'&&kind!=='backdrop')throw new AppError('VALIDATION','图片类型无效。');
    const film=this.repo.getFilm(filmId);if(!film?.externalId)throw new AppError('NOT_FOUND','作品不存在。');
    let url:string|null,scope:'season'|'series'|undefined;
    if(path===null) {
      const candidate=await this.provider.getCandidate(film.externalId,film.mediaType);
      if(candidate[`${kind}Selection`]==='unavailable')throw new AppError('NETWORK','图片库暂不可用，原选图保留。');
      url=candidate[`${kind}Url`];
      scope=candidate.backdropScope;
    } else {
      const choice=(await this.artwork(filmId)).find(item=>item.kind===kind&&item.path===path);
      if(!choice)throw new AppError('VALIDATION','请选择当前作品图片库中的图片。');
      url=`https://image.tmdb.org/t/p/${kind==='poster'?'w780':'w1280'}${choice.path}`;
    }
    return this.library.selectArtwork(filmId,kind,url,path!==null,scope);
  }

  resetRelationshipCache(): void {
    this.relationsPaused = false;
    this.relatedAttempts.clear();
    this.provider.clearRelationshipHints?.();
  }

  /** Re-fetches external metadata for a stored film; personal fields stay untouched. */
  async refreshFilm(
    filmId: string,
    assertActive: () => void = () => {},
    onImageWarning?: (message: string) => void,
    options?: { preserveRelationshipCache?: boolean },
  ): Promise<Film> {
    assertActive();
    const film = this.repo.getFilm(filmId);
    if (!film) throw new AppError('NOT_FOUND', '作品不存在。');
    if (film.metadataSource !== 'tmdb' || !film.externalId) {
      throw new AppError('VALIDATION', '这部作品是手动添加的，没有可刷新的外部资料。');
    }
    const candidate = await this.provider.getCandidate(film.externalId, film.mediaType);
    if (!options?.preserveRelationshipCache) this.resetRelationshipCache();
    assertActive();
    return this.library.applyExternalMetadata(filmId, candidate, assertActive, onImageWarning);
  }
}
