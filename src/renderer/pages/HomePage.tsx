import { useEffect } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import type { CollectionEntry } from '@shared/types';
import { useBrowseState } from '../lib/useBrowseState';
import { api } from '../lib/api';
import { useAppState } from '../lib/appState';
import { useAsyncData } from '../lib/useAsync';
import { CollectionCard } from '../components/CollectionCard';
import { FocusRail } from '../components/FocusRail';
import { FilmTitle } from '../components/FilmTitle';
import { GlassLayers } from '../components/Glass';
import { HeroBackdrop } from '../components/HeroBackdrop';
import { ResourceSpecs } from '../components/ResourceSpecs';
import { Track } from '../components/Track';
import { ErrorState, PosterCard, SkeletonGrid } from '../components/primitives';
import { Icon } from '../components/icons';
import { backdropUrl, formatRating, formatRuntime, statusLabel } from '../lib/format';

const EMPTY: CollectionEntry[] = [];

function PosterShelf({ title, entries, to }: { title: string; entries: CollectionEntry[]; to: string }) {
  if (!entries.length) return null;
  return <Track title={title} action={<Link className="link-button" to={to}>查看全部 <Icon name="chevronRight" size={13} /></Link>}>
    {entries.map(entry => <div className="track-item" key={entry.id}><PosterCard entry={entry} showStatus={false} /></div>)}
  </Track>;
}

export function HomePage({ onOpenImport }: { onOpenImport: () => void }) {
  const { version } = useAppState();
  const navigate = useNavigate();
  const { data, error, loading, reload } = useAsyncData(() => api.library.home(), [version]);
  const [activeId, setActiveId] = useBrowseState<string | null>('home.activeId',null);
  const railEntries = data?.recent ?? EMPTY;
  const selectedIndex = railEntries.findIndex(entry => entry.id === activeId);
  const activeIndex = selectedIndex >= 0 ? selectedIndex : Math.max(0,railEntries.findIndex(entry => entry.id === data?.featured?.id));
  const focused = railEntries[activeIndex] ?? data?.featured;
  const film = focused?.film;
  const presentation = useAsyncData(async () => film
    ? { id:film.id, data:await api.metadata.presentation?.(film.id,false) } : null, [film?.id,version]);
  const resource = useAsyncData(async () => film ? api.library.detail(film.id) : null,[film?.id,version]);

  useEffect(() => {
    for (const offset of [1,-1]) {
      const entry = railEntries[activeIndex + offset];
      const art = entry && backdropUrl(entry.film);
      if (art) new Image().src = art;
    }
  }, [activeIndex,railEntries]);

  if (loading && !data) return <div className="stack gap-6 home-status"><div className="skeleton" style={{height:440}} /><SkeletonGrid count={6} /></div>;
  if (error && !data) return <div className="home-status"><ErrorState message={error} onRetry={reload} /></div>;
  if (!data) return null;

  const openEntry = (entry: CollectionEntry, section = '') => navigate(`/film/${entry.film.id}${section}`,{
    state:{browseFrom:'/', previewBackdrop:backdropUrl(entry.film)}
  });
  const art = film ? backdropUrl(film) : null;
  const genres = film?.genres.slice(0,3).join(' / ');
  const logo = presentation.data?.id === film?.id ? presentation.data?.data?.logoPath : null;
  return (
    <div className="home editorial-home">
      <section className={`hero-stage${!focused ? ' is-empty' : ''}${!art ? ' no-art' : ''}`} aria-label="精选影视">
        <HeroBackdrop src={art} />
        <div className="hero-stage-scrim" />
        <div className="hero-stage-inner">
          {focused && film ? (
            <div className="hero-copy" key={film.id}>
              <FilmTitle film={film} logoPath={logo} className="hero-title" />
              <div className="hero-meta">
                <span>{film.year ?? (film.mediaType === 'tv' ? '剧集' : '电影')}</span>
                {film.runtime ? <span className="meta-sep">{formatRuntime(film.runtime)}</span> : null}
                {genres ? <span className="meta-sep">{genres}</span> : null}
                {focused.personalRating != null ? <span className="meta-sep hero-rating"><Icon name="star" size={13} />{formatRating(focused.personalRating)}</span> : null}
                {focused.watchStatus === 'watching' ? <span className="meta-sep">{statusLabel(focused.watchStatus)}</span> : null}
              </div>
              <ResourceSpecs detail={resource.data?.film.id === film.id ? resource.data : null} />
              {film.overview || focused.favoriteReason ? <p className="hero-overview">{film.overview ?? focused.favoriteReason}</p> : null}
              <div className="hero-actions glass" data-glass="clear">
                <GlassLayers />
                <button type="button" className="btn btn-primary" onClick={() => openEntry(focused)}>进入这部作品 <Icon name="chevronRight" size={14} /></button>
                <button type="button" className="btn btn-ghost" onClick={() => openEntry(focused,'?panel=resources')}>查看资源</button>
              </div>
            </div>
          ) : (
            <div className="hero-copy hero-copy-empty">
              <h1 className="hero-empty-title serif">为你的电影，<br />留一个安静的位置。</h1>
              <div className="hero-actions">
                <button type="button" className="btn btn-primary" onClick={onOpenImport}><Icon name="plus" size={15} />添加第一部作品</button>
                <Link className="btn btn-secondary" to="/settings#metadata"><Icon name="key" size={15} />配置 TMDB Key</Link>
              </div>
            </div>
          )}
        </div>
      </section>
      {focused ? <>
        <section className="focus-rail-wrap" aria-label="最近收藏">
          <div className="cinema-rail-heading">
            <h2>最近收藏</h2>
            <span className="cinema-rail-position">{activeIndex + 1} / {railEntries.length}</span>
            <Link className="link-button" to="/library">全部收藏 <Icon name="chevronRight" size={13} /></Link>
          </div>
          <FocusRail entries={railEntries} activeIndex={activeIndex} onActivate={index => setActiveId(railEntries[index]?.id ?? null)} onOpen={openEntry} />
        </section>
        <div className="home-curation">
          <PosterShelf title="继续观看" entries={data.continuing ?? []} to="/library?status=watching" />
          <PosterShelf title="接下来看" entries={data.next ?? data.wantEntries} to="/watchlist" />
          <PosterShelf title="高分收藏" entries={data.rated ?? []} to="/library?sort=rating_desc" />
          {data.shelves?.map(shelf => <PosterShelf key={shelf.title} title={shelf.title} entries={shelf.entries}
            to={`/library?${new URLSearchParams(shelf.filter.genre ? {genre:shelf.filter.genre} : {decade:String(shelf.filter.decade)})}`} />)}
          <Track title="专题" action={<Link className="link-button" to="/collections">全部专题</Link>}>
            {data.collections.length ? data.collections.map(item => <div className="track-item is-collection" key={item.id}><CollectionCard collection={item} /></div>)
              : <Link className="link-button" to="/collections">创建第一个专题</Link>}
          </Track>
        </div>
      </> : null}
    </div>
  );
}
