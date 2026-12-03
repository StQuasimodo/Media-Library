import { GlassLayers } from '../components/Glass';
import {backdropUrl} from '../lib/format';
import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import type { MediaResource, WatchStatus } from '@shared/types';
import { resourceInfoLabels } from '@shared/quarkResource';
import { api, describeError } from '../lib/api';
import { useAppState } from '../lib/appState';
import { useToast } from '../lib/toast';
import { useAsyncData } from '../lib/useAsync';
import { ErrorState, LoadingRow, Segmented } from '../components/primitives';
import { HeroBackdrop } from '../components/HeroBackdrop';
import { ArtworkGallery } from '../components/ArtworkGallery';
import { FilmTitle } from '../components/FilmTitle';
import { ResourceSpecs } from '../components/ResourceSpecs';
import { Track } from '../components/Track';
import { FilmLink } from '../components/BrowseLink';
import { workGroups } from '@shared/workGroups';
import { seriesFolders } from '@shared/franchises';
import { parseTmdbIdentity } from '@shared/tmdbIdentity';
import { Icon } from '../components/icons';
import {
  AVAILABILITY_LABEL,
  WATCH_STATUS_LABEL,
  WATCH_STATUS_OPTIONS,
  formatDate,
  formatDateTime,
  formatBytes,
  formatRating,
  formatRuntime,
  imageUrl,
} from '../lib/format';
import { useCinematicScroll } from '../lib/useCinematicScroll';
import { useBrowseBack } from '../components/BrowseLink';
import { prefersReducedMotion } from '../lib/motion';
import {
  ConfirmRemoveFilmDialog,
  EditEntryDialog,
  EditFilmDialog,
  ManageCollectionsDialog,
  ResourceDeleteDialog,
  ResourceDialog,
} from '../components/FilmDialogs';

export function FilmDetailPage() {
  const back=useBrowseBack('/library','返回影视库');
  const location = useLocation();
  const { filmId } = useParams<{ filmId: string }>();
  const [searchParams] = useSearchParams();
  const { version, invalidate } = useAppState();
  const toast = useToast();
  const navigate = useNavigate();

  const detail = useAsyncData(() => api.library.detail(filmId as string), [filmId, version]);
  const presentation = useAsyncData(async () => filmId
    ? {id:filmId,data:await api.metadata.presentation?.(filmId,true)} : null,[filmId,version]);
  const relatedEntries = useAsyncData(()=>api.library.list({sort:'collected_desc'}),[version]);
  const allCollections = useAsyncData(() => api.collections.list(), [version]);

  const [editFilmOpen, setEditFilmOpen] = useState(false);
  const [artworkKind,setArtworkKind]=useState<'poster'|'backdrop'|'still'|null>(null);
  const [editEntryOpen, setEditEntryOpen] = useState(false);
  const [resourceOpen, setResourceOpen] = useState(false);
  const [cloudLimit,setCloudLimit]=useState(100);
  const [editingResource, setEditingResource] = useState<MediaResource | null>(null);
  const [deletingResource, setDeletingResource] = useState<MediaResource | null>(null);
  const [removeFilmOpen, setRemoveFilmOpen] = useState(false);
  const [collectionsOpen, setCollectionsOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const stageRef = useRef<HTMLElement | null>(null);
  useCinematicScroll(stageRef, detail.data?.film.id);
  const resourcesRef = useRef<HTMLElement | null>(null);

  // Deep link from the home stage's "管理资源" action.
  useEffect(() => {
    if (searchParams.get('panel') !== 'resources') return;
    const node = resourcesRef.current;
    if (!node) return;
    node.scrollIntoView({
      behavior: prefersReducedMotion() ? 'auto' : 'smooth',
      block: 'start',
    });
  }, [searchParams, detail.data]);

  if (!filmId) return null;
  if (!detail.error && detail.data?.film.id !== filmId) {
    const preview:unknown = location.state?.previewBackdrop;
    return <div className="film-detail editorial-detail">
      <section className="film-stage" aria-busy="true">
        <HeroBackdrop src={typeof preview==='string' ? preview : null} />
        <div className="film-stage-scrim" />
        <div className="film-stage-inner"><LoadingRow label="正在读取影视资料…" /></div>
      </section>
    </div>;
  }
  if (detail.error) return <div className="cinema-status"><ErrorState message={detail.error} onRetry={detail.reload} /></div>;
  if (!detail.data) return null;

  const { film, entry, resources, cloudResources } = detail.data;
  const backdrop = backdropUrl(film);
  const extra = presentation.data?.id === film.id ? presentation.data.data : null;
  const seasonWork = film.mediaType==='tv' ? workGroups(relatedEntries.data ?? [])
    .find(work => work.episodes.some(item=>item.film.id===film.id)) : undefined;
  const seasons = seasonWork && seasonWork.episodes.length>1 ? seasonWork.episodes : [];
  const series = seriesFolders(relatedEntries.data ?? [])
    .find(folder => !folder.standalone && folder.entries.some(item=>item.film.id===film.id));
  const related = series?.entries.filter(item => item.film.id!==film.id && !seasons.some(season=>season.id===item.id)) ?? [];
  const identity = film.externalId && film.mediaType === 'tv' ? parseTmdbIdentity(film.externalId,'tv') : null;
  const season = identity ? identity.season ?? 1 : film.mediaType === 'tv' ? film.series?.order ?? null : null;
  const seasonResources = film.mediaType === 'tv' ? cloudResources.filter(file=>season===null||file.season===null||file.season===season) : [];
  const episodeRows = new Map<number,{number:number;title:string;overview:string|null;runtime:number|null}>();
  for (const episode of extra?.episodes ?? []) episodeRows.set(episode.number,episode);
  for (const resource of seasonResources) {
    if (resource.episode!==null && !episodeRows.has(resource.episode)) episodeRows.set(resource.episode,{number:resource.episode,title:`第 ${resource.episode} 集`,overview:null,runtime:null});
  }
  const episodes = [...episodeRows.values()].sort((a,b)=>a.number-b.number);
  const hasCredits = Boolean(extra?.credits.length);
  const jump = (id: string) => document.getElementById(id)?.scrollIntoView({block:'start',behavior:prefersReducedMotion()?'instant':'smooth'});

  const setStatus = async (status: WatchStatus) => {
    try {
      await api.library.updateEntry(entry.id, { watchStatus: status });
      invalidate();
      toast.push(`观看状态已改为「${WATCH_STATUS_LABEL[status]}」`);
    } catch (cause) {
      toast.error(describeError(cause));
    }
  };

  const refreshMetadata = async () => {
    setRefreshing(true);
    try {
      await api.metadata.refresh(film.id);
      invalidate();
      toast.success('已从 TMDB 刷新影视资料，个人数据未改动');
    } catch (cause) {
      toast.error(describeError(cause));
    } finally {
      setRefreshing(false);
    }
  };

  const copyText = async (text: string, label: string) => {
    try {
      await api.resources.copy(text);
      toast.success(`${label}已复制到剪贴板`);
    } catch (cause) {
      toast.error(describeError(cause));
    }
  };

  const openLink = async (url: string) => {
    try {
      await api.resources.open(url);
    } catch (cause) {
      toast.error(describeError(cause));
    }
  };

  const removeFilm = async () => {
    setBusy(true);
    try {
      const result = await api.library.removeFilm(film.id);
      invalidate();
      toast.push(
        result.removedResources > 0
          ? `已移除《${film.title}》及 ${result.removedResources} 条资源记录`
          : `已移除《${film.title}》`,
      );
      navigate('/library');
    } catch (cause) {
      toast.error(describeError(cause));
    } finally {
      setBusy(false);
      setRemoveFilmOpen(false);
    }
  };

  const deleteResource = async () => {
    if (!deletingResource) return;
    setBusy(true);
    try {
      await api.resources.remove(deletingResource.id);
      invalidate();
      toast.push('资源记录已删除');
      setDeletingResource(null);
    } catch (cause) {
      toast.error(describeError(cause));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="film-detail editorial-detail">
      <section ref={stageRef} className={`film-stage${backdrop ? '' : ' no-art'}`}>
        <HeroBackdrop src={backdrop} />
        <div className="film-stage-scrim" />
        <Link to={back.to} onClick={back.onClick} className="stage-back glass" data-glass="clear">
          <GlassLayers /><Icon name="chevronLeft" size={13} /><span>{back.label}</span>
        </Link>

        <div className="film-stage-inner">
          <div className="film-copy">
            <FilmTitle film={film} logoPath={extra?.logoPath} className="film-title" />
            {film.originalTitle && film.originalTitle !== film.title ? <div className="film-original">{film.originalTitle}</div> : null}
            <div className="film-meta">
              {film.year ? <span>{film.year}</span> : null}
              {film.runtime ? <span className="meta-sep">{formatRuntime(film.runtime)}</span> : null}
              {film.genres.length > 0 ? (
                <span className="meta-sep">{film.genres.slice(0, 3).join(' / ')}</span>
              ) : null}
              {entry.personalRating != null ? (
                <span className="meta-sep hero-rating">
                  <Icon name="star" size={12} />
                  {formatRating(entry.personalRating)}
                  <span className="hero-rating-max">/10</span>
                </span>
              ) : null}
            </div>

            <ResourceSpecs detail={detail.data} />
            {film.overview ? <p className="feature-synopsis">{film.overview}</p> : null}
            <div className="film-actions glass" data-glass="clear"><GlassLayers />
              <button type="button" className="btn cinema-primary" onClick={() => resourcesRef.current?.scrollIntoView({ block: 'start', behavior: prefersReducedMotion() ? 'instant' : 'smooth' })}>
                查看播放资源 <Icon name="chevronRight" size={14} />
              </button>
              <button
                type="button"
                className="btn btn-secondary"
                onClick={() => setEditEntryOpen(true)}
              >
                <Icon name="star" size={15} />
                编辑记录
              </button>
              <button
                type="button"
                className="btn btn-secondary"
                onClick={() => setCollectionsOpen(true)}
              >
                <Icon name="layers" size={15} />
                加入专题
              </button>

              <details className="film-tools" onKeyDown={(event) => {
                if (event.key === 'Escape') { event.preventDefault(); event.currentTarget.open = false; event.currentTarget.querySelector('summary')?.focus(); }
              }}>
                <summary>更多操作 <Icon name="chevronRight" size={12} /></summary>
                <div className="film-tools-menu glass" data-glass="dark"><GlassLayers />
                  {film.metadataSource==='tmdb'?<>
                    <button className="btn btn-icon" onClick={()=>setArtworkKind('poster')}>选择海报</button>
                    <button className="btn btn-icon" onClick={()=>setArtworkKind('backdrop')}>选择背景宣传图</button>
                    <button className="btn btn-icon" onClick={()=>setArtworkKind('still')}>在线剧照</button>
                  </>:null}
                  {film.metadataSource === 'tmdb' ? (
                    <button
                      type="button"
                      className="btn btn-icon"
                      title="从 TMDB 刷新资料"
                      aria-label="从 TMDB 刷新资料"
                      onClick={refreshMetadata}
                      disabled={refreshing}
                    >
                      {refreshing ? <span className="spinner" /> : <Icon name="refresh" size={16} />} 刷新资料
                    </button>
                  ) : null}
                  <button
                    type="button"
                    className="btn btn-icon"
                    title="编辑影视资料"
                    aria-label="编辑影视资料"
                    onClick={() => setEditFilmOpen(true)}
                  >
                    <Icon name="edit" size={16} /> 编辑资料
                  </button>
                  <button
                    type="button"
                    className="btn btn-icon"
                    title="从收藏库移除"
                    aria-label="从收藏库移除"
                    onClick={() => setRemoveFilmOpen(true)}
                    style={{ color: 'rgba(226, 119, 111, 0.9)' }}
                  >
                    <Icon name="trash" size={16} /> 移除收藏
                  </button>
                </div>
              </details>
            </div>
          </div>
        </div>
      </section>

      <nav className="film-section-nav" aria-label="这部作品">
        {seasons.length || episodes.length ? <button type="button" className="link-button" onClick={()=>jump('seasons')}>分季与分集</button> : null}
        {related.length ? <button type="button" className="link-button" onClick={()=>jump('related')}>系列作品</button> : null}
        <button type="button" className="link-button" onClick={()=>jump('resources')}>播放资源</button>
        {hasCredits ? <button type="button" className="link-button" onClick={()=>jump('credits')}>演职员</button> : null}
        <button type="button" className="link-button" onClick={()=>jump('record')}>观影记录</button>
      </nav>
      <div className="film-body">
        <div>
          {seasons.length || episodes.length ? <section className="film-section film-chapters" id="seasons">
            <h2>{seasonWork?.title ?? film.series?.title ?? film.title}</h2>
            {seasons.length ? <div className="film-season-links" aria-label="已收藏季度">{seasons.map(item=>{
              const season = item.film.externalId ? parseTmdbIdentity(item.film.externalId,'tv')?.season : item.film.series?.order;
              const label = season === 0 ? '特别篇' : season != null && season > 0 ? `第 ${season} 季` : item.film.title;
              return item.film.id === film.id
                ? <span className="chip is-active" aria-current="page" key={item.id}>{label}</span>
                : <FilmLink className="chip" key={item.id} film={item.film}>{label}</FilmLink>;
            })}</div> : null}
            {episodes.length ? <div className="film-episode-list" aria-label="集数">
              {episodes.map(episode => {
                const linked = seasonResources.find(resource=>resource.episode===episode.number&&resource.active&&resource.present);
                return <details key={episode.number}>
                  <summary><span className="episode-ordinal">{episode.number}</span><strong>{episode.title}</strong>
                    {episode.runtime ? <span>{formatRuntime(episode.runtime)}</span> : null}
                    {linked ? <span className="episode-linked">已关联</span> : null}
                  </summary>
                  {episode.overview ? <p className="prose">{episode.overview}</p> : null}
                  {linked ? <button type="button" className="link-button" onClick={()=>{
                    const index = cloudResources.findIndex(resource=>resource.id===linked.id);
                    if (index >= cloudLimit) setCloudLimit(index+1);
                    requestAnimationFrame(()=>jump('cloud-'+linked.id));
                  }}>查看这一集的资源</button> : <p className="prose dim">这一集暂无关联资源。</p>}
                </details>;
              })}
            </div> : null}
          </section> : null}
          {related.length ? <div id="related" className="film-related">
            <Track title={series?.title ?? '系列作品'}>
              {related.map(item=><div className="track-item" key={item.id}>
                <FilmLink film={item.film} className="film-related-link">
                  {backdropUrl(item.film) ? <img src={backdropUrl(item.film)!} alt="" loading="lazy" /> : <span className="film-related-fallback">{item.film.title}</span>}
                  <strong>{item.film.title}</strong><span>{item.film.year ?? ''}</span>
                </FilmLink>
              </div>)}
            </Track>
          </div> : null}
          <section className="film-section" ref={resourcesRef} id="resources">
            <div className="film-section-head">
              <Icon name="database" size={12} />
              夸克网盘资源
              <span className="spacer" />
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                onClick={() => {
                  setEditingResource(null);
                  setResourceOpen(true);
                }}
              >
                <Icon name="plus" size={13} />
                添加资源
              </button>
            </div>

            {cloudResources.length ? <div className="cloud-resources">
              <p className="prose">已关联 {cloudResources.length} 个云端文件。画质、编码、音轨等来自文件名与目录标记，未读取视频流；文件大小来自目录接口。</p>
              <div className="quark-video-list">{cloudResources.slice(0,cloudLimit).map(resource=><div className="resource-row cloud-resource" key={resource.id} id={`cloud-${resource.id}`}>
                <div className="resource-head"><span className="resource-name">{resource.name}</span>
                  <button type="button" className="link-button" onClick={()=>void copyText(resource.path,'云端路径')}>复制路径</button></div>
                <div className="row gap-2 wrap">
                  <span className="tag">{!resource.active ? '历史连接' : resource.present ? '上次读取时存在' : '当前目录未找到'}</span>
                  {resource.season!==null ? <span className="tag">第 {resource.season} 季</span> : null}
                  {resource.episode!==null ? <span className="tag">第 {resource.episode} 集</span> : null}
                  <span className="setting-help">读取于 {formatDateTime(resource.lastSeenAt)}</span>
                  {resource.size!==null ? <span className="tag">{formatBytes(resource.size)}</span> : null}
                </div><div className="row gap-2 wrap quark-resource-tags" aria-label="文件名识别的资源信息">{resourceInfoLabels(resource.technical).map(value=><span className="tag" key={value}>{value}</span>)}</div><p className="setting-help quark-path">{resource.path}</p>
              </div>)}</div>
              {cloudLimit<cloudResources.length ? <button type="button" className="link-button" onClick={()=>setCloudLimit(cloudLimit+100)}>显示更多文件</button> : null}
              <Link className="link-button" to="/settings#quark">管理目录与匹配</Link>
            </div> : null}
            {resources.length === 0 ? (
              <p className="prose is-empty">
                {cloudResources.length ? '如需保存分享链接、提取码或画质备注，可另行添加分享资源。' : '尚未关联云端文件或分享资源。可在「设置 → 夸克网盘」选择目录并匹配，或手动添加分享链接。'}
              </p>
            ) : (
              resources.map((resource) => (
                <div className="resource-row" key={resource.id}>
                  <div className="resource-head">
                    <span className="resource-name">{resource.resourceName}</span>
                    <span className="spacer" />
                    <span className="resource-actions">
                      <button
                        type="button"
                        className="btn btn-icon"
                        title="复制分享链接"
                        aria-label="复制分享链接"
                        onClick={() => void copyText(resource.shareUrl, '分享链接')}
                      >
                        <Icon name="copy" size={14} />
                      </button>
                      <button
                        type="button"
                        className="btn btn-icon"
                        title="在浏览器中打开"
                        aria-label="在浏览器中打开"
                        onClick={() => void openLink(resource.shareUrl)}
                      >
                        <Icon name="external" size={14} />
                      </button>
                      <button
                        type="button"
                        className="btn btn-icon"
                        title="编辑资源"
                        aria-label="编辑资源"
                        onClick={() => {
                          setEditingResource(resource);
                          setResourceOpen(true);
                        }}
                      >
                        <Icon name="edit" size={14} />
                      </button>
                      <button
                        type="button"
                        className="btn btn-icon"
                        title="删除资源"
                        aria-label="删除资源"
                        onClick={() => setDeletingResource(resource)}
                      >
                        <Icon name="trash" size={14} />
                      </button>
                    </span>
                  </div>

                  <div className="row wrap gap-2">
                    <span className="chip">{AVAILABILITY_LABEL[resource.availabilityStatus]}</span>
                    {resource.qualityLabel ? (
                      <span className="tag">{resource.qualityLabel}</span>
                    ) : null}
                    {resource.versionLabel ? (
                      <span className="tag">{resource.versionLabel}</span>
                    ) : null}
                    {resource.subtitleLabel ? (
                      <span className="tag">{resource.subtitleLabel}</span>
                    ) : null}
                    {resource.audioLabel ? <span className="tag">{resource.audioLabel}</span> : null}
                    {resource.accessCode ? (
                      <button
                        type="button"
                        className="code-chip"
                        title="复制提取码"
                        onClick={() => void copyText(resource.accessCode as string, '提取码')}
                      >
                        <Icon name="key" size={12} />
                        {resource.accessCode}
                      </button>
                    ) : null}
                  </div>

                  <div className="resource-url">{resource.shareUrl}</div>
                  {resource.notes ? <div className="resource-note">{resource.notes}</div> : null}
                </div>
              ))
            )}
          </section>
          {film.overview ? <details className="film-section film-full-synopsis"><summary>完整简介</summary><p className="prose">{film.overview}</p>
            {film.tagline ? <p>{film.tagline}</p> : null}
          </details> : null}
          {hasCredits ? <section className="film-section credits-section" id="credits">
            <h2>演职员</h2>
            <ul className="credit-strip">{extra!.credits.map(person=><li key={`${person.id}:${person.role}`}>
              {imageUrl(person.profilePath) ? <img src={imageUrl(person.profilePath)!} alt="" loading="lazy" /> :
                <span className="credit-placeholder"><Icon name="info" size={18} /></span>}
              <strong>{person.name}</strong><small>{person.role}</small>
            </li>)}</ul>
          </section> : null}
          <section className="film-section personal-section" id="record">
            <div className="film-section-head">
              <Icon name="star" size={12} />
              我的记录
              <span className="spacer" />
              <button type="button" className="link-button" onClick={() => setEditEntryOpen(true)}>
                编辑
              </button>
            </div>
            <div className="film-record">
              <div>
                <div className="record-block-title">收藏理由</div>
                {entry.favoriteReason ? (
                  <p className="prose record-reason">{entry.favoriteReason}</p>
                ) : (
                  <p className="prose is-empty">还没有写下收藏理由。</p>
                )}
              </div>
              <div>
                <div className="record-block-title">个人短评</div>
                {entry.personalReview ? (
                  <p className="quote-block" style={{ borderColor: 'rgba(255,255,255,.14)' }}>
                    {entry.personalReview}
                  </p>
                ) : (
                  <p className="prose is-empty">还没有写下短评。</p>
                )}
              </div>
            </div>
          </section>

        </div>

        <aside className="film-aside">
          <div className="fact-block">
            <div className="fact-title">
              <Icon name="star" size={12} />
              个人评分
            </div>
            {entry.personalRating != null ? (
              <div className="rating-display">
                <span className="rating-big">{formatRating(entry.personalRating)}</span>
                <span className="rating-max">/ 10</span>
              </div>
            ) : (
              <p className="prose is-empty">尚未评分。</p>
            )}
          </div>

          <div className="fact-block">
            <div className="fact-title">
              <Icon name="clock" size={12} />
              观看状态
            </div>
            <Segmented
              ariaLabel="快速修改观看状态"
              value={entry.watchStatus}
              onChange={(value) => void setStatus(value)}
              options={WATCH_STATUS_OPTIONS}
            />
            <dl className="kv" style={{ marginTop: 16 }}>
              <dt>收藏于</dt>
              <dd>{formatDate(entry.collectedAt)}</dd>
              <dt>观看于</dt>
              <dd>{entry.watchedAt ? formatDate(entry.watchedAt) : '—'}</dd>
            </dl>
          </div>

          <div className="fact-block">
            <div className="fact-title">
              <Icon name="layers" size={12} />
              所属专题
              <span className="spacer" />
              <button
                type="button"
                className="link-button"
                onClick={() => setCollectionsOpen(true)}
              >
                管理
              </button>
            </div>
            {detail.data.collections.length === 0 ? (
              <p className="prose is-empty">还没有加入任何专题。</p>
            ) : (
              <div className="tag-row">
                {detail.data.collections.map((collection) => (
                  <Link key={collection.id} to={`/collections/${collection.id}`} className="tag">
                    {collection.name}
                  </Link>
                ))}
              </div>
            )}
          </div>

          <div className="fact-block">
            <div className="fact-title">
              <Icon name="info" size={12} />
              资料信息
            </div>
            <dl className="kv">
              <dt>来源</dt>
              <dd>{film.metadataSource === 'tmdb' ? 'TMDB' : '手动录入'}</dd>
              <dt>TMDB ID</dt>
              <dd>{film.externalId ?? '—'}</dd>
              <dt>原始语言</dt>
              <dd>{film.originalLanguage ?? '—'}</dd>
              <dt>资料更新</dt>
              <dd>{formatDateTime(film.metadataUpdatedAt)}</dd>
              <dt>本地收录</dt>
              <dd>{formatDateTime(film.createdAt)}</dd>
            </dl>
          </div>
        </aside>
      </div>

      {artworkKind?<ArtworkGallery filmId={film.id} kind={artworkKind} onClose={()=>setArtworkKind(null)}/>:null}
      <EditFilmDialog
        open={editFilmOpen}
        film={film}
        onClose={() => setEditFilmOpen(false)}
        onSaved={invalidate}
      />
      <EditEntryDialog
        open={editEntryOpen}
        entry={entry}
        onClose={() => setEditEntryOpen(false)}
        onSaved={invalidate}
      />
      <ResourceDialog
        open={resourceOpen}
        filmId={film.id}
        resource={editingResource}
        onClose={() => setResourceOpen(false)}
        onSaved={invalidate}
      />
      <ManageCollectionsDialog
        open={collectionsOpen}
        entryId={entry.id}
        collections={allCollections.data ?? []}
        memberIds={detail.data.collections.map((collection) => collection.id)}
        onClose={() => setCollectionsOpen(false)}
        onChanged={invalidate}
      />
      <ConfirmRemoveFilmDialog
        open={removeFilmOpen}
        title={film.title}
        resourceCount={resources.length}
        busy={busy}
        onConfirm={() => void removeFilm()}
        onCancel={() => setRemoveFilmOpen(false)}
      />
      <ResourceDeleteDialog
        open={deletingResource !== null}
        name={deletingResource?.resourceName ?? ''}
        busy={busy}
        onConfirm={() => void deleteResource()}
        onCancel={() => setDeletingResource(null)}
      />
    </div>
  );
}
