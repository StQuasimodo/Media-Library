import { useSearchParams } from 'react-router-dom';
import { workGroups } from '@shared/workGroups';
import { handlePosterNavigation } from '../lib/posterNavigation';
import {folderTitle} from '@shared/folderTitle';
import {seriesFolders} from '@shared/franchises';
import {SeriesFolderDialog} from '../components/SeriesFolderDialog';
import {PosterImage} from '../components/PosterImage';
import { useEffect, useLayoutEffect, useRef, useState, type FocusEvent, type PointerEvent, type MouseEvent, type KeyboardEvent } from 'react';
import type { LibrarySort, WatchStatus } from '@shared/types';
import { groupSeriesEntries,identifySeries } from '@shared/series';
import { useResolveSeries } from '../lib/useSeries';
import { useBrowseState } from '../lib/useBrowseState';
import { api, describeError } from '../lib/api';
import { useAppState } from '../lib/appState';
import { useAsyncData, useDebounced } from '../lib/useAsync';
import { consumeSearchFocus } from '../lib/shortcuts';
import { EmptyState, ErrorState, PosterCard, SkeletonGrid } from '../components/primitives';
import { GlassLayers } from '../components/Glass';
import { HeroBackdrop } from '../components/HeroBackdrop';
import { PosterMenu, type PosterMenuAnchor } from '../components/PosterMenu';
import { backdropUrl } from '../lib/format';
import { useToast } from '../lib/toast';
import { Icon } from '../components/icons';
import { PageHeading } from '../components/PageHeading';
import { LibraryRefreshButton, LibraryRefreshNotice } from '../components/LibraryRefresh';
import { motionTiming, prefersReducedMotion } from '../lib/motion';
import { usePresence } from '../lib/usePresence';

const LIBRARY_VIEWS = [{ key:'works', label:'按作品' }, { key:'wall', label:'逐季' }, { key:'folders', label:'系列文件夹' }] as const;
type LibraryView = typeof LIBRARY_VIEWS[number]['key'];

const SORT_OPTIONS: Array<{ value: LibrarySort; label: string }> = [
  { value: 'collected_desc', label: '最近收藏' },
  { value: 'collected_asc', label: '最早收藏' },
  { value: 'title_asc', label: '标题 A→Z' },
  { value: 'title_desc', label: '标题 Z→A' },
  { value: 'year_desc', label: '年份新→旧' },
  { value: 'year_asc', label: '年份旧→新' },
  { value: 'rating_desc', label: '评分高→低' },
];

export function LibraryPage({ onOpenImport }: { onOpenImport: () => void }) {
  const { version, settings, info, applySettings } = useAppState();
  const toast = useToast();
  const [params] = useSearchParams();
  const [media, setMedia] = useBrowseState<'all'|'movie'|'tv'>('library.media','all');
  const [genre, setGenre] = useBrowseState('library.genre',params.get('genre') ?? '');
  const [decade, setDecade] = useBrowseState('library.decade',params.get('decade') ?? '');
  const [workKey, setWorkKey] = useBrowseState('library.workKey','');
  const [infoDock, setInfoDock] = useBrowseState('library.infoDock',()=>{
    try { return localStorage.getItem('mycinema.infoDock') !== 'false'; } catch { return true; }
  });
  const [wallFocus, setWallFocus] = useState<string>();
  const [posterMenu, setPosterMenu] = useState<PosterMenuAnchor>();
  const [densityBusy, setDensityBusy] = useState(false);
  const [view, setView] = useBrowseState<LibraryView>('library.view', () => {
    try {
      const saved = localStorage.getItem('mycinema.libraryView');
      return saved === 'folders' || saved === 'wall' ? saved : 'works';
    } catch { return 'works'; }
  });
  const [folderKey,setFolderKey]=useBrowseState('library.folderKey', '');
  const viewControl = useRef<HTMLDivElement>(null);
  const gridRef = useRef<HTMLDivElement>(null);
  const previousView = useRef({ view, folderKey, workKey });
  const folderTarget = useRef<string | null>(null);
  const [filtersOpen,setFiltersOpen]=useBrowseState('library.filtersOpen',false);
  const filterPresence=usePresence(filtersOpen,360);
  const [folderDialog,setFolderDialog]=useState(false);
  const [seriesKey,setSeriesKey]=useBrowseState('library.seriesKey', '');
  const [seriesAnchor,setSeriesAnchor]=useBrowseState('library.seriesAnchor', '');
  const [grouped,setGrouped]=useBrowseState('library.grouped', ()=>{try{return localStorage.getItem('mycinema.groupSeries')!=='false';}catch{return true;}});
  const [search, setSearch] = useBrowseState('library.search', '');
  const [year, setYear] = useBrowseState('library.year', '');
  const [status, setStatus] = useBrowseState<WatchStatus | 'all'>('library.status', params.get('status') === 'watching' ? 'watching' : 'all');
  const [collectionId, setCollectionId] = useBrowseState('library.collectionId', '');
  const [sort, setSort] = useBrowseState<LibrarySort>('library.sort', params.get('sort') === 'rating_desc' ? 'rating_desc' : settings.defaultSort);
  const filterAnchor = useRef<HTMLButtonElement>(null);
  const filterPanel = useRef<HTMLDivElement>(null);
  const searchRef = useRef<HTMLInputElement | null>(null);
  const debouncedSearch = useDebounced(search, 250);

  useLayoutEffect(() => {
    const previous = previousView.current;
    if (previous.view === view && previous.folderKey === folderKey && previous.workKey === workKey) return;
    previousView.current = { view, folderKey, workKey };
    const grid = gridRef.current;
    if (folderTarget.current !== null) {
      const target = (folderKey || workKey ? grid?.querySelector<HTMLElement>('.poster-card')
        : grid?.querySelector<HTMLElement>(`[data-browse-key="${CSS.escape(folderTarget.current)}"]`))
        ?? viewControl.current?.querySelector<HTMLElement>('[aria-pressed="true"]');
      folderTarget.current = null;
      target?.focus({ preventScroll: true });
      target?.scrollIntoView({ block: 'nearest', behavior: 'instant' });
    }
    if (!grid || prefersReducedMotion()) return;
    const animation = grid.animate([{ opacity: .9 }, { opacity: 1 }], motionTiming(grid, '--dur-base', 170));
    return () => animation.cancel();
  }, [view, folderKey, workKey]);

  const chooseLibraryView = (next: LibraryView) => {
    if (next === view && !folderKey && !workKey) return;
    setView(next);
    setFolderKey('');
    setWorkKey('');
    try { localStorage.setItem('mycinema.libraryView', next); } catch { /* The current view still changes. */ }
  };

  const previousDefaultSort=useRef(settings.defaultSort);
  useEffect(()=>{if(previousDefaultSort.current!==settings.defaultSort)setSort(settings.defaultSort);previousDefaultSort.current=settings.defaultSort;},[settings.defaultSort]);

  // Ctrl+F lands here; the flag survives the route change.
  useEffect(() => {
    if (consumeSearchFocus()) {
      searchRef.current?.focus();
    }
  }, []);

  useEffect(() => {
    const handler = () => searchRef.current?.focus();
    window.addEventListener('cinema:focus-library-search', handler);
    return () => window.removeEventListener('cinema:focus-library-search', handler);
  }, []);

  useEffect(() => {
    if (!filtersOpen) return;
    const onKey = (event: globalThis.KeyboardEvent) => {
      if (event.key !== 'Escape' || filterPanel.current?.querySelector('select:open')) return;
      event.stopPropagation();
      setFiltersOpen(false);
      filterAnchor.current?.focus();
    };
    const onOutside = (event: globalThis.PointerEvent) => {
      const target = event.target;
      if (target instanceof Node && !filterPanel.current?.contains(target) && !filterAnchor.current?.contains(target)) setFiltersOpen(false);
    };
    document.addEventListener('keydown', onKey, true);
    document.addEventListener('pointerdown', onOutside);
    return () => {
      document.removeEventListener('keydown', onKey, true);
      document.removeEventListener('pointerdown', onOutside);
    };
  }, [filtersOpen,setFiltersOpen]);

  const years = useAsyncData(() => api.library.years(), [version]);
  const collections = useAsyncData(() => api.collections.list(), [version]);

  const entries = useAsyncData(
    () =>
      api.library.list({
        search: debouncedSearch.trim() || undefined,
        year: year ? Number.parseInt(year, 10) : null,
        watchStatus: status,
        collectionId: collectionId || null,
        sort,
      }),
    [version, debouncedSearch, year, status, collectionId, sort],
  );

  const source=entries.data ?? [];
  const resolvingSeries=useResolveSeries(source);
  const identities=identifySeries(source);
  const seriesOptions=[...new Map([...identities.values()].map(value=>[value.key,value])).values()].sort((a,b)=>a.title.localeCompare(b.title,'zh-CN',{numeric:true}));
  const effectiveSeriesKey=seriesOptions.some(value=>value.key===seriesKey) ? seriesKey : identities.get(seriesAnchor)?.key ?? seriesKey;
  const filtered = source.filter(entry =>
    (!effectiveSeriesKey || identities.get(entry.id)?.key === effectiveSeriesKey) &&
    (media === 'all' || entry.film.mediaType === media) &&
    (!genre || entry.film.genres.includes(genre)) &&
    (!decade || entry.film.year != null && Math.floor(entry.film.year/10)*10 === Number(decade))
  );
  const list=grouped ? groupSeriesEntries(filtered,identities) : filtered;
  const folders=seriesFolders(list),currentFolder=folders.find(folder=>folder.key===folderKey);
  const works=workGroups(filtered),currentWork=works.find(work=>work.key===workKey);
  const visibleList=view==='folders'&&currentFolder?currentFolder.entries:view==='works'&&currentWork?currentWork.episodes:list;
  const hasFilters = Boolean(search || year || status !== 'all' || collectionId || seriesKey || media !== 'all' || genre || decade);
  const compact = settings.posterDensity === 'compact';
  const delayedWallFocus = useDebounced(wallFocus, 125);
  const active = visibleList.find(entry=>entry.film.id===delayedWallFocus) ?? visibleList[0];
  const wallBackground = active ? backdropUrl(active.film) : null;
  const rootWorks = view === 'works' && !currentWork;

  const switchDensity = async () => {
    if (densityBusy) return;
    setDensityBusy(true);
    try {
      const next = await api.settings.update({ posterDensity: compact ? 'comfortable' : 'compact' });
      applySettings(next.settings);
    } catch (cause) {
      toast.error(describeError(cause));
    } finally {
      setDensityBusy(false);
    }
  };

  const posterFrom = (target: EventTarget | null) => target instanceof Element
    ? target.closest<HTMLAnchorElement>('a.poster-card[data-browse-key]') : null;
  const previewPoster = (event: PointerEvent | FocusEvent) => {
    const poster = event.target instanceof Element
      ? event.target.closest<HTMLElement>('[data-preview-film], a.poster-card[data-browse-key]') : null;
    if (!poster) return;
    if (event.type === 'pointerover' && event.relatedTarget instanceof Node && poster.contains(event.relatedTarget)) return;
    setWallFocus(poster.dataset.previewFilm ?? poster.dataset.browseKey?.slice(5));
  };
  const openPosterMenu = (poster: HTMLAnchorElement, x: number, y: number) => {
    const filmId = poster.dataset.browseKey?.slice(5);
    if (filmId) setPosterMenu({ filmId, x, y, element: poster, title: poster.getAttribute('aria-label') ?? '作品操作' });
  };
  const contextMenu = (event: MouseEvent) => {
    const poster = posterFrom(event.target);
    if (!poster) return;
    event.preventDefault();
    openPosterMenu(poster, event.clientX, event.clientY);
  };
  const gridKey = (event: KeyboardEvent<HTMLElement>) => {
    if (event.key === 'ContextMenu' || event.shiftKey && event.key === 'F10') {
      const poster = posterFrom(event.target);
      if (poster) {
        const rect = poster.getBoundingClientRect();
        event.preventDefault();
        openPosterMenu(poster, rect.left + 10, rect.top + 18);
        return;
      }
    }
    handlePosterNavigation(event);
  };

  const clearFilters = () => {
    setSearch('');
    setYear('');
    setStatus('all');
    setCollectionId('');
    setSeriesKey('');setSeriesAnchor('');setGenre('');setDecade('');setMedia('all');
  };

  return (
    <section className="library-stage editorial-library">
      <div className="library-atmosphere"><HeroBackdrop src={wallBackground} /></div>
      <PageHeading className="library-heading" title="影视库" description={<span className="result-count">{entries.loading?'…':`${rootWorks?works.length:visibleList.length} 部`}</span>}><button type="button" className="btn btn-secondary" onClick={onOpenImport}><Icon name="plus" size={14}/>添加作品</button></PageHeading>
      <div className="library-controls" aria-label="影视库浏览工具">
        <div className="search-field glass" data-glass="lightweight">
          <GlassLayers /><span className="search-icon glass-positioned"><Icon name="search" size={16}/></span>
          <input ref={searchRef} className="input" placeholder="搜索标题、原名或笔记…" value={search} onChange={event=>setSearch(event.target.value)} aria-label="搜索影视库"/>
          {search ? <button className="library-search-clear glass-positioned" type="button" aria-label="清空搜索" onClick={()=>{setSearch('');searchRef.current?.focus();}}><Icon name="close" size={13}/></button> : null}
        </div>
        <div ref={viewControl} className="segmented library-view-switch glass" data-glass="clear" data-view={view} role="group" aria-label="影视库视图">
          <GlassLayers />
          <span className="library-view-indicator glass-positioned" aria-hidden="true" />
          {LIBRARY_VIEWS.map(({ key, label }) => (
            <button type="button" key={key} aria-pressed={view === key} onClick={() => chooseLibraryView(key)}><span>{label}</span></button>
          ))}
        </div>
        <div className="library-tools glass" data-glass="lightweight"><GlassLayers />
        <select className="select library-sort" value={sort} onChange={event=>setSort(event.target.value as LibrarySort)} aria-label="排序方式">{SORT_OPTIONS.map(option=><option key={option.value} value={option.value}>{option.label}</option>)}</select>
        <button type="button" className="btn btn-secondary btn-sm" ref={filterAnchor} aria-expanded={filtersOpen} aria-controls="library-filters" onClick={()=>{setFiltersOpen(!filtersOpen);if(!filtersOpen)requestAnimationFrame(()=>filterPanel.current?.querySelector<HTMLSelectElement>("select")?.focus());}}><Icon name="filter" size={14}/>筛选{hasFilters?<span className="filter-indicator" aria-label="已应用筛选"/>:null}</button><LibraryRefreshButton/>
        <button type="button" className="btn btn-secondary btn-sm density-toggle" aria-label="高密度海报" aria-pressed={compact} disabled={densityBusy}
          title={compact ? '切换到舒适浏览' : '切换到高密度海报'} onClick={()=>void switchDensity()}><Icon name="library" size={14} />高密度</button>
        </div>
        <details className="library-organize"><summary className="btn btn-icon" aria-label="整理选项" title="整理选项"><Icon name="more" size={18}/></summary><div className="library-organize-menu glass" data-glass="dark"><GlassLayers /><label><input type="checkbox" checked={infoDock} onChange={event=>{setInfoDock(event.target.checked);try{localStorage.setItem("mycinema.infoDock",String(event.target.checked));}catch{}}}/> 高密度视图显示底部资料</label><button type="button" className="btn btn-ghost" onClick={event=>{setFolderDialog(true);event.currentTarget.closest('details')?.removeAttribute('open');}}>整理系列文件夹</button><label className="row gap-2"><input type="checkbox" aria-label="同系列聚合" checked={grouped} onChange={event=>{setGrouped(event.target.checked);try{localStorage.setItem('mycinema.groupSeries',String(event.target.checked));}catch{}}}/>同系列聚合</label></div></details>
      </div>
      <div className="library-quick" role="group" aria-label="快捷筛选">
        <button type="button" aria-pressed={media==='all'&&status==='all'} onClick={()=>{setMedia('all');setStatus('all');}}>全部</button>
        <button type="button" aria-pressed={media==='movie'} onClick={()=>setMedia(media==='movie'?'all':'movie')}>电影</button>
        <button type="button" aria-pressed={media==='tv'} onClick={()=>setMedia(media==='tv'?'all':'tv')}>剧集</button>
        <button type="button" aria-pressed={status==='want'} onClick={()=>setStatus(status==='want'?'all':'want')}>想看</button>
        <button type="button" aria-pressed={status==='watching'} onClick={()=>setStatus(status==='watching'?'all':'watching')}>观看中</button>
      </div>
      {filterPresence.mounted?<div ref={filterPanel} className="library-filter-panel glass" data-glass="dark" data-state={filterPresence.state} id="library-filters" aria-label="收藏筛选条件"><GlassLayers />
        <label>观看状态<select className="select" value={status} onChange={event=>setStatus(event.target.value as WatchStatus|'all')} aria-label="按观看状态筛选"><option value="all">全部状态</option><option value="want">想看</option><option value="watching">观看中</option><option value="watched">已看完</option><option value="dropped">暂不观看</option></select></label>
        <label>年份<select className="select" value={year} onChange={event=>setYear(event.target.value)} aria-label="按年份筛选"><option value="">全部年份</option>{(years.data??[]).map(value=><option key={value} value={value}>{value}</option>)}</select></label>
        <label>专题<select className="select" value={collectionId} onChange={event=>setCollectionId(event.target.value)} aria-label="按专题筛选"><option value="">全部专题</option>{(collections.data??[]).map(collection=><option key={collection.id} value={collection.id}>{collection.name}</option>)}</select></label>
        <label>系列<select className="select" aria-label="按系列筛选" value={effectiveSeriesKey} onChange={event=>{const key=event.target.value;setSeriesKey(key);setSeriesAnchor(source.find(entry=>identities.get(entry.id)?.key===key)?.id??'');}}><option value="">全部系列</option>{seriesOptions.map(series=><option key={series.key} value={series.key}>{series.title}</option>)}</select></label>
      </div>:null}
      <LibraryRefreshNotice/>{folderDialog?<SeriesFolderDialog entries={source} onClose={()=>setFolderDialog(false)}/>:null}
      {view==='folders'&&currentFolder?<div className="folder-breadcrumb"><button className="link-button" onClick={()=>{folderTarget.current='folder:'+folderKey;setFolderKey('');}}>全部文件夹</button><span className="meta-sep">{folderTitle(currentFolder.title)}</span><span className="meta-sep">{currentFolder.entries.length} 部</span></div>:null}
      {view==='works'&&currentWork?<div className="folder-breadcrumb">
        <button className="link-button" onClick={()=>{folderTarget.current='work:'+workKey;setWorkKey('');}}>全部作品</button>
        <span className="meta-sep">{currentWork.title}</span><span className="meta-sep">{currentWork.episodes.length} 条收藏</span>
      </div>:null}
      {resolvingSeries?<p className="setting-help" role="status">正在补充已有电影的系列信息…</p>:null}
      {hasFilters ? (
        <div className="active-filters">
          {seriesKey ? <span className="chip is-active">系列：{seriesOptions.find(series=>series.key===effectiveSeriesKey)?.title ?? '当前系列'}</span> : null}
          {genre ? <span className="chip is-active">{genre}</span> : null}
          {decade ? <span className="chip is-active">{decade} 年代</span> : null}
          {search ? <span className="chip is-active">搜索：{search}</span> : null}
          {year ? <span className="chip is-active">年份：{year}</span> : null}
          {status !== 'all' ? (
            <span className="chip is-active">
              状态：
              {status === 'want'
                ? '想看'
                : status === 'watching'
                  ? '观看中'
                  : status === 'watched'
                    ? '已看完'
                    : '暂不观看'}
            </span>
          ) : null}
          {collectionId ? (
            <span className="chip is-active">
              专题：{(collections.data ?? []).find((item) => item.id === collectionId)?.name ?? '—'}
            </span>
          ) : null}
          <button type="button" className="link-button" onClick={clearFilters}>
            清除筛选
          </button>
        </div>
      ) : null}

      {entries.loading && !entries.data ? (
        <SkeletonGrid count={12} compact={compact} />
      ) : entries.error ? (
        <ErrorState message={entries.error} onRetry={entries.reload} />
      ) : list.length === 0 ? (
        hasFilters ? (
          <EmptyState
            icon="search"
            title="没有符合条件的作品"
            text="试试更宽泛的关键词，或清除当前筛选条件。"
          >
            <button type="button" className="btn btn-secondary btn-sm" onClick={clearFilters}>
              清除筛选
            </button>
          </EmptyState>
        ) : (
          <EmptyState
            icon="library"
            title="收藏库还是空的"
            text={
              info?.hasMetadataApiKey
                ? '从 TMDB 搜索并导入第一部作品。资料与海报会保存在本机。'
                : info?.metadataCredentialState === 'unreadable' || info?.metadataCredentialState === 'unavailable'
                  ? '已保存的 TMDB API Key 暂时无法读取，请到「设置」重新检查，也可先手动添加作品。'
                  : '可以先手动添加一部作品，或到「设置」配置 TMDB API Key 后在线搜索。'
            }
          >
            <button type="button" className="btn btn-primary btn-sm" onClick={onOpenImport}>
              <Icon name="plus" size={14} />
              添加第一部作品
            </button>
          </EmptyState>
        )
      ) : view==='folders'&&!currentFolder ? (
        <div ref={gridRef} key={`${view}:${folderKey}:${workKey}`} onKeyDown={gridKey} onContextMenu={contextMenu} onFocusCapture={previewPoster} onPointerOver={previewPoster}
          className={`series-folder-grid${compact ? ' is-compact' : ''}`}>{folders.map(folder=>folder.standalone?<PosterCard key={folder.key} entry={folder.entries[0]} compact={compact}/>:<button className="series-folder-card" data-browse-key={`folder:${folder.key}`} data-preview-film={folder.entries[0].film.id} key={folder.key} aria-label={`${folderTitle(folder.title)}，${folder.entries.length} 部作品`} title={compact ? folderTitle(folder.title) : undefined} onClick={()=>{folderTarget.current='folder:'+folder.key;setFolderKey(folder.key);}}>
          <div className="series-folder-art">{folder.entries.slice(0,3).reverse().map((entry,index)=><div key={entry.id} className={`folder-poster folder-poster-${index}`}><PosterImage film={entry.film}/></div>)}</div><strong>{folderTitle(folder.title)}</strong><span className="folder-count">{folder.entries.length} 部作品</span>
        </button>)}</div>
      ) : (
        <div ref={gridRef} key={`${view}:${folderKey}:${workKey}`} onKeyDown={gridKey} onContextMenu={contextMenu} onFocusCapture={previewPoster} onPointerOver={previewPoster}
          className={`poster-grid${compact ? ' is-compact' : ''}`}>
          {rootWorks ? works.map(work => work.episodes.length > 1
            ? <button type="button" className={`poster-card work-card${compact ? ' poster-only' : ''}`}
                key={work.key} data-browse-key={`work:${work.key}`} data-preview-film={work.representative.film.id}
                aria-label={`${work.title}，${work.episodes.length} 条分季收藏`}
                onClick={()=>{folderTarget.current='work:'+work.key;setWorkKey(work.key);}}>
                <div className="poster-frame">
                  <PosterImage film={work.representative.film}/>
                  <span className="work-count">{work.episodes.length} 季</span>
                </div>
                <div className="poster-caption"><div className="poster-title">{work.title}</div>
                  <div className="poster-sub">{work.representative.film.year ?? '剧集'}</div>
                </div>
              </button>
            : <PosterCard key={work.key} entry={work.representative} compact={compact} showStatus={false} />)
            : visibleList.map(entry => <PosterCard key={entry.id} entry={entry} compact={compact} showStatus={false} />)}

        </div>
      )}
      {compact && infoDock && active && list.length ? <aside className="library-focus-dock glass" data-glass="clear" aria-label="当前海报信息">
        <GlassLayers /><strong>{active.film.title}</strong><span>{[active.film.year, active.film.mediaType==='tv'?'剧集':'电影', active.film.genres[0]].filter(Boolean).join(' · ')}</span>
        {active.personalRating!==null?<span>{active.personalRating.toFixed(1)} 分</span>:null}
      </aside> : null}
      {posterMenu ? <PosterMenu anchor={posterMenu} onClose={restore=>{
        setPosterMenu(undefined);
        if(restore)posterMenu.element.focus({preventScroll:true});
      }}/> : null}
    </section>
  );
}
