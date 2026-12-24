import type { CoreContext } from '../../runtime';
import type { QuarkFolder } from '../../../../src/shared/quark';
import type { QuarkWebItem } from '../../../../src/shared/quarkWeb';
import { matchModes, type QuarkApproval, type QuarkMatchMode, type QuarkMatchQuery, type QuarkSyncGroup, type QuarkSyncStatus } from '../../../../src/shared/quarkSync';
import type { Film, MediaType, MetadataCandidate, MetadataSearchResult } from '../../../../src/shared/types';
import { parseTmdbIdentity } from '../../../../src/shared/tmdbIdentity';
import { AppError } from '../../errors';
import { inferVideoName, isVideoName } from './filename';
import { groupIdentity, normalTitle, rankMatches } from './matching';
import { SyncRepository, type CloudFile, type StoredFile, type SyncState } from './syncRepository';
import { inferResourceInfo } from './resourceInfo';
import { resourceInfoLabels } from '../../../../src/shared/quarkResource';

export interface SyncReader {
  read(id: string, signal: AbortSignal): Promise<QuarkWebItem[]>;
  folder(id: string): QuarkFolder | null;
  ready(): void;
}
type Context = Pick<CoreContext, 'db' | 'repo' | 'library' | 'metadata'>;

/** All directory reads are staged before one inventory transaction; confirmed choices persist in SQLite. */
export class QuarkSync {
  private reader: SyncReader | null = null;
  private controller: AbortController | null = null;
  private phase: QuarkSyncStatus['phase'] = 'idle';
  private progress = '';
  private error: string | null = null;
  private searches = new Map<string, MetadataSearchResult[]>();
  private aliases = new Map<string, string[]>();
  private shows = new Map<string, MetadataCandidate>();
  constructor(private readonly context: () => Context) {}
  private get store() { return new SyncRepository(this.context().db); }
  get busy() { return this.controller !== null; }
  assertIdle() { if (this.busy) throw new AppError('VALIDATION', '请先等待或取消当前目录匹配任务。'); }
  bindReader(reader: SyncReader) { this.reader = reader; }
  private requireReader() {
    if (!this.reader) throw new AppError('VALIDATION', '夸克连接尚未就绪。');
    this.reader.ready(); return this.reader;
  }
  status(): QuarkSyncStatus {
    const {scope,...source}=this.store.state();
    const files=source.folder ? this.store.files(scope,source.folder.id) : [];
    const grouped=new Map<string,typeof files>();
    for (const file of files) { const group=grouped.get(file.groupKey) ?? []; group.push(file); grouped.set(file.groupKey,group); }
    const choices = source.folder ? this.store.choicesByRoot(scope, source.folder.id) : new Map();
    const filmIds = new Set<string>();
    for (const [key, items] of grouped) {
      const choice = choices.get(key);
      if (choice?.filmId) filmIds.add(choice.filmId);
      for (const item of items) if (item.filmId) filmIds.add(item.filmId);
    }
    const films = this.context().repo.filmsByIds([...filmIds]);
    const groups=[...grouped].map(([key,items])=>this.groupView(key,items,{scope,...source},choices.get(key) ?? null,films));
    const history=source.folder ? this.store.history(scope,source.folder.id).map(({id,key,title,at,files,created,undone,reason})=>
      ({id,key,title,at,files,created,undone,reason})) : [];
    return {source,busy:this.busy,phase:this.phase,progress:this.progress,error:this.error,groups,videos:files.length,history};
  }
  private groupView(
    key: string,
    items: StoredFile[],
    source: SyncState,
    prefetchedChoice?: ReturnType<SyncRepository['choice']>,
    prefetchedFilms?: Map<string, Film>,
  ): QuarkSyncGroup {
    const choice = prefetchedChoice !== undefined ? prefetchedChoice : this.store.choice(source.scope, source.folder!.id, key);
    const first=items[0];
    const query=choice?.query ?? {title:first.title,year:first.year,mediaType:first.mediaType};
    const linkedIds=[...new Set(items.map(file=>file.filmId).filter((id): id is string=>Boolean(id)))];
    const conflict=linkedIds.length > 1;
    const filmId=conflict ? null : choice?.filmId ?? (linkedIds.length === 1 ? linkedIds[0] : null);
    const film=filmId ? (prefetchedFilms ? (prefetchedFilms.get(filmId) ?? null) : this.context().repo.getFilm(filmId)) : null;
    const cache=choice?.cache;
    return {key,season:first.season,query,files:items.length,examples:items.slice(0,3).map(file=>file.path),
      formats:[...new Set(items.flatMap(file=>resourceInfoLabels(file.technical)))].slice(0,8),
      state:choice?.ignored ? 'ignored' : film ? 'linked' : cache?.error ? 'error' : cache?.candidates.length ? 'review' : 'pending',
      film:film ? {id:film.id,title:film.title} : null,
      candidates:conflict ? (cache?.candidates ?? []).map(candidate=>({...candidate,confidence:'review'})) : cache?.candidates ?? [],
      error:cache?.error ?? (conflict ? '同组文件原先关联了不同作品，请人工确认，不会自动覆盖旧关联。' : null)};
  }
  configure(id: string, autoRead: boolean, autoImport: boolean, mode?: QuarkMatchMode) {
    this.assertIdle(); const reader=this.requireReader();
    const current=this.store.state();
    const folder=reader.folder(id) ?? (current.folder?.id===id ? current.folder : null);
    if (!folder || typeof autoRead !== 'boolean' || typeof autoImport !== 'boolean') throw new AppError('VALIDATION','请从云端目录中选择同步范围。');
    const matchMode = mode ?? current.matchMode;
    if (!Object.hasOwn(matchModes,matchMode)) throw new AppError('VALIDATION','自动匹配模式无效。');
    this.store.configure(folder,autoRead,autoImport,matchMode);
    if(current.matchMode!==matchMode || current.autoImport!==autoImport)this.store.clearCache(current.scope,folder.id);
    this.error=null;
    return this.status();
  }
  resetConnection() {
    this.assertIdle(); this.store.reset(); this.error=null; this.progress='';
  }
  private active(signal: AbortSignal) {
    if (signal.aborted) throw new AppError('VALIDATION','已取消任务；已完成的关联保留，未完成的目录读取不会提交。');
  }
  private async job(phase: QuarkSyncStatus['phase'], work: (signal: AbortSignal) => Promise<void>) {
    this.assertIdle(); this.requireReader();
    const controller=new AbortController(); this.controller=controller; this.phase=phase; this.error=null;
    this.searches.clear(); this.aliases.clear(); this.shows.clear();
    try { await work(controller.signal); }
    catch (error) {
      this.error=controller.signal.aborted ? '已取消任务。' : error instanceof AppError ? error.message : '目录匹配失败，请重试；原收藏和上次完整清单已保留。';
      throw new AppError(error instanceof AppError ? error.code : 'NETWORK',this.error);
    } finally { this.controller=null; this.phase='idle'; this.progress=''; }
    return this.status();
  }
  start() {
    this.assertIdle(); this.requireReader();
    if (!this.store.state().folder) throw new AppError('VALIDATION','请先选择影视目录。');
    void this.scan().catch(()=>{}); return this.status();
  }
  async scan() {
    const source=this.store.state();
    if (!source.folder) throw new AppError('VALIDATION','请先选择影视目录。');
    return this.job('reading',async signal=>{
      const queue=[{folder:source.folder!,parents:source.folder!.path.split('/'),depth:0}];
      const seenDirectories=new Set<string>(), seenFiles=new Set<string>();
      const parentNameMemo = new Map<string, import('../../../../src/shared/quark').QuarkNameHint>();
      const parentSpecMemo = new Map<string, import('../../../../src/shared/quarkResource').QuarkResourceInfo>();
      const files: CloudFile[]=[];
      const previous = new Map(this.store.files(source.scope,source.folder!.id).map(file=>[file.id,file]));
      const changed = new Set<string>();
      let entries=0; let head=0;
      while(head<queue.length) {
        this.active(signal);
        const current=queue[head++];
        if (seenDirectories.has(current.folder.id)) continue;
        seenDirectories.add(current.folder.id);
        if(seenDirectories.size>200 || current.depth>32) throw new AppError('VALIDATION','目录范围过大，请选择更具体的影视目录。');
        this.progress=`已读取 ${seenDirectories.size-1} 个目录，发现 ${files.length} 个视频`;
        const items=await this.requireReader().read(current.folder.id,signal);
        this.active(signal); entries+=items.length;
        if(entries>20_000) throw new AppError('VALIDATION','条目超过20000项，请选择更具体的影视目录。');
        const tvContext = current.parents.some(part => /^(电视剧|剧集|tv|series)$/i.test(part));
        const movieContext = current.parents.some(part => /^(电影|movies?)$/i.test(part));
        const directory = current.parents.findLast(part => part && !/^(?:夸克网盘|影视|电视剧|剧集|tv|series|电影|movies?|videos?|[0-9]{4}|s\d+|season[ ._-]*\d+|第.+季|4k|\d+p)$/i.test(part));
        const directoryTitle = directory ? inferVideoName(directory, [], parentNameMemo).title : '';
        for(const item of items) {
          const path=`${current.folder.path}/${item.name}`;
          if(path.length>4096) throw new AppError('VALIDATION','目录层级或名称过长，请缩小同步范围。');
          if(item.directory) queue.push({folder:{id:item.id,name:item.name,path},parents:[...current.parents,item.name],depth:current.depth+1});
          else if((item.video || isVideoName(item.name)) && !seenFiles.has(item.id)) {
            seenFiles.add(item.id);
            const old = previous.get(item.id);
            if (old && old.directoryTitle!=null && old.name===item.name && old.parentId===current.folder.id && old.path===path &&
                old.size===item.size && old.revision===(item.revision ?? null)) {
              files.push(old);
              continue;
            }
            const hint=inferVideoName(item.name,current.parents,parentNameMemo);
            const mediaType=hint.season!==null || hint.episode!==null || tvContext ? 'tv' : movieContext ? 'movie' : 'all';
            const groupKey=groupIdentity({title:hint.title,year:hint.year,mediaType},hint.season);
            changed.add(groupKey);
            files.push({...hint,id:item.id,parentId:current.folder.id,name:item.name,path,mediaType,groupKey,directoryTitle,
              size:item.size,revision:item.revision,technical:inferResourceInfo(item.name,current.parents,parentSpecMemo)});
          }
        }
      }
      this.active(signal);
      this.store.replace(source.scope,source.folder!.id,files,new Date().toISOString(),changed);
      await this.matchPending(signal,changed);
    });
  }
  startMatching() {
    this.assertIdle(); this.requireReader();
    const source=this.store.state();
    if(source.folder)this.store.clearCache(source.scope,source.folder.id);
    void this.job('matching',signal=>this.matchPending(signal)).catch(()=>{}); return this.status();
  }
  private group(key: string) {
    const source=this.store.state();
    if(!source.folder) throw new AppError('VALIDATION','请先选择影视目录。');
    const items=this.store.files(source.scope,source.folder.id,key);
    if(!items.length) throw new AppError('VALIDATION','该资源分组已变化，请刷新目录。');
    return {source,group:this.groupView(key,items,source),root:source.folder.id,items};
  }
  private async matchPending(signal: AbortSignal, changed?: Set<string>) {
    this.phase='matching';
    const source=this.store.state();
    const choices = source.folder ? this.store.choicesByRoot(source.scope, source.folder.id) : new Map();
    const groups=this.status().groups.filter(group=>{
      if (!changed || changed.has(group.key)) return true;
      if (group.film || group.state==='ignored') return false;
      const choice=choices.get(group.key);
      return !choice?.cache || source.autoImport && !choice.hold && group.candidates.some(item=>item.confidence==='high');
    });
    const collection = this.context().repo.listAllFilms();
    // Previously confirmed links do not depend on TMDB being available. Apply
    // them before an unresolved group's authentication/network error can pause searches.
    for (const group of groups) {
      this.active(signal);
      if (group.film && group.state!=='ignored') {
        const {source,root,items}=this.group(group.key);
        if (!this.store.choice(source.scope,root,group.key)?.hold)
          this.linkAutomatically(source,root,group,items,group.film.id,group.film.title,'延续已有资源关联');
      }
    }
    for(let index=0;index<groups.length;index++) {
      this.active(signal); const {source,group,root,items}=this.group(groups[index].key);
      this.progress=`正在匹配 ${index+1} / ${groups.length} 部作品`;
      if(group.state==='ignored') continue;
      // Reuse an explicitly confirmed choice for newly discovered episodes/versions.
      if(group.film || new Set(items.map(item=>item.filmId).filter(Boolean)).size > 1) continue;
      const choice=this.store.choice(source.scope,root,group.key);
      const automatic=source.autoImport&&!choice?.hold;
      const evidence=this.evidence(source,items);
      const memory=automatic ? this.memoryCandidate(source,root,group,items,collection) : null;
      if (automatic && memory?.film) {
        this.linkAutomatically(source,root,group,items,memory.film.id,memory.film.title,memory.reason);
        continue;
      }
      if(!this.context().metadata.hasApiKey) { this.error='完整目录已保存；请先在影视元数据中配置 TMDB，再继续匹配。'; break; }
      if(!group.candidates.length) {
        try {
          if (memory?.candidate && group.query.year === null) {
            this.store.saveCache(source.scope,root,group.key,{candidates:[memory.candidate],error:null});
          } else {
            await this.find(group.key,group.query,signal,false);
          }
        }
        catch(error) {
          this.active(signal);
          if(error instanceof AppError && error.code==='NO_RESULTS') continue;
          this.error='TMDB 匹配暂时无法继续，请检查 API 配置或网络后继续；目录清单已保留。'; break;
        }
      }
      const current=this.group(group.key).group;
      const high=current.candidates.find(candidate=>candidate.confidence==='high');
      if(automatic && high) {
        try { await this.importMatch(group.key,high.externalId,high.mediaType,signal,false); }
        catch(error) {
          this.active(signal);
          if (evidence.season!=null && error instanceof AppError && ['NOT_FOUND','BAD_RESPONSE','VALIDATION'].includes(error.code)) {
            this.store.saveCache(source.scope,root,group.key,{candidates:current.candidates.map(item=>({...item,confidence:'review'})),error:error.message});
            continue;
          }
          this.store.clearCache(source.scope,root,group.key);
          this.error=error instanceof AppError ? error.message : '自动导入暂停，请检查后重试。'; break;
        }
      }
    }
  }
  private evidence(source: SyncState, items: StoredFile[]) {
    const titles = [...new Set(items.map(item=>item.directoryTitle).filter(Boolean))];
    return { season:items[0].season, episode:items.find(file=>file.episode!==null)?.episode,
      directoryTitle:titles.length===1 ? titles[0] : null, mode:source.matchMode };
  }
  private linkAutomatically(source: SyncState, root: string, group: QuarkSyncGroup, items: StoredFile[], filmId: string,
    title: string, reason: string, snapshot: string | null = null) {
    if (items.some(item=>item.filmId && item.filmId!==filmId)) return;
    const ids=items.filter(item=>!item.filmId).map(item=>item.id);
    if (!ids.length) return;
    this.context().repo.inTransaction(()=>{
      this.store.linkAutomatically(source.scope,root,group.key,filmId,title,ids,reason,snapshot);
    });
  }
  private memoryCandidate(source: SyncState, root: string, group: QuarkSyncGroup, items: StoredFile[], collection: Film[]) {
    const memory=this.store.memory(source.scope,root,items,group.query.title);
    const known = new Set(memory.local || group.query.year!==null ? memory.films : []);
    const evidence=this.evidence(source,items);
    const matches=collection.flatMap(film=>{
      if (group.query.mediaType!=='all' && film.mediaType!==group.query.mediaType) return [];
      const identity=film.metadataSource==='tmdb' && film.externalId ? parseTmdbIdentity(film.externalId,film.mediaType) : null;
      const season=film.mediaType==='tv' ? identity?.season ?? inferVideoName(film.title).season : null;
      if (film.mediaType==='tv' && ((group.season===null && evidence.episode!=null) || (group.season===null && season!==null))) return [];
      if (film.mediaType==='movie' && group.query.year!=null && film.year!=null && group.query.year!==film.year) return [];
      if (season===group.season && group.query.year!=null && film.year!=null && group.query.year!==film.year) return [];
      const names=[inferVideoName(film.title).title, film.originalTitle ? inferVideoName(film.originalTitle).title : '',film.mediaType==='tv' ? film.series?.title ?? '' : ''];
      const exact=names.some(name=>normalTitle(name)===normalTitle(group.query.title));
      const remembered=known.has(film.id);
      if (!exact && !remembered) return [];
      return [{film, season, identity, names, remembered}];
    });
    const sameSeason=matches.filter(item=>item.season===group.season);
    const remembered=sameSeason.filter(item=>item.remembered);
    if (remembered.length===1 && sameSeason.length===1) return {film:remembered[0].film,reason:'历史确认'};
    const asResult=(item: typeof matches[number]): MetadataSearchResult=>({
      source:'tmdb',externalId:item.film.id,mediaType:item.film.mediaType,title:item.names[0],
      originalTitle:item.names[1],aliases:item.names.slice(2),year:item.film.year,overview:null,posterUrl:null,popularity:0,
    });
    const best=rankMatches(sameSeason.map(asResult),group.query,evidence).find(item=>item.confidence==='high');
    if (best) return {film:sameSeason.find(item=>item.film.id===best.externalId)!.film,reason:'版本或剧集匹配已有收藏'};
    if (group.season===null) return null;
    const series=[...new Map(matches.filter(item=>item.identity && item.film.mediaType==='tv')
      .map(item=>[item.identity!.id,item])).values()];
    const seriesMatch=series[0];
    if (series.length!==1 || source.matchMode==='cautious' && !seriesMatch.remembered) return null;
    return {reason:'已有同系列收藏',candidate:{...asResult(seriesMatch),externalId:seriesMatch.identity!.id,
      score:95,confidence:'high' as const,reason:'已有同系列收藏 · 有明确季号'}};
  }
  private validateQuery(query: QuarkMatchQuery): QuarkMatchQuery {
    if(!query || typeof query.title!=='string' || !query.title.trim() || query.title.length>200 ||
      (query.year!==null && (!Number.isInteger(query.year) || query.year<1800 || query.year>2200)) ||
      !['all','movie','tv'].includes(query.mediaType)) throw new AppError('VALIDATION','请填写有效片名、年份和作品类型。');
    return {...query,title:query.title.trim()};
  }
  private async find(key: string, input: QuarkMatchQuery, signal: AbortSignal, manual: boolean) {
    const query=this.validateQuery(input);
    const {source,root,items}=this.group(key);
    this.active(signal);
    if (manual) this.context().repo.inTransaction(()=>{
      this.store.setQuery(source.scope,root,key,query);
      this.store.hold(source.scope,root,key,true);
    });
    try {
      const cacheKey=JSON.stringify([normalTitle(query.title),query.mediaType]);
      let results=this.searches.get(cacheKey);
      if (!results) {
        try { results=await this.context().metadata.search({query:query.title,mediaType:query.mediaType,includeArtwork:false,includePosters:false}); }
        catch (error) {
          if (!(error instanceof AppError) || error.code!=='NO_RESULTS') throw error;
          results=[];
        }
        this.searches.set(cacheKey,results);
      }
      if(!results.length)throw new AppError('NO_RESULTS',`没有找到与「${query.title}」匹配的影视资料。`);
      this.active(signal);
      const evidence=this.evidence(source,items);
      let candidates=rankMatches(results,query,evidence);
      const metadata=this.context().metadata;
      if (!candidates.some(item=>item.confidence==='high') && typeof metadata.matchAliases==='function') {
        const enriched = new Map<string,string[]>();
        for (const item of candidates.slice(0,4)) {
          const identity=`${item.mediaType}:${item.externalId}`;
          let aliases=this.aliases.get(identity);
          if (!aliases) {
            try { aliases=await metadata.matchAliases(item.externalId,item.mediaType); this.aliases.set(identity,aliases); }
            catch { this.active(signal); continue; }
          }
          enriched.set(identity,aliases);
          this.active(signal);
        }
        candidates=rankMatches(results.map(item=>({...item,aliases:[...item.aliases ?? [],...enriched.get(`${item.mediaType}:${item.externalId}`) ?? []]})),query,evidence);
      }
      this.store.saveCache(source.scope,root,key,{candidates,error:null});
    } catch(error) {
      this.active(signal);
      if (error instanceof AppError && error.code==='NO_RESULTS')
        this.store.saveCache(source.scope,root,key,{candidates:[],error:error.message});
      throw error;
    }
  }
  async search(key: string, query: QuarkMatchQuery) {
    return this.job('matching',async signal=>{ await this.find(key,query,signal,true); });
  }
  private async importMatch(key: string, externalId: string, mediaType: MediaType, signal: AbortSignal, manual = true) {
    const {source,group,root,items}=this.group(key);
    const choice=group.candidates.find(candidate=>candidate.externalId===externalId && candidate.mediaType===mediaType);
    if (!choice || group.state==='ignored') throw new AppError('VALIDATION','请选择本次搜索返回的影视候选。');
    this.phase='importing'; this.active(signal);
    const target=mediaType==='tv' && group.season !== null ? `${externalId}:season:${group.season}` : externalId;
    const existing=this.context().repo.getFilmByExternal('tmdb',target,mediaType);
    if (existing && this.context().repo.getEntryByFilmId(existing.id) && !manual) {
      this.linkAutomatically(source,root,group,items,existing.id,existing.title,choice.reason);
      this.store.clearCache(source.scope,root,key);
      this.phase='matching';
      return;
    }
    const candidate=await this.context().metadata.getCandidate(target,mediaType,this.shows);
    this.active(signal);
    if (!manual && mediaType==='tv' && group.season!==null && group.query.year!=null &&
      group.query.year!==candidate.year && group.query.year!==choice.year)
      throw new AppError('VALIDATION','文件年份与剧集首播及对应季度年份均不一致，请确认。');
    const result=await this.context().library.importCandidate(candidate,{},()=>this.active(signal), imported=>{
      if (manual) this.chooseManually(source,root,group,items,imported.film.id,[candidate.title,candidate.originalTitle ?? '',choice.title,choice.originalTitle ?? '']);
      else this.linkAutomatically(source,root,group,items,imported.film.id,imported.film.title,choice.reason,
        imported.duplicate ? null : JSON.stringify(this.context().repo.getEntryByFilmId(imported.film.id)));
    });
    this.store.saveCache(source.scope,root,key,{candidates:[],error:result.imageWarning});
    this.phase='matching';
  }
  async confirm(key: string, externalId: string, mediaType: MediaType) {
    return this.job('importing',signal=>this.importMatch(key,externalId,mediaType,signal));
  }
  async confirmHigh() {
    return this.job('importing',async signal=>{
      for(const group of this.status().groups) {
        this.active(signal);
        if(group.film || group.state==='ignored') continue;
        const high=group.candidates.find(candidate=>candidate.confidence==='high');
        if(high) await this.importMatch(group.key,high.externalId,high.mediaType,signal);
      }
    });
  }
  async confirmBatch(approvals: QuarkApproval[]) {
    if (!Array.isArray(approvals) || approvals.length===0 || approvals.length>100 ||
        approvals.some(item=>!item || typeof item.key!=='string' || typeof item.externalId!=='string' || !['movie','tv'].includes(item.mediaType)))
      throw new AppError('VALIDATION','请先选择要确认的影视候选。');
    return this.job('importing',async signal=>{
      for (const approval of new Map(approvals.map(item=>[item.key,item])).values()) {
        this.active(signal);
        await this.importMatch(approval.key,approval.externalId,approval.mediaType,signal);
      }
    });
  }
  private chooseManually(source: SyncState, root: string, group: QuarkSyncGroup, items: StoredFile[], filmId: string, aliases: string[] = []) {
    this.context().repo.inTransaction(()=>{
      for (const prior of new Set(items.map(item=>item.filmId).filter((id):id is string=>Boolean(id) && id!==filmId)))
        this.store.forget(source.scope,root,items,prior);
      this.store.closeHistory(source.scope,root,group.key);
      this.store.choose(source.scope,root,group.key,filmId,false);
      this.store.hold(source.scope,root,group.key,false);
      this.store.remember(source.scope,root,items,filmId,[group.query.title,...aliases]);
    });
  }
  undo(id: number) {
    this.assertIdle();
    const source=this.store.state();
    if (!source.folder || !Number.isSafeInteger(id)) throw new AppError('VALIDATION','自动匹配记录无效。');
    const root=source.folder.id;
    const [event]=this.store.history(source.scope,root,id);
    if (!event || event.undone) throw new AppError('VALIDATION','此关联已经撤销或已被人工调整。');
    const {db,repo}=this.context();
    repo.inTransaction(()=>{
      if (!this.store.undo(source.scope,root,event)) return;
      const film=repo.getFilm(event.filmId);
      const entry=repo.getEntryByFilmId(event.filmId);
      if (!film || !entry || !event.snapshot || JSON.stringify(entry)!==event.snapshot ||
          entry.collectionIds.length || repo.listResources(film.id).length) return;
      if (db.prepare('SELECT 1 FROM quark_cloud_files WHERE film_id=? LIMIT 1').get(film.id)) return;
      repo.deleteFilm(film.id);
    });
    this.store.clearCache(source.scope,root,event.key);
    return this.status();
  }
  async rematch(key: string) {
    return this.job('matching',async signal=>{
      const {source,root,group,items}=this.group(key);
      if (items.every(item=>item.filmId) || group.state==='ignored') throw new AppError('VALIDATION','请先撤销关联或恢复忽略，再重新匹配。');
      this.store.hold(source.scope,root,key,false);
      this.store.clearCache(source.scope,root,key);
      await this.matchPending(signal,new Set([key]));
    });
  }
  linkExisting(key: string, filmId: string) {
    this.assertIdle(); this.requireReader(); const {source,root,items,group}=this.group(key);
    const film=this.context().repo.getFilm(filmId);
    if(!film) throw new AppError('NOT_FOUND','收藏作品不存在。');
    this.chooseManually(source,root,group,items,filmId,[film.title,film.originalTitle ?? '',film.series?.title ?? '']);
    this.store.clearCache(source.scope,root,key); return this.status();
  }
  createManual(key: string, input: QuarkMatchQuery) {
    this.assertIdle(); this.requireReader();
    const query=this.validateQuery(input);
    const {source,root,group,items}=this.group(key);
    if (group.film) throw new AppError('VALIDATION','该分组已关联收藏，请先更改匹配。');
    this.context().repo.inTransaction(()=>{
      const title=group.season === null ? query.title : `${query.title} · 第${group.season}季`;
      const detail=this.context().library.createManualFilm({title,year:query.year,
        mediaType:query.mediaType==='all' ? (group.season === null ? 'movie' : 'tv') : query.mediaType});
      this.store.setQuery(source.scope,root,key,query);
      this.chooseManually(source,root,group,items,detail.film.id,[query.title]);
    });
    this.store.clearCache(source.scope,root,key); return this.status();
  }
  ignore(key: string, ignored: boolean) {
    this.assertIdle(); this.requireReader(); const {source,root,group,items}=this.group(key);
    this.context().repo.inTransaction(()=>{
      if (group.film) this.store.forget(source.scope,root,items,group.film.id);
      this.store.closeHistory(source.scope,root,key);
      this.store.choose(source.scope,root,key,null,ignored);
      this.store.hold(source.scope,root,key,true);
    });
    this.store.clearCache(source.scope,root,key); return this.status();
  }
  cancel() { this.controller?.abort(); if(this.busy)this.progress='正在取消，等待当前请求结束…'; }
  async readOnStartup() {
    if(this.store.state().autoRead && this.store.state().folder) {
      try { await this.scan(); } catch { /* visible sanitized status; never loop retries */ }
    }
  }
}
