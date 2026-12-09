import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { CinemaApi } from '../../shared/api';
import type {
  CollectionEntry,
  FilmCollection,
  FilmDetail,
  LibrarySort,
  MediaResource,
  MediaType,
  SettingsState,
  WatchStatus,
} from '../../shared/types';
import type { QuarkCloudResource } from '../../shared/quarkSync';
import { folderTitle } from '../../shared/folderTitle';
import { seriesFolders } from '../../shared/franchises';
import { resourceInfoLabels } from '../../shared/quarkResource';
import type { UpdateStatus } from '../../shared/updates';

type TvScreen =
  | 'home'
  | 'library'
  | 'folder'
  | 'collections'
  | 'collection'
  | 'watchlist'
  | 'film'
  | 'settings'
  | 'search'
  | 'media-sources';

interface PageState {
  screen: TvScreen;
  value: string;
}

type TvModal =
  | {
      kind: 'choose';
      title: string;
      options: Array<{ label: string; badge?: string; onSelect: () => void }>;
    }
  | {
      kind: 'confirm';
      title: string;
      message: string;
      confirmLabel?: string;
      onConfirm: () => void;
    }
  | {
      kind: 'rating';
      current: number | null;
      onChoose: (value: number | null) => void;
    }
  | {
      kind: 'edit-entry';
      entry: CollectionEntry;
    }
  | {
      kind: 'edit-film';
      filmId: string | null;
      initial?: FilmDetail['film'];
    }
  | {
      kind: 'edit-collection';
      collection: FilmCollection | null;
    }
  | {
      kind: 'memberships';
      detail: FilmDetail;
      allCollections: FilmCollection[];
    }
  | {
      kind: 'edit-resource';
      filmId: string;
      resource: MediaResource | null;
    }
  | {
      kind: 'input';
      title: string;
      placeholder?: string;
      initial: string;
      onSubmit: (value: string) => void;
    };

interface PlayerState {
  filmTitle: string;
  backdropUrl: string | null;
  file: QuarkCloudResource;
  paused: boolean;
  positionSec: number;
  durationSec: number;
  speed: number;
  audioDelay: number;
  subtitleDelay: number;
  controlsVisible: boolean;
  seekFeedback: string;
}

const IMAGE_BASE = '/__studio/images/';

function imageUrl(path: string | null | undefined): string | null {
  if (!path) return null;
  const clean = path.replace(/^\/+/, '');
  return clean ? `${IMAGE_BASE}${clean}` : null;
}

function getApi(): CinemaApi {
  const api = (window as unknown as { cinema?: CinemaApi }).cinema;
  if (!api) {
    throw new Error('AI Studio 预览桥接未初始化');
  }
  return api;
}

const STATUS_LABELS: Record<WatchStatus, string> = {
  want: '想看',
  watching: '观看中',
  watched: '已看完',
  dropped: '暂不观看',
};

const SORT_LABELS: Record<LibrarySort, string> = {
  collected_desc: '最近收藏',
  collected_asc: '最早收藏',
  title_asc: '标题 A→Z',
  title_desc: '标题 Z→A',
  year_desc: '年份新→旧',
  year_asc: '年份旧→新',
  rating_desc: '评分高→低',
};

function formatMeta(entry: CollectionEntry): string {
  const parts: string[] = [];
  if (entry.film.year) parts.push(String(entry.film.year));
  if (entry.film.runtime && entry.film.runtime > 0) parts.push(`${entry.film.runtime} 分钟`);
  if (entry.personalRating !== null && entry.personalRating !== undefined) {
    parts.push(`★ ${entry.personalRating}`);
  }
  return parts.join('  ·  ');
}

function formatClock(totalSeconds: number): string {
  const clamped = Math.max(0, Math.floor(totalSeconds));
  const h = Math.floor(clamped / 3600);
  const m = Math.floor((clamped % 3600) / 60);
  const s = clamped % 60;
  return `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

function moveSpatialFocus(
  container: HTMLElement | null,
  direction: 'ArrowUp' | 'ArrowDown' | 'ArrowLeft' | 'ArrowRight',
): boolean {
  if (!container) return false;
  const candidates = Array.from(
    container.querySelectorAll<HTMLElement>('[data-tv-focusable="true"]:not([disabled])'),
  ).filter((el) => {
    const rect = el.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0;
  });
  if (candidates.length === 0) return false;

  const active = document.activeElement as HTMLElement | null;
  if (!active || !container.contains(active) || !candidates.includes(active)) {
    candidates[0].focus();
    candidates[0].scrollIntoView({ block: 'nearest', inline: 'nearest' });
    return true;
  }

  const from = active.getBoundingClientRect();
  const fx = from.left + from.width / 2;
  const fy = from.top + from.height / 2;

  let best: HTMLElement | null = null;
  let bestScore = Number.POSITIVE_INFINITY;

  for (const el of candidates) {
    if (el === active) continue;
    const r = el.getBoundingClientRect();
    const tx = r.left + r.width / 2;
    const ty = r.top + r.height / 2;
    const dx = tx - fx;
    const dy = ty - fy;

    if (direction === 'ArrowRight' && dx <= 6) continue;
    if (direction === 'ArrowLeft' && dx >= -6) continue;
    if (direction === 'ArrowDown' && dy <= 6) continue;
    if (direction === 'ArrowUp' && dy >= -6) continue;

    const primary = direction === 'ArrowLeft' || direction === 'ArrowRight' ? Math.abs(dx) : Math.abs(dy);
    const orthogonal = direction === 'ArrowLeft' || direction === 'ArrowRight' ? Math.abs(dy) : Math.abs(dx);
    const score = primary + orthogonal * 2.4;
    if (score < bestScore) {
      bestScore = score;
      best = el;
    }
  }

  if (best) {
    best.focus();
    best.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    return true;
  }
  return false;
}

const TOP_NAV: Array<{ id: TvScreen; label: string }> = [
  { id: 'home', label: '首页' },
  { id: 'library', label: '影视库' },
  { id: 'collections', label: '专题' },
  { id: 'watchlist', label: '想看' },
  { id: 'settings', label: '设置' },
];

export function TvApp() {
  const [page, setPage] = useState<PageState>({ screen: 'home', value: '' });
  const [history, setHistory] = useState<PageState[]>([]);
  const [entries, setEntries] = useState<CollectionEntry[]>([]);
  const [collections, setCollections] = useState<FilmCollection[]>([]);
  const [detail, setDetail] = useState<FilmDetail | null>(null);
  const [settingsState, setSettingsState] = useState<SettingsState | null>(null);
  const [updateStatus, setUpdateStatus] = useState<UpdateStatus | null>(null);

  // Filters & view state mirroring MainActivity.java fields
  const [query, setQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<WatchStatus | ''>('');
  const [yearFilter, setYearFilter] = useState<number>(0);
  const [seriesFilter, setSeriesFilter] = useState('');
  const [sort, setSort] = useState<LibrarySort>('collected_desc');
  const [folderView, setFolderView] = useState(false);
  const [focusedFilmId, setFocusedFilmId] = useState('');
  const [searchQuery, setSearchQuery] = useState('');
  const [searchType, setSearchType] = useState<MediaType>('movie');
  const [recentSearches, setRecentSearches] = useState<string[]>(['盗梦空间', '黑客帝国', '暗黑']);

  // UI overlays & preview controls
  const [busy, setBusy] = useState('');
  const [toast, setToast] = useState('');
  const [modal, setModal] = useState<TvModal | null>(null);
  const [player, setPlayer] = useState<PlayerState | null>(null);
  const [detailScrollProgress, setDetailScrollProgress] = useState(0);
  const [framed720p, setFramed720p] = useState(false);
  const [showDpad, setShowDpad] = useState(false);

  const navHostRef = useRef<HTMLDivElement | null>(null);
  const navBtnRefs = useRef<Record<string, HTMLButtonElement | null>>({});
  const [navCursorStyle, setNavCursorStyle] = useState<{ left: number; width: number }>({ left: 160, width: 76 });
  const viewportRef = useRef<HTMLDivElement | null>(null);
  const modalRef = useRef<HTMLDivElement | null>(null);
  const resourcesHeadingRef = useRef<HTMLHeadingElement | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  const showToast = useCallback((message: string) => {
    setToast(message);
    if (toastTimerRef.current !== null) {
      window.clearTimeout(toastTimerRef.current);
    }
    toastTimerRef.current = window.setTimeout(() => {
      setToast('');
      toastTimerRef.current = null;
    }, 3400);
  }, []);

  const refreshData = useCallback(async () => {
    try {
      const api = getApi();
      const [listData, colData, settingsData, updatesData] = await Promise.all([
        api.library.list({ sort }),
        api.collections.list(),
        api.settings.get(),
        api.updates.status(),
      ]);
      setEntries(listData);
      setCollections(colData);
      setSettingsState(settingsData);
      setUpdateStatus(updatesData);
      setFocusedFilmId((prev) => {
        if (prev && listData.some((item) => item.filmId === prev)) return prev;
        return listData[0]?.filmId ?? '';
      });
    } catch (error) {
      showToast(error instanceof Error ? error.message : '读取预览数据失败');
    }
  }, [sort, showToast]);

  const loadFilmDetail = useCallback(
    async (filmId: string) => {
      try {
        setBusy('读取作品资料…');
        const loaded = await getApi().library.detail(filmId);
        setDetail(loaded);
      } catch (error) {
        showToast(error instanceof Error ? error.message : '无法加载作品详情');
      } finally {
        setBusy('');
      }
    },
    [showToast],
  );

  useEffect(() => {
    void refreshData();
  }, [refreshData]);

  useEffect(() => {
    if (page.screen === 'film' && page.value) {
      setDetailScrollProgress(0);
      void loadFilmDetail(page.value);
    }
  }, [page, loadFilmDetail]);

  const activeNavId: TvScreen = useMemo(() => {
    if (page.screen === 'home') return 'home';
    if (page.screen === 'collections' || page.screen === 'collection') return 'collections';
    if (page.screen === 'watchlist') return 'watchlist';
    if (page.screen === 'settings') return 'settings';
    return 'library';
  }, [page.screen]);

  // Animate top nav sliding cursor matching MainActivity.moveNav()
  useEffect(() => {
    const updateCursor = () => {
      const host = navHostRef.current;
      const btn = navBtnRefs.current[activeNavId];
      if (!host || !btn) return;
      setNavCursorStyle({ left: btn.offsetLeft, width: btn.offsetWidth });
    };
    updateCursor();
    window.addEventListener('resize', updateCursor);
    return () => window.removeEventListener('resize', updateCursor);
  }, [activeNavId, framed720p]);

  const navigateTop = useCallback((screen: TvScreen) => {
    setHistory([]);
    setQuery('');
    setStatusFilter('');
    setSeriesFilter('');
    setYearFilter(0);
    setPage({ screen, value: '' });
  }, []);

  const pushPage = useCallback((screen: TvScreen, value = '') => {
    setPage((prev) => {
      setHistory((stack) => [...stack, prev]);
      return { screen, value };
    });
    if (screen === 'collection') {
      setQuery('');
      setStatusFilter('');
      setSeriesFilter('');
      setYearFilter(0);
    }
  }, []);

  const goBack = useCallback(() => {
    if (modal) {
      setModal(null);
      return;
    }
    if (player) {
      if (player.controlsVisible) {
        setPlayer((prev) => (prev ? { ...prev, controlsVisible: false } : null));
      } else {
        setPlayer((prev) => (prev ? { ...prev, controlsVisible: true } : null));
        setModal({
          kind: 'confirm',
          title: '退出播放？',
          message: '播放器 HUD 预览将返回详情页。真实 LibVLC 播放进度保存在电视本机。',
          confirmLabel: '退出',
          onConfirm: () => setPlayer(null),
        });
      }
      return;
    }
    if (history.length > 0) {
      const next = history[history.length - 1];
      setHistory((stack) => stack.slice(0, -1));
      setPage(next);
      return;
    }
    if (page.screen !== 'home') {
      navigateTop('home');
      return;
    }
    setModal({
      kind: 'confirm',
      title: '退出 My Cinema？',
      message: '在真实 Android TV 上，首页按返回键会询问退出；在浏览器预览中可继续浏览或切换桌面端。',
      confirmLabel: '留在这里',
      onConfirm: () => showToast('已留在 Android TV 预览。'),
    });
  }, [modal, player, history, page.screen, navigateTop, showToast]);

  const openRemoteMenu = useCallback(() => {
    setModal({
      kind: 'choose',
      title: '遥控器快捷操作',
      options: [
        {
          label: '搜索收藏',
          onSelect: () => {
            setModal({
              kind: 'input',
              title: '搜索收藏',
              placeholder: '输入片名或关键词',
              initial: query,
              onSubmit: (term) => {
                setQuery(term.trim());
                if (page.screen !== 'library') navigateTop('library');
              },
            });
          },
        },
        { label: '添加作品', onSelect: () => pushPage('search') },
        {
          label: folderView ? '切换海报墙' : '切换系列文件夹',
          onSelect: () => {
            setFolderView((v) => !v);
            navigateTop('library');
          },
        },
        { label: '媒体源 · 夸克 / WebDAV', onSelect: () => pushPage('media-sources') },
        { label: '设置', onSelect: () => navigateTop('settings') },
      ],
    });
  }, [query, page.screen, folderView, navigateTop, pushPage]);

  // Playback preview clock ticker
  useEffect(() => {
    if (!player || player.paused) return;
    const timer = window.setInterval(() => {
      setPlayer((prev) => {
        if (!prev || prev.paused) return prev;
        const nextPos = Math.min(prev.durationSec, prev.positionSec + prev.speed);
        return { ...prev, positionSec: nextPos };
      });
    }, 1000);
    return () => window.clearInterval(timer);
  }, [player?.paused, player?.speed]);

  // Global keyboard remote handler (D-pad arrows, Enter, Backspace/Esc, M menu)
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement | null;
      const inTextInput =
        target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA') && (target as HTMLInputElement).type !== 'range';

      if (event.key === 'Escape') {
        event.preventDefault();
        goBack();
        return;
      }

      if (inTextInput) return;

      if (event.key === 'Backspace') {
        event.preventDefault();
        goBack();
        return;
      }

      if ((event.key === 'm' || event.key === 'M') && !modal) {
        event.preventDefault();
        if (player) {
          openPlayerOptions();
        } else {
          openRemoteMenu();
        }
        return;
      }

      if (player && !modal) {
        if (event.key === ' ' || event.key === 'Enter') {
          if (target?.tagName !== 'BUTTON') {
            event.preventDefault();
            setPlayer((prev) => (prev ? { ...prev, paused: !prev.paused, controlsVisible: true } : null));
            return;
          }
        }
        if ((event.key === 'ArrowLeft' || event.key === 'ArrowRight') && !player.controlsVisible) {
          event.preventDefault();
          const delta = event.key === 'ArrowLeft' ? -10 : 10;
          setPlayer((prev) =>
            prev
              ? {
                  ...prev,
                  positionSec: Math.max(0, Math.min(prev.durationSec, prev.positionSec + delta)),
                  seekFeedback: `${delta < 0 ? '后退' : '前进'} 10 秒`,
                }
              : null,
          );
          return;
        }
      }

      if (
        event.key === 'ArrowUp' ||
        event.key === 'ArrowDown' ||
        event.key === 'ArrowLeft' ||
        event.key === 'ArrowRight'
      ) {
        event.preventDefault();
        const scope = modal ? modalRef.current : viewportRef.current;
        moveSpatialFocus(scope, event.key);
      }
    };

    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [goBack, modal, player, openRemoteMenu]);

  const openPlayerOptions = useCallback(() => {
    if (!player) return;
    setModal({
      kind: 'choose',
      title: '播放选项',
      options: [
        {
          label: '选择音轨',
          badge: player.file.technical.audioLanguages[0] || '原声',
          onSelect: () => showToast('[AI Studio 浏览器预览模式] 音轨切换由电视端 LibVLC 内核在实机提供。'),
        },
        {
          label: '选择字幕',
          badge: player.file.technical.subtitles[0] || '内嵌字幕',
          onSelect: () => showToast('[AI Studio 浏览器预览模式] 内嵌字幕轨道由电视端 LibVLC 提供。'),
        },
        {
          label: '播放速度',
          badge: `${player.speed}×`,
          onSelect: () =>
            setModal({
              kind: 'choose',
              title: '播放速度',
              options: [0.5, 0.75, 1, 1.25, 1.5, 2].map((rate) => ({
                label: rate === 1 ? '正常 · 1×' : `${rate}×`,
                badge: player.speed === rate ? '当前' : undefined,
                onSelect: () => {
                  setPlayer((prev) => (prev ? { ...prev, speed: rate } : null));
                  showToast(`播放速度已设为 ${rate}×（HUD 预览）`);
                },
              })),
            }),
        },
        {
          label: '播放信息',
          onSelect: () =>
            setModal({
              kind: 'confirm',
              title: '播放信息',
              message: [
                `文件：${player.file.name}`,
                `规格：${resourceInfoLabels(player.file.technical).join(' · ') || '标准视频'}`,
                '解码内核：实机为 VideoLAN LibVLC 3.7.7（当前为浏览器 HUD 仿真预览）',
              ].join('\n'),
              confirmLabel: '完成',
              onConfirm: () => {},
            }),
        },
      ],
    });
  }, [player, showToast]);

  // Derived collections & folders
  const allFolders = useMemo(() => seriesFolders(entries), [entries]);
  const years = useMemo(() => {
    const set = new Set<number>();
    for (const item of entries) {
      if (item.film.year) set.add(item.film.year);
    }
    return [...set].sort((a, b) => b - a);
  }, [entries]);

  const seriesOptions = useMemo(() => {
    const map = new Map<string, string>();
    for (const item of entries) {
      if (item.film.series?.key) {
        map.set(item.film.series.key, folderTitle(item.film.series.title));
      }
    }
    return [...map.entries()];
  }, [entries]);

  const filteredEntries = useMemo(() => {
    const q = query.trim().toLowerCase();
    return entries.filter((item) => {
      if (page.screen === 'watchlist' && item.watchStatus !== 'want') return false;
      if (page.screen === 'collection' && !item.collectionIds.includes(page.value)) return false;
      if (page.screen === 'library' && statusFilter && item.watchStatus !== statusFilter) return false;
      if (yearFilter > 0 && item.film.year !== yearFilter) return false;
      if (seriesFilter && item.film.series?.key !== seriesFilter) return false;
      if (q) {
        const hay = `${item.film.title} ${item.film.originalTitle ?? ''} ${item.film.overview ?? ''}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      return true;
    });
  }, [entries, page.screen, page.value, statusFilter, yearFilter, seriesFilter, query]);

  const activeFolder = useMemo(
    () => (page.screen === 'folder' ? allFolders.find((f) => f.key === page.value) ?? null : null),
    [page.screen, page.value, allFolders],
  );

  const visibleWallEntries = useMemo(() => {
    if (page.screen === 'folder') {
      const folderIds = new Set(activeFolder?.entries.map((e) => e.filmId) ?? []);
      return filteredEntries.filter((e) => folderIds.has(e.filmId));
    }
    return filteredEntries;
  }, [page.screen, activeFolder, filteredEntries]);

  const focusedHomeEntry = useMemo(() => {
    return entries.find((item) => item.filmId === focusedFilmId) ?? entries[0] ?? null;
  }, [entries, focusedFilmId]);

  // Backdrop URL for current screen (home uses focused film, detail uses detail film)
  const activeBackdropUrl = useMemo(() => {
    if (page.screen === 'home') {
      return imageUrl(focusedHomeEntry?.film.backdropPath ?? focusedHomeEntry?.film.posterPath);
    }
    if (page.screen === 'film') {
      return imageUrl(detail?.film.backdropPath ?? detail?.film.posterPath);
    }
    return null;
  }, [page.screen, focusedHomeEntry, detail]);

  const compactWall = settingsState?.settings.posterDensity === 'compact';

  const handleWatchStatusQuick = async (entry: CollectionEntry, nextStatus: WatchStatus) => {
    try {
      await getApi().library.updateEntry(entry.id, { watchStatus: nextStatus });
      await refreshData();
      if (page.screen === 'film' && page.value === entry.filmId) {
        await loadFilmDetail(entry.filmId);
      }
      showToast(`已将《${entry.film.title}》标记为「${STATUS_LABELS[nextStatus]}」。`);
    } catch (error) {
      showToast(error instanceof Error ? error.message : '更新观看状态失败');
    }
  };

  const handleRatingQuick = async (entry: CollectionEntry, rating: number | null) => {
    try {
      await getApi().library.updateEntry(entry.id, { personalRating: rating });
      await refreshData();
      if (page.screen === 'film' && page.value === entry.filmId) {
        await loadFilmDetail(entry.filmId);
      }
      showToast(rating === null ? '已清除个人评分。' : `个人评分已更新为 ${rating.toFixed(1)} 分。`);
    } catch (error) {
      showToast(error instanceof Error ? error.message : '更新评分失败');
    }
  };

  const openSortChooser = () => {
    setModal({
      kind: 'choose',
      title: '排序',
      options: (Object.keys(SORT_LABELS) as LibrarySort[]).map((key) => ({
        label: SORT_LABELS[key],
        badge: sort === key ? '当前' : undefined,
        onSelect: () => setSort(key),
      })),
    });
  };

  const openYearChooser = () => {
    setModal({
      kind: 'choose',
      title: '按年份筛选',
      options: [
        { label: '全部年份', badge: yearFilter === 0 ? '当前' : undefined, onSelect: () => setYearFilter(0) },
        ...years.map((y) => ({
          label: String(y),
          badge: yearFilter === y ? '当前' : undefined,
          onSelect: () => setYearFilter(y),
        })),
      ],
    });
  };

  const openSeriesChooser = () => {
    setModal({
      kind: 'choose',
      title: '按系列筛选',
      options: [
        { label: '全部系列', badge: !seriesFilter ? '当前' : undefined, onSelect: () => setSeriesFilter('') },
        ...seriesOptions.map(([key, title]) => ({
          label: title,
          badge: seriesFilter === key ? '当前' : undefined,
          onSelect: () => setSeriesFilter(key),
        })),
      ],
    });
  };

  const openSearchCollectionChooser = () => {
    setModal({
      kind: 'choose',
      title: '搜索收藏',
      options: [
        {
          label: '按收藏片名选取',
          onSelect: () =>
            setModal({
              kind: 'choose',
              title: '选择收藏片名',
              options: entries.map((item) => ({
                label: item.film.title,
                onSelect: () => setQuery(item.film.title),
              })),
            }),
        },
        {
          label: '输入其他关键词',
          onSelect: () =>
            setModal({
              kind: 'input',
              title: '搜索收藏',
              placeholder: '输入标题、原名或简介关键词',
              initial: query,
              onSubmit: (term) => setQuery(term.trim()),
            }),
        },
        ...(query ? [{ label: '清除搜索', onSelect: () => setQuery('') }] : []),
      ],
    });
  };

  const triggerDpad = (key: 'ArrowUp' | 'ArrowDown' | 'ArrowLeft' | 'ArrowRight' | 'Enter' | 'Escape' | 'M') => {
    if (key === 'Escape') {
      goBack();
      return;
    }
    if (key === 'M') {
      if (player) openPlayerOptions();
      else openRemoteMenu();
      return;
    }
    if (key === 'Enter') {
      const active = document.activeElement as HTMLElement | null;
      if (active && viewportRef.current?.contains(active)) {
        active.click();
      }
      return;
    }
    moveSpatialFocus(modal ? modalRef.current : viewportRef.current, key);
  };

  const renderPosterFallback = (title: string) => <div className="tv-poster-fallback">{title}</div>;

  const renderHome = () => {
    if (entries.length === 0) {
      return (
        <div className="tv-scroll">
          <h1 className="tv-page-title">属于你的私人放映室</h1>
          <p className="tv-subtext tv-subtext--lg">搜索一部作品，开始建立电视上的收藏。</p>
          <div className="tv-row-gap">
            <button
              type="button"
              className="tv-btn tv-btn--surface"
              data-tv-focusable="true"
              onClick={() => pushPage('search')}
            >
              从TMDB添加作品
            </button>
            <button
              type="button"
              className="tv-btn tv-btn--surface"
              data-tv-focusable="true"
              onClick={() => setModal({ kind: 'edit-film', filmId: null })}
            >
              手动添加
            </button>
          </div>
        </div>
      );
    }

    const railItems = entries.slice(0, 24);
    const active = focusedHomeEntry ?? railItems[0];

    return (
      <div className="tv-home">
        <div className="tv-home-rail-label">最近收藏</div>
        <div className="tv-home-rail" role="list" aria-label="最近收藏海报轨道">
          {railItems.map((item) => {
            const poster = imageUrl(item.film.posterPath);
            const isSelected = active?.filmId === item.filmId;
            return (
              <button
                key={item.filmId}
                type="button"
                role="listitem"
                data-tv-focusable="true"
                className={`tv-rail-card ${isSelected ? 'tv-rail-card--active' : ''}`}
                onFocus={() => setFocusedFilmId(item.filmId)}
                onMouseEnter={() => setFocusedFilmId(item.filmId)}
                onClick={() => {
                  setFocusedFilmId(item.filmId);
                  pushPage('film', item.filmId);
                }}
              >
                {poster ? (
                  <img src={poster} alt={item.film.title} referrerPolicy="no-referrer" />
                ) : (
                  renderPosterFallback(item.film.title)
                )}
                <span className="tv-rail-card-label">{item.film.title}</span>
              </button>
            );
          })}
        </div>

        {active && (
          <div className="tv-home-hero">
            <h1 className="tv-home-hero-title">{active.film.title}</h1>
            <p className="tv-home-hero-meta">
              {[formatMeta(active), STATUS_LABELS[active.watchStatus]].filter(Boolean).join('  ·  ')}
            </p>
            {active.film.overview && <p className="tv-home-hero-overview">{active.film.overview}</p>}
            <div>
              <button
                type="button"
                className="tv-btn"
                data-tv-focusable="true"
                onClick={() => pushPage('film', active.filmId)}
              >
                进入这部作品
              </button>
            </div>
          </div>
        )}
      </div>
    );
  };

  const renderWall = () => {
    const isCollection = page.screen === 'collection';
    const isFolder = page.screen === 'folder';
    const currentCollection = isCollection ? collections.find((c) => c.id === page.value) ?? null : null;
    const title = isCollection
      ? currentCollection?.name ?? '专题'
      : isFolder
        ? folderTitle(activeFolder?.title ?? '系列文件夹')
        : '全部收藏';

    const showFolders = folderView && !isFolder && !isCollection && visibleWallEntries.length > 0;
    const groupedFolders = showFolders ? seriesFolders(visibleWallEntries) : [];

    return (
      <div className="tv-home">
        <h1 className="tv-page-title">{title}</h1>
        <div className="tv-tools" role="toolbar" aria-label="影视库操作栏">
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={openSearchCollectionChooser}>
            {query ? `搜索：${query}` : '搜索'}
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() =>
              setModal({
                kind: 'choose',
                title: '观看状态',
                options: [
                  { label: '全部状态', badge: !statusFilter ? '当前' : undefined, onSelect: () => setStatusFilter('') },
                  ...(['want', 'watching', 'watched', 'dropped'] as WatchStatus[]).map((st) => ({
                    label: STATUS_LABELS[st],
                    badge: statusFilter === st ? '当前' : undefined,
                    onSelect: () => setStatusFilter(st),
                  })),
                ],
              })
            }
          >
            {statusFilter ? STATUS_LABELS[statusFilter] : '全部状态'}
          </button>
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={openYearChooser}>
            {yearFilter === 0 ? '全部年份' : String(yearFilter)}
          </button>
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={openSeriesChooser}>
            {seriesFilter ? '切换系列' : '全部系列'}
          </button>
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={openSortChooser}>
            排序
          </button>
          {isCollection && currentCollection && (
            <button
              type="button"
              className="tv-btn"
              data-tv-focusable="true"
              onClick={() => setModal({ kind: 'edit-collection', collection: currentCollection })}
            >
              编辑专题
            </button>
          )}
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() => {
              if (isFolder) {
                setFolderView(false);
                navigateTop('library');
              } else {
                setFolderView((v) => !v);
              }
            }}
          >
            {folderView || isFolder ? '切换海报墙' : '系列文件夹'}
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() =>
              setModal({
                kind: 'choose',
                title: '收藏整理',
                options: [
                  { label: '添加作品', onSelect: () => pushPage('search') },
                  { label: '媒体源 · 夸克 / WebDAV', onSelect: () => pushPage('media-sources') },
                  {
                    label: compactWall ? '切换海报密度：舒适' : '切换海报密度：紧凑',
                    onSelect: async () => {
                      await getApi().settings.update({ posterDensity: compactWall ? 'comfortable' : 'compact' });
                      await refreshData();
                    },
                  },
                ],
              })
            }
          >
            更多操作
          </button>
        </div>

        {showFolders ? (
          <>
            <p className="tv-subtext tv-subtext--sm">
              {groupedFolders.length} 个文件夹与独立作品 · 衍生作品可在桌面端或电视实机整理合并
            </p>
            <div className="tv-scroll">
              <div className="tv-folder-grid">
                {groupedFolders.map((folder) => {
                  const stack = folder.entries.slice(0, 3);
                  return (
                    <button
                      key={folder.key}
                      type="button"
                      className="tv-folder-card"
                      data-tv-focusable="true"
                      onClick={() => {
                        if (folder.standalone) {
                          pushPage('film', folder.entries[0].filmId);
                        } else {
                          pushPage('folder', folder.key);
                        }
                      }}
                    >
                      <div className="tv-folder-stack">
                        {[...stack].reverse().map((entry, idx) => {
                          const layer = stack.length - 1 - idx;
                          const poster = imageUrl(entry.film.posterPath);
                          const rot = layer === 0 ? 0 : layer === 1 ? 5 : -5;
                          return (
                            <div
                              key={entry.filmId}
                              className="tv-folder-cover"
                              style={{
                                left: `${14 + layer * 18}px`,
                                top: `${8 + layer * 4}px`,
                                transform: `rotate(${rot}deg)`,
                              }}
                            >
                              {poster ? (
                                <img src={poster} alt={entry.film.title} referrerPolicy="no-referrer" />
                              ) : (
                                renderPosterFallback(entry.film.title)
                              )}
                            </div>
                          );
                        })}
                      </div>
                      <div className="tv-folder-title">{folderTitle(folder.title)}</div>
                      <div className="tv-folder-meta">
                        {folder.entries.length} 部 · {folder.standalone ? '独立作品' : '打开文件夹'}
                      </div>
                    </button>
                  );
                })}
              </div>
            </div>
          </>
        ) : (
          <>
            <p className="tv-subtext">{visibleWallEntries.length} 部作品</p>
            {visibleWallEntries.length === 0 ? (
              <div className="tv-scroll">
                <p className="tv-subtext tv-subtext--lg">没有符合条件的作品。</p>
                <div className="tv-row-gap">
                  <button
                    type="button"
                    className="tv-btn tv-btn--surface"
                    data-tv-focusable="true"
                    onClick={() => {
                      setQuery('');
                      setStatusFilter('');
                      setSeriesFilter('');
                      setYearFilter(0);
                    }}
                  >
                    清除筛选
                  </button>
                  <button
                    type="button"
                    className="tv-btn tv-btn--surface"
                    data-tv-focusable="true"
                    onClick={() => setModal({ kind: 'edit-film', filmId: null })}
                  >
                    手动添加
                  </button>
                </div>
              </div>
            ) : (
              <div className="tv-scroll">
                <div className={`tv-poster-grid ${compactWall ? 'tv-poster-grid--compact' : ''}`}>
                  {visibleWallEntries.map((item) => {
                    const poster = imageUrl(item.film.posterPath);
                    return (
                      <button
                        key={item.filmId}
                        type="button"
                        className="tv-grid-card"
                        data-tv-focusable="true"
                        onClick={() => {
                          setFocusedFilmId(item.filmId);
                          pushPage('film', item.filmId);
                        }}
                      >
                        <div className="tv-grid-card-art">
                          {poster ? (
                            <img src={poster} alt={item.film.title} referrerPolicy="no-referrer" />
                          ) : (
                            renderPosterFallback(item.film.title)
                          )}
                        </div>
                        <div className="tv-grid-card-title">{item.film.title}</div>
                      </button>
                    );
                  })}
                </div>
              </div>
            )}
          </>
        )}
      </div>
    );
  };

  const renderDetail = () => {
    if (!detail) {
      return (
        <div className="tv-scroll">
          <p className="tv-subtext tv-subtext--lg">正在读取作品详情…</p>
        </div>
      );
    }

    const { film, entry, resources, cloudResources } = detail;
    const poster = imageUrl(film.posterPath);

    return (
      <div
        className="tv-detail-scroll"
        onScroll={(e) => {
          const el = e.currentTarget;
          const heroPx = Math.max(360, el.clientHeight * 0.65);
          setDetailScrollProgress(Math.max(0, Math.min(1, el.scrollTop / heroPx)));
        }}
      >
        <div className="tv-detail-hero">
          <div
            className="tv-detail-header"
            style={{
              transform: `translateY(${Math.round(detailScrollProgress * 22)}px)`,
              opacity: 1 - detailScrollProgress * 0.14,
            }}
          >
            <div className="tv-detail-poster">
              {poster ? (
                <img src={poster} alt={film.title} referrerPolicy="no-referrer" />
              ) : (
                renderPosterFallback(film.title)
              )}
            </div>
            <div className="tv-detail-copy">
              <div className="tv-detail-kicker">{film.mediaType === 'tv' ? 'SERIES' : 'FILM'}</div>
              <h1 className="tv-detail-title">{film.title}</h1>
              {film.originalTitle && <div className="tv-detail-original">{film.originalTitle}</div>}
              <div className="tv-detail-meta">
                {[formatMeta(entry), STATUS_LABELS[entry.watchStatus]].filter(Boolean).join('  ·  ')}
              </div>
              <div className="tv-detail-actions">
                <button
                  type="button"
                  className="tv-btn tv-btn--primary"
                  data-tv-focusable="true"
                  onClick={() => {
                    resourcesHeadingRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
                    resourcesHeadingRef.current?.focus();
                  }}
                >
                  查看资源
                </button>
                <button
                  type="button"
                  className="tv-btn"
                  data-tv-focusable="true"
                  onClick={() => setModal({ kind: 'edit-entry', entry })}
                >
                  编辑观影记录
                </button>
                <button
                  type="button"
                  className="tv-btn"
                  data-tv-focusable="true"
                  onClick={() => setModal({ kind: 'memberships', detail, allCollections: collections })}
                >
                  加入专题
                </button>
                <button
                  type="button"
                  className="tv-btn"
                  data-tv-focusable="true"
                  onClick={() =>
                    setModal({
                      kind: 'choose',
                      title: '作品操作',
                      options: [
                        { label: '编辑影视资料', onSelect: () => setModal({ kind: 'edit-film', filmId: film.id, initial: film }) },
                        {
                          label: '刷新TMDB资料',
                          onSelect: () => showToast('[AI Studio 浏览器预览模式] 在线 TMDB 刷新需在实机配置 API Key。'),
                        },
                        {
                          label: '移除收藏',
                          onSelect: () =>
                            setModal({
                              kind: 'confirm',
                              title: `移除《${film.title}》？`,
                              message: '本次预览会话中的个人记录与资源记录会同时移除。',
                              confirmLabel: '确认移除',
                              onConfirm: async () => {
                                await getApi().library.removeFilm(film.id);
                                await refreshData();
                                goBack();
                                showToast(`已移除《${film.title}》。`);
                              },
                            }),
                        },
                      ],
                    })
                  }
                >
                  更多操作
                </button>
              </div>
            </div>
          </div>
        </div>

        <div className="tv-detail-content">
          <div className="tv-row-gap">
            <button
              type="button"
              className="tv-btn"
              data-tv-focusable="true"
              onClick={() =>
                setModal({
                  kind: 'choose',
                  title: '快速设置观看状态',
                  options: (['want', 'watching', 'watched', 'dropped'] as WatchStatus[]).map((st) => ({
                    label: STATUS_LABELS[st],
                    badge: entry.watchStatus === st ? '当前' : undefined,
                    onSelect: () => void handleWatchStatusQuick(entry, st),
                  })),
                })
              }
            >
              观看状态：{STATUS_LABELS[entry.watchStatus]}
            </button>
            <button
              type="button"
              className="tv-btn"
              data-tv-focusable="true"
              onClick={() =>
                setModal({
                  kind: 'rating',
                  current: entry.personalRating,
                  onChoose: (val) => void handleRatingQuick(entry, val),
                })
              }
            >
              个人评分：{entry.personalRating === null ? '未评分' : `${entry.personalRating} 分`}
            </button>
          </div>

          {entry.favoriteReason && <p className="tv-quote">“{entry.favoriteReason}”</p>}

          <h2 className="tv-section-title">关于这部作品</h2>
          <p className="tv-subtext tv-subtext--lg">{film.overview || '暂无简介。'}</p>

          {entry.personalReview && (
            <>
              <h2 className="tv-section-title">我的短评</h2>
              <p className="tv-subtext tv-subtext--lg" style={{ color: 'var(--tv-primary)' }}>
                {entry.personalReview}
              </p>
            </>
          )}

          {cloudResources.length > 0 && (
            <>
              <h2 className="tv-section-title">播放资源</h2>
              <div className="tv-stack-gap">
                {cloudResources.map((file) => (
                  <button
                    key={file.fileId}
                    type="button"
                    className="tv-btn"
                    data-tv-focusable="true"
                    onClick={() =>
                      setPlayer({
                        filmTitle: film.title,
                        backdropUrl: imageUrl(film.backdropPath ?? film.posterPath),
                        file,
                        paused: false,
                        positionSec: 125,
                        durationSec: (film.runtime ?? 120) * 60,
                        speed: 1,
                        audioDelay: 0,
                        subtitleDelay: 0,
                        controlsVisible: true,
                        seekFeedback: '',
                      })
                    }
                  >
                    播放  {file.name}  {resourceInfoLabels(file.technical).join(' · ')}
                  </button>
                ))}
              </div>
            </>
          )}

          <div className="tv-row-gap" style={{ marginTop: 14 }}>
            <button
              type="button"
              className="tv-btn"
              data-tv-focusable="true"
              onClick={() => pushPage('media-sources')}
            >
              关联夸克 / WebDAV 文件
            </button>
          </div>

          <h2
            ref={resourcesHeadingRef}
            tabIndex={-1}
            className="tv-section-title"
            data-tv-focusable="true"
          >
            夸克资源记录
          </h2>
          <div className="tv-stack-gap">
            {resources.length === 0 ? (
              <p className="tv-subtext">暂无手工夸克分享记录。</p>
            ) : (
              resources.map((res) => (
                <button
                  key={res.id}
                  type="button"
                  className="tv-btn"
                  data-tv-focusable="true"
                  onClick={() =>
                    setModal({
                      kind: 'choose',
                      title: '资源记录',
                      options: [
                        {
                          label: '查看与编辑',
                          onSelect: () => setModal({ kind: 'edit-resource', filmId: film.id, resource: res }),
                        },
                        {
                          label: '打开分享页面',
                          onSelect: () => showToast(`[AI Studio 浏览器预览模式] 样本分享链接（不跳转外部）：${res.shareUrl}`),
                        },
                        {
                          label: '删除记录',
                          onSelect: () =>
                            setModal({
                              kind: 'confirm',
                              title: '删除资源记录？',
                              message: '作品会保留。',
                              confirmLabel: '确认删除',
                              onConfirm: async () => {
                                await getApi().resources.remove(res.id);
                                await loadFilmDetail(film.id);
                                showToast('资源记录已删除。');
                              },
                            }),
                        },
                      ],
                    })
                  }
                >
                  {[res.resourceName, res.qualityLabel, res.versionLabel].filter(Boolean).join('  ')}
                </button>
              ))
            )}
            <button
              type="button"
              className="tv-btn"
              data-tv-focusable="true"
              onClick={() => setModal({ kind: 'edit-resource', filmId: film.id, resource: null })}
            >
              添加资源记录
            </button>
          </div>
        </div>
      </div>
    );
  };

  const renderCollections = () => (
    <div className="tv-scroll">
      <h1 className="tv-page-title">自定义专题</h1>
      <button
        type="button"
        className="tv-btn"
        data-tv-focusable="true"
        onClick={() => setModal({ kind: 'edit-collection', collection: null })}
      >
        创建专题
      </button>

      {collections.length === 0 ? (
        <p className="tv-subtext tv-subtext--lg">把值得放在一起的作品，编成自己的专题。</p>
      ) : (
        collections.map((group) => {
          const members = entries.filter((e) => e.collectionIds.includes(group.id));
          const posters = members.slice(0, 4).map((m) => ({ id: m.filmId, title: m.film.title, url: imageUrl(m.film.posterPath) }));
          return (
            <div key={group.id} className="tv-collection-row">
              <div className="tv-collection-strip">
                {posters.length === 0 ? (
                  <div className="tv-collection-empty-strip">等待第一部作品</div>
                ) : (
                  posters.map((p) =>
                    p.url ? (
                      <img key={p.id} src={p.url} alt={p.title} referrerPolicy="no-referrer" />
                    ) : (
                      <div key={p.id} style={{ width: 64, height: 96 }}>
                        {renderPosterFallback(p.title)}
                      </div>
                    ),
                  )
                )}
              </div>
              <div className="tv-collection-copy">
                <button
                  type="button"
                  className="tv-btn tv-collection-name-btn"
                  data-tv-focusable="true"
                  onClick={() => pushPage('collection', group.id)}
                >
                  {group.name}
                </button>
                {group.description && <p className="tv-subtext tv-subtext--lg">{group.description}</p>}
                <p className="tv-subtext">{members.length} 部作品</p>
              </div>
            </div>
          );
        })
      )}
    </div>
  );

  const renderWatchlist = () => {
    const wantItems = filteredEntries;
    return (
      <div className="tv-home">
        <h1 className="tv-page-title">想看清单</h1>
        <div className="tv-tools">
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={openSearchCollectionChooser}>
            {query ? `搜索：${query}` : '搜索'}
          </button>
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={openSortChooser}>
            排序
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() =>
              setModal({
                kind: 'choose',
                title: '筛选',
                options: [
                  { label: '年份', onSelect: openYearChooser },
                  { label: '系列', onSelect: openSeriesChooser },
                  {
                    label: '清除筛选',
                    onSelect: () => {
                      setQuery('');
                      setYearFilter(0);
                      setSeriesFilter('');
                    },
                  },
                ],
              })
            }
          >
            筛选
          </button>
        </div>
        <p className="tv-subtext tv-subtext--lg">{wantItems.length} 部作品，留给下一次观影。</p>

        {wantItems.length === 0 ? (
          <div className="tv-scroll">
            <p className="tv-subtext tv-subtext--lg">想看的作品会出现在这里。</p>
            <button type="button" className="tv-btn" data-tv-focusable="true" onClick={() => navigateTop('library')}>
              浏览影视库
            </button>
          </div>
        ) : (
          <div className="tv-scroll">
            <div className="tv-watch-list">
              {wantItems.map((item, idx) => {
                const poster = imageUrl(item.film.posterPath);
                return (
                  <div key={item.filmId} className="tv-watch-row">
                    <div className="tv-watch-num">{String(idx + 1).padStart(2, '0')}</div>
                    <div className="tv-watch-thumb">
                      {poster ? (
                        <img src={poster} alt={item.film.title} referrerPolicy="no-referrer" />
                      ) : (
                        renderPosterFallback(item.film.title)
                      )}
                    </div>
                    <div className="tv-watch-main">
                      <button
                        type="button"
                        className="tv-btn tv-watch-title-btn"
                        data-tv-focusable="true"
                        onClick={() => {
                          setFocusedFilmId(item.filmId);
                          pushPage('film', item.filmId);
                        }}
                      >
                        {item.film.title}
                      </button>
                      <div className="tv-watch-meta">
                        {[item.film.year ? String(item.film.year) : '', item.film.mediaType === 'tv' ? '剧集' : '电影']
                          .filter(Boolean)
                          .join('  ')}
                      </div>
                    </div>
                    <div className="tv-watch-actions">
                      <button
                        type="button"
                        className="tv-btn"
                        data-tv-focusable="true"
                        onClick={() => void handleWatchStatusQuick(item, 'watching')}
                      >
                        标记在看
                      </button>
                      <button
                        type="button"
                        className="tv-btn"
                        data-tv-focusable="true"
                        onClick={() => void handleWatchStatusQuick(item, 'watched')}
                      >
                        已看完
                      </button>
                    </div>
                  </div>
                );
              })}
            </div>
          </div>
        )}
      </div>
    );
  };

  const renderSettings = () => {
    const lang = settingsState?.settings.metadataLanguage ?? 'zh-CN';
    const automatic = updateStatus?.preferences.automatic ?? true;
    const mirror = updateStatus?.preferences.mirror ?? 'auto';
    const sourceLabel =
      mirror === ''
        ? '仅GitHub'
        : mirror === 'auto'
          ? 'GitHub优先 · 自动镜像回退'
          : '自定义镜像';

    return (
      <div className="tv-scroll">
        <h1 className="tv-page-title">放映室设置</h1>
        <div className="tv-settings-list">
          <h2 className="tv-section-title">应用更新</h2>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() => showToast('[AI Studio 浏览器预览模式] 应用内更新检查与 APK 安装仅在真实 Android TV 上可用。')}
          >
            检查更新
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={async () => {
              const next = await getApi().updates.configure({ automatic: !automatic });
              setUpdateStatus(next);
            }}
          >
            {automatic ? '自动检查更新：开启' : '自动检查更新：关闭'}
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() =>
              setModal({
                kind: 'choose',
                title: '更新下载来源 · GitHub优先',
                options: [
                  {
                    label: '自动回退（推荐）',
                    onSelect: async () => setUpdateStatus(await getApi().updates.configure({ mirror: 'auto' })),
                  },
                  {
                    label: '仅GitHub',
                    onSelect: async () => setUpdateStatus(await getApi().updates.configure({ mirror: '' })),
                  },
                ],
              })
            }
          >
            更新来源：{sourceLabel}
          </button>
          <p className="tv-subtext tv-subtext--sm">
            GitHub不可用时使用配置的镜像；安装包须通过更新清单签名、文件哈希与应用身份校验。
          </p>

          <div className="tv-settings-divider" />
          <h2 className="tv-section-title">电视本地收藏 · 独立管理</h2>
          <p className="tv-subtext">
            AI Studio 浏览器预览（对应 Android TV 0.3.0-alpha.11 / API 21+） · 共享本会话隔离 SQLite 样本库
          </p>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() => showToast('[AI Studio 浏览器预览模式] 电视端 Android Keystore 加密保存 TMDB Key 仅在实机可用。')}
          >
            配置TMDB API Key（预览模式已降级）
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={async () => {
              await getApi().settings.update({ posterDensity: compactWall ? 'comfortable' : 'compact' });
              await refreshData();
            }}
          >
            海报密度：{compactWall ? '紧凑' : '舒适'}
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={async () => {
              await getApi().settings.update({ metadataLanguage: lang === 'zh-CN' ? 'en-US' : 'zh-CN' });
              await refreshData();
            }}
          >
            资料语言：{lang === 'zh-CN' ? '简体中文' : 'English'}
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() => pushPage('media-sources')}
          >
            媒体源 · 夸克 / WebDAV
          </button>

          <div className="tv-settings-divider" />
          <h2 className="tv-section-title">收藏与备份</h2>
          <p className="tv-subtext">
            备份包含收藏、媒体关联、原文件与云端播放进度，不包含图片缓存与账号登录信息。换机后需重新连接媒体源。
          </p>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={async () => {
              try {
                const res = await getApi().data.createBackup();
                showToast(`已创建预览临时备份（${Math.round(res.bytes / 1024)} KB），会话结束自动清理。`);
              } catch (error) {
                showToast(error instanceof Error ? error.message : '备份失败');
              }
            }}
          >
            创建本机备份
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() => showToast('[AI Studio 浏览器预览模式] 补全收藏图片需在电视端配置 TMDB Key 后在线请求。')}
          >
            补全收藏图片
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() => showToast('[AI Studio 浏览器预览模式] 导出/恢复系统文件选择器（SAF / 下载目录）仅在 Android TV 实机可用。')}
          >
            导出备份文件 / 从备份文件恢复
          </button>

          <p className="tv-subtext" style={{ marginTop: 12 }}>
            使用方向键（↑ ↓ ← →）浏览，Enter 确认，Esc/Backspace 返回，M 打开遥控器快捷菜单。
          </p>
          <p className="tv-subtext tv-subtext--sm">影视资料与图片来自TMDB。本产品未获得TMDB认可或认证。</p>
        </div>
      </div>
    );
  };

  const renderSearch = () => (
    <div className="tv-scroll">
      <h1 className="tv-page-title">发现下一部收藏</h1>
      <div style={{ maxWidth: 680 }}>
        <input
          className="tv-input"
          value={searchQuery}
          onChange={(e) => setSearchQuery(e.target.value)}
          placeholder="输入片名或剧名"
          aria-label="输入片名或剧名"
        />
        <div className="tv-row-gap" style={{ marginTop: 10 }}>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() => setSearchType((t) => (t === 'tv' ? 'movie' : 'tv'))}
          >
            {searchType === 'tv' ? '类型：剧集' : '类型：电影'}
          </button>
          <button
            type="button"
            className="tv-btn tv-btn--primary"
            data-tv-focusable="true"
            onClick={() => {
              const term = searchQuery.trim();
              if (!term) {
                showToast('请输入1至120字的片名。');
                return;
              }
              setRecentSearches((prev) => [term, ...prev.filter((item) => item !== term)].slice(0, 8));
              showToast('[AI Studio 浏览器预览模式] 在线 TMDB 搜索已降级，可使用「手动添加」测试完整建档流程。');
            }}
          >
            搜索
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() => setModal({ kind: 'edit-film', filmId: null })}
          >
            手动添加
          </button>
        </div>

        <div className="tv-row-gap">
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() =>
              setModal({
                kind: 'choose',
                title: '最近搜索',
                options: recentSearches.map((term) => ({
                  label: term,
                  onSelect: () => setSearchQuery(term),
                })),
              })
            }
          >
            最近搜索
          </button>
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() =>
              setModal({
                kind: 'choose',
                title: '选择已有片名搜索资料',
                options: entries.map((item) => ({
                  label: item.film.originalTitle || item.film.title,
                  onSelect: () => setSearchQuery(item.film.originalTitle || item.film.title),
                })),
              })
            }
          >
            按收藏片名搜索
          </button>
        </div>
        <p className="tv-subtext tv-subtext--sm">
          方向键选择，确认键操作；预览模式不携带真实 TMDB Key，可通过「手动添加」将作品写入本会话样本库。
        </p>
      </div>
    </div>
  );

  const renderMediaSources = () => (
    <div className="tv-scroll">
      <h1 className="tv-page-title">媒体源</h1>
      <div className="tv-settings-list">
        <p className="tv-subtext tv-subtext--lg">
          选择夸克文件夹，电视会自动转换为本机WebDAV影视源并内置播放。无需NAS或电脑。
        </p>
        <p className="tv-subtext">
          [AI Studio 浏览器预览模式] 夸克网页授权、电视本机 WebDAV 服务与 LibVLC 硬件解码仅在真实 Android TV APK 上运行；下方保留交互入口与开源说明。
        </p>
        <button
          type="button"
          className="tv-btn tv-btn--surface"
          data-tv-focusable="true"
          onClick={() => showToast('[AI Studio 浏览器预览模式] 夸克账号 WebView 登录仅在 Android TV 实机可用。')}
        >
          连接夸克账号，生成WebDAV影视源
        </button>
        <button
          type="button"
          className="tv-btn tv-btn--surface"
          data-tv-focusable="true"
          onClick={() => showToast('[AI Studio 浏览器预览模式] 外部 WebDAV 连接验证仅在 Android TV 实机可用。')}
        >
          连接其他WebDAV服务（可选）
        </button>
        <p className="tv-subtext tv-subtext--sm" style={{ marginTop: 12 }}>
          内置播放使用VideoLAN LibVLC 3.7.7（LGPL-2.1）。
        </p>
        <button
          type="button"
          className="tv-btn tv-btn--surface"
          data-tv-focusable="true"
          onClick={() =>
            setModal({
              kind: 'confirm',
              title: 'VideoLAN LibVLC / OkHttp',
              message:
                'LibVLC 3.7.7 · LGPL-2.1\nhttps://code.videolan.org/videolan/vlc\nhttps://code.videolan.org/videolan/vlc-android\n\nOkHttp 3.12.13 / Okio · Apache-2.0\nhttps://github.com/square/okhttp',
              confirmLabel: '关闭',
              onConfirm: () => {},
            })
          }
        >
          开源许可与源码
        </button>
        <button type="button" className="tv-btn tv-btn--surface" data-tv-focusable="true" onClick={goBack}>
          返回收藏
        </button>
      </div>
    </div>
  );

  return (
    <div className="tv-shell">
      <div className="tv-stage-wrap">
        <div
          ref={viewportRef}
          className={`tv-viewport ${framed720p ? 'tv-viewport--720p' : ''}`}
          role="application"
          aria-label="My Cinema Android TV 预览"
        >
          {/* Full-bleed backdrop + blurred scroll layer matching MainActivity.java */}
          {activeBackdropUrl && (
            <>
              <div
                className="tv-backdrop-layer"
                style={{
                  backgroundImage: `url(${activeBackdropUrl})`,
                  transform:
                    page.screen === 'film'
                      ? `translateY(${Math.round(-24 * detailScrollProgress)}px) scale(${1.02 + 0.08 * detailScrollProgress})`
                      : undefined,
                }}
              />
              {page.screen === 'film' && (
                <div
                  className="tv-backdrop-blur"
                  style={{
                    backgroundImage: `url(${activeBackdropUrl})`,
                    opacity: detailScrollProgress,
                    transform: `translateY(${Math.round(-24 * detailScrollProgress)}px) scale(${1.02 + 0.08 * detailScrollProgress})`,
                  }}
                />
              )}
            </>
          )}
          <div
            className={`tv-backdrop-shade ${
              page.screen === 'film' ? 'tv-backdrop-shade--film' : 'tv-backdrop-shade--home'
            }`}
          />
          {page.screen === 'film' && (
            <div className="tv-backdrop-dim" style={{ opacity: 0.68 * detailScrollProgress }} />
          )}

          <div className="tv-chrome">
            <header className="tv-nav-host" ref={navHostRef}>
              <div
                className="tv-nav-cursor"
                style={{
                  transform: `translateX(${navCursorStyle.left}px)`,
                  width: `${navCursorStyle.width}px`,
                }}
              />
              <nav className="tv-nav-row" aria-label="电视端主导航">
                <div className="tv-brand">My Cinema</div>
                {TOP_NAV.map((item) => (
                  <button
                    key={item.id}
                    ref={(el) => {
                      navBtnRefs.current[item.id] = el;
                    }}
                    type="button"
                    className="tv-nav-btn"
                    data-tv-focusable="true"
                    aria-current={activeNavId === item.id ? 'page' : undefined}
                    onClick={() => navigateTop(item.id)}
                  >
                    {item.label}
                  </button>
                ))}
                <div className="tv-nav-busy">{busy}</div>
              </nav>
            </header>

            <main key={`${page.screen}:${page.value}`} className="tv-body">
              {page.screen === 'home' && renderHome()}
              {(page.screen === 'library' || page.screen === 'collection' || page.screen === 'folder') && renderWall()}
              {page.screen === 'film' && renderDetail()}
              {page.screen === 'collections' && renderCollections()}
              {page.screen === 'watchlist' && renderWatchlist()}
              {page.screen === 'settings' && renderSettings()}
              {page.screen === 'search' && renderSearch()}
              {page.screen === 'media-sources' && renderMediaSources()}
            </main>
          </div>

          {/* TV Player HUD Preview overlay */}
          {player && (
            <div className="tv-player" role="region" aria-label="电视端播放器界面预览">
              {player.backdropUrl && (
                <div className="tv-player-frame" style={{ backgroundImage: `url(${player.backdropUrl})` }} />
              )}
              <div className="tv-player-notice">
                [AI Studio 浏览器预览模式] 电视端播放器 HUD 交互预览 — 真实视频解码（VideoLAN LibVLC 3.7.7）与夸克流媒体取流仅在 Android TV APK 中运行。
              </div>
              {player.seekFeedback && <div className="tv-player-seek-toast">{player.seekFeedback}</div>}
              {player.controlsVisible && (
                <div className="tv-player-controls">
                  <div className="tv-player-title">{player.file.name}</div>
                  <div className="tv-player-time">
                    {formatClock(player.positionSec)} / {formatClock(player.durationSec)}
                  </div>
                  <input
                    type="range"
                    className="tv-player-range"
                    min={0}
                    max={Math.max(1, player.durationSec)}
                    value={Math.floor(player.positionSec)}
                    aria-label="播放时间轴"
                    onChange={(e) =>
                      setPlayer((prev) => (prev ? { ...prev, positionSec: Number(e.target.value) } : null))
                    }
                  />
                  <div className="tv-player-status">
                    {player.paused ? '已暂停 · ' : ''}左右键定位   确认键暂停/播放   菜单键选择音轨与字幕
                  </div>
                  <div className="tv-row-gap">
                    <button
                      type="button"
                      className="tv-btn"
                      data-tv-focusable="true"
                      onClick={() => setPlayer((prev) => (prev ? { ...prev, paused: !prev.paused } : null))}
                    >
                      {player.paused ? '继续播放' : '暂停 / 播放'}
                    </button>
                    <button
                      type="button"
                      className="tv-btn"
                      data-tv-focusable="true"
                      onClick={() =>
                        setPlayer((prev) =>
                          prev ? { ...prev, positionSec: Math.max(0, prev.positionSec - 10) } : null,
                        )
                      }
                    >
                      后退10秒
                    </button>
                    <button
                      type="button"
                      className="tv-btn"
                      data-tv-focusable="true"
                      onClick={() =>
                        setPlayer((prev) =>
                          prev ? { ...prev, positionSec: Math.min(prev.durationSec, prev.positionSec + 10) } : null,
                        )
                      }
                    >
                      前进10秒
                    </button>
                    <button type="button" className="tv-btn" data-tv-focusable="true" onClick={openPlayerOptions}>
                      音轨 / 字幕
                    </button>
                    <button
                      type="button"
                      className="tv-btn"
                      data-tv-focusable="true"
                      onClick={() => showToast('[AI Studio 浏览器预览模式] 已模拟重新连接媒体源。')}
                    >
                      重新连接
                    </button>
                    <button
                      type="button"
                      className="tv-btn"
                      data-tv-focusable="true"
                      onClick={() => setPlayer(null)}
                    >
                      退出播放
                    </button>
                  </div>
                </div>
              )}
            </div>
          )}

          {/* Native-style AlertDialog Modal */}
          {modal && (
            <div className="tv-modal-backdrop" onClick={() => setModal(null)}>
              <div
                ref={modalRef}
                className="tv-modal"
                role="dialog"
                aria-modal="true"
                aria-label={modal.kind === 'rating' ? '选择个人评分' : modal.kind === 'edit-entry' ? '观影记录' : modal.kind === 'edit-film' ? (modal.filmId ? '编辑影视资料' : '手动添加') : modal.kind === 'edit-collection' ? (modal.collection ? '编辑专题' : '创建专题') : modal.kind === 'memberships' ? '加入专题' : modal.kind === 'edit-resource' ? '夸克资源记录' : modal.title}
                onClick={(e) => e.stopPropagation()}
              >
                <TvModalContent
                  modal={modal}
                  onClose={() => setModal(null)}
                  onRefresh={async (reloadFilmId) => {
                    await refreshData();
                    if (reloadFilmId) await loadFilmDetail(reloadFilmId);
                  }}
                  onCreatedFilm={(filmId) => {
                    setFocusedFilmId(filmId);
                    pushPage('film', filmId);
                  }}
                  onToast={showToast}
                />
              </div>
            </div>
          )}

          {toast && (
            <div className="tv-toast" role="status">
              {toast}
            </div>
          )}
        </div>

        {/* Optional clickable mouse remote pad */}
        {showDpad && (
          <div className="tv-dpad-drawer" aria-label="虚拟遥控器方向键">
            <div className="tv-dpad-grid">
              <div />
              <button type="button" className="tv-dpad-key" onClick={() => triggerDpad('ArrowUp')}>
                ↑
              </button>
              <div />
              <button type="button" className="tv-dpad-key" onClick={() => triggerDpad('ArrowLeft')}>
                ←
              </button>
              <button
                type="button"
                className="tv-dpad-key tv-dpad-key--ok"
                onClick={() => triggerDpad('Enter')}
              >
                OK
              </button>
              <button type="button" className="tv-dpad-key" onClick={() => triggerDpad('ArrowRight')}>
                →
              </button>
              <div />
              <button type="button" className="tv-dpad-key" onClick={() => triggerDpad('ArrowDown')}>
                ↓
              </button>
              <div />
            </div>
            <div className="tv-dpad-footer">
              <button type="button" className="tv-dpad-key" onClick={() => triggerDpad('Escape')}>
                返回
              </button>
              <button type="button" className="tv-dpad-key" onClick={() => triggerDpad('M')}>
                菜单
              </button>
            </div>
          </div>
        )}
      </div>

      {/* Studio Preview Switcher Bar (strictly outside TV screen, Studio preview only) */}
      <footer className="studio-bar" aria-label="AI Studio 预览模式切换栏">
        <div className="studio-bar-group">
          <div className="studio-switch" role="tablist" aria-label="预览端切换">
            <span className="studio-switch-btn studio-switch-btn--active" role="tab" aria-selected="true">
              电视端预览 · Android TV
            </span>
            <a className="studio-switch-btn" href="/?mode=desktop" role="tab" aria-selected="false">
              桌面端预览 · Windows
            </a>
          </div>
        </div>
        <div className="studio-hint">方向键 ↑↓←→ 移动焦点 · Enter 确认 · Esc 返回 · M 快捷菜单</div>
        <div className="studio-bar-group">
          <button type="button" className="studio-bar-btn" onClick={() => setFramed720p((v) => !v)}>
            {framed720p ? '全屏适配' : '1280×720 视口'}
          </button>
          <button type="button" className="studio-bar-btn" onClick={() => setShowDpad((v) => !v)}>
            {showDpad ? '隐藏遥控器' : '虚拟遥控器'}
          </button>
        </div>
      </footer>
    </div>
  );
}

function TvModalContent({
  modal,
  onClose,
  onRefresh,
  onCreatedFilm,
  onToast,
}: {
  modal: TvModal;
  onClose: () => void;
  onRefresh: (reloadFilmId?: string) => Promise<void>;
  onCreatedFilm: (filmId: string) => void;
  onToast: (msg: string) => void;
}) {
  const [textVal, setTextVal] = useState(modal.kind === 'input' ? modal.initial : '');

  // Edit entry state
  const [watchStatus, setWatchStatus] = useState<WatchStatus>(
    modal.kind === 'edit-entry' ? modal.entry.watchStatus : 'want',
  );
  const [ratingText, setRatingText] = useState(
    modal.kind === 'edit-entry' && modal.entry.personalRating !== null ? String(modal.entry.personalRating) : '',
  );
  const [favoriteReason, setFavoriteReason] = useState(
    modal.kind === 'edit-entry' ? modal.entry.favoriteReason ?? '' : '',
  );
  const [personalReview, setPersonalReview] = useState(
    modal.kind === 'edit-entry' ? modal.entry.personalReview ?? '' : '',
  );

  // Edit/Add film state
  const [filmTitle, setFilmTitle] = useState(modal.kind === 'edit-film' ? modal.initial?.title ?? '' : '');
  const [filmOrig, setFilmOrig] = useState(modal.kind === 'edit-film' ? modal.initial?.originalTitle ?? '' : '');
  const [filmYear, setFilmYear] = useState(
    modal.kind === 'edit-film' && modal.initial?.year ? String(modal.initial.year) : '',
  );
  const [filmOverview, setFilmOverview] = useState(modal.kind === 'edit-film' ? modal.initial?.overview ?? '' : '');
  const [filmType, setFilmType] = useState<MediaType>(modal.kind === 'edit-film' ? modal.initial?.mediaType ?? 'movie' : 'movie');

  // Edit collection state
  const [colName, setColName] = useState(modal.kind === 'edit-collection' ? modal.collection?.name ?? '' : '');
  const [colDesc, setColDesc] = useState(modal.kind === 'edit-collection' ? modal.collection?.description ?? '' : '');

  // Memberships state
  const [selectedColIds, setSelectedColIds] = useState<Set<string>>(
    modal.kind === 'memberships' ? new Set(modal.detail.entry.collectionIds) : new Set(),
  );

  // Edit resource state
  const [resName, setResName] = useState(modal.kind === 'edit-resource' ? modal.resource?.resourceName ?? '' : '');
  const [resUrl, setResUrl] = useState(modal.kind === 'edit-resource' ? modal.resource?.shareUrl ?? '' : '');
  const [resCode, setResCode] = useState(modal.kind === 'edit-resource' ? modal.resource?.accessCode ?? '' : '');
  const [resQuality, setResQuality] = useState(modal.kind === 'edit-resource' ? modal.resource?.qualityLabel ?? '' : '');
  const [resVersion, setResVersion] = useState(modal.kind === 'edit-resource' ? modal.resource?.versionLabel ?? '' : '');

  if (modal.kind === 'choose') {
    return (
      <>
        <div className="tv-modal-title">{modal.title}</div>
        <div className="tv-modal-body">
          <div className="tv-modal-list">
            {modal.options.map((opt, idx) => (
              <button
                key={`${opt.label}-${idx}`}
                type="button"
                className="tv-btn tv-modal-item"
                data-tv-focusable="true"
                onClick={() => {
                  onClose();
                  opt.onSelect();
                }}
              >
                <span>{opt.label}</span>
                {opt.badge && <span style={{ color: 'var(--tv-accent)', fontSize: 13 }}>{opt.badge}</span>}
              </button>
            ))}
          </div>
        </div>
        <div className="tv-modal-footer">
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={onClose}>
            取消
          </button>
        </div>
      </>
    );
  }

  if (modal.kind === 'confirm') {
    return (
      <>
        <div className="tv-modal-title">{modal.title}</div>
        <div className="tv-modal-body">
          <p className="tv-modal-message">{modal.message}</p>
        </div>
        <div className="tv-modal-footer">
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={onClose}>
            取消
          </button>
          <button
            type="button"
            className="tv-btn tv-btn--primary"
            data-tv-focusable="true"
            onClick={() => {
              onClose();
              modal.onConfirm();
            }}
          >
            {modal.confirmLabel ?? '确认'}
          </button>
        </div>
      </>
    );
  }

  if (modal.kind === 'rating') {
    const values = Array.from({ length: 21 }, (_, i) => i / 2);
    return (
      <>
        <div className="tv-modal-title">选择个人评分 · 返回不修改</div>
        <div className="tv-modal-body">
          <div className="tv-modal-list">
            {values.map((val) => (
              <button
                key={val}
                type="button"
                className="tv-btn tv-modal-item"
                data-tv-focusable="true"
                onClick={() => {
                  onClose();
                  modal.onChoose(val);
                }}
              >
                <span>{val.toFixed(1)} 分</span>
                {modal.current !== null && Math.abs(modal.current - val) < 0.05 && (
                  <span style={{ color: 'var(--tv-accent)', fontSize: 13 }}>当前</span>
                )}
              </button>
            ))}
          </div>
        </div>
        <div className="tv-modal-footer">
          <button
            type="button"
            className="tv-btn"
            data-tv-focusable="true"
            onClick={() => {
              onClose();
              modal.onChoose(null);
            }}
          >
            清除评分
          </button>
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={onClose}>
            取消
          </button>
        </div>
      </>
    );
  }

  if (modal.kind === 'input') {
    return (
      <>
        <div className="tv-modal-title">{modal.title}</div>
        <div className="tv-modal-body">
          <input
            className="tv-input"
            autoFocus
            placeholder={modal.placeholder}
            value={textVal}
            onChange={(e) => setTextVal(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter') {
                onClose();
                modal.onSubmit(textVal);
              }
            }}
          />
        </div>
        <div className="tv-modal-footer">
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={onClose}>
            取消
          </button>
          <button
            type="button"
            className="tv-btn tv-btn--primary"
            data-tv-focusable="true"
            onClick={() => {
              onClose();
              modal.onSubmit(textVal);
            }}
          >
            确定
          </button>
        </div>
      </>
    );
  }

  if (modal.kind === 'edit-entry') {
    const cycleStatus = () => {
      const order: WatchStatus[] = ['want', 'watching', 'watched', 'dropped'];
      setWatchStatus(order[(order.indexOf(watchStatus) + 1) % order.length]);
    };
    return (
      <>
        <div className="tv-modal-title">观影记录</div>
        <div className="tv-modal-body">
          <div className="tv-field">
            <label>观影状态（确认键切换）</label>
            <button type="button" className="tv-btn tv-btn--surface" data-tv-focusable="true" onClick={cycleStatus}>
              {STATUS_LABELS[watchStatus]}
            </button>
          </div>
          <div className="tv-field">
            <label>个人评分（0–10，留空为未评分）</label>
            <input className="tv-input" value={ratingText} onChange={(e) => setRatingText(e.target.value)} />
          </div>
          <div className="tv-field">
            <label>收藏理由</label>
            <textarea className="tv-textarea" rows={2} value={favoriteReason} onChange={(e) => setFavoriteReason(e.target.value)} />
          </div>
          <div className="tv-field">
            <label>个人短评</label>
            <textarea className="tv-textarea" rows={3} value={personalReview} onChange={(e) => setPersonalReview(e.target.value)} />
          </div>
        </div>
        <div className="tv-modal-footer">
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={onClose}>
            取消
          </button>
          <button
            type="button"
            className="tv-btn tv-btn--primary"
            data-tv-focusable="true"
            onClick={async () => {
              try {
                const parsed = ratingText.trim() === '' ? null : Number(ratingText.trim());
                if (parsed !== null && (Number.isNaN(parsed) || parsed < 0 || parsed > 10)) {
                  onToast('评分范围是 0 至 10。');
                  return;
                }
                await getApi().library.updateEntry(modal.entry.id, {
                  watchStatus,
                  personalRating: parsed,
                  favoriteReason: favoriteReason.trim() || null,
                  personalReview: personalReview.trim() || null,
                });
                onClose();
                await onRefresh(modal.entry.filmId);
                onToast('观影记录已保存。');
              } catch (error) {
                onToast(error instanceof Error ? error.message : '保存失败');
              }
            }}
          >
            保存
          </button>
        </div>
      </>
    );
  }

  if (modal.kind === 'edit-film') {
    const isNew = !modal.filmId;
    return (
      <>
        <div className="tv-modal-title">{isNew ? '手动添加' : '编辑影视资料'}</div>
        <div className="tv-modal-body">
          <div className="tv-field">
            <label>片名</label>
            <input className="tv-input" value={filmTitle} onChange={(e) => setFilmTitle(e.target.value)} />
          </div>
          <div className="tv-field">
            <label>原名</label>
            <input className="tv-input" value={filmOrig} onChange={(e) => setFilmOrig(e.target.value)} />
          </div>
          <div className="tv-field">
            <label>年份</label>
            <input className="tv-input" value={filmYear} onChange={(e) => setFilmYear(e.target.value)} />
          </div>
          {isNew && (
            <div className="tv-field">
              <label>类型</label>
              <button
                type="button"
                className="tv-btn tv-btn--surface"
                data-tv-focusable="true"
                onClick={() => setFilmType((t) => (t === 'movie' ? 'tv' : 'movie'))}
              >
                {filmType === 'tv' ? '剧集' : '电影'}
              </button>
            </div>
          )}
          <div className="tv-field">
            <label>简介</label>
            <textarea className="tv-textarea" rows={3} value={filmOverview} onChange={(e) => setFilmOverview(e.target.value)} />
          </div>
        </div>
        <div className="tv-modal-footer">
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={onClose}>
            取消
          </button>
          <button
            type="button"
            className="tv-btn tv-btn--primary"
            data-tv-focusable="true"
            onClick={async () => {
              try {
                const title = filmTitle.trim();
                if (!title) {
                  onToast('请输入片名。');
                  return;
                }
                const year = filmYear.trim() ? Number.parseInt(filmYear.trim(), 10) : null;
                if (isNew) {
                  const created = await getApi().library.createManual({
                    title,
                    originalTitle: filmOrig.trim() || null,
                    year,
                    overview: filmOverview.trim() || null,
                    mediaType: filmType,
                  });
                  onClose();
                  await onRefresh();
                  onCreatedFilm(created.film.id);
                  onToast(`已添加《${title}》。`);
                } else {
                  await getApi().library.updateFilm(modal.filmId!, {
                    title,
                    originalTitle: filmOrig.trim() || null,
                    year,
                    overview: filmOverview.trim() || null,
                  });
                  onClose();
                  await onRefresh(modal.filmId!);
                  onToast('影视资料已更新。');
                }
              } catch (error) {
                onToast(error instanceof Error ? error.message : '保存失败');
              }
            }}
          >
            保存
          </button>
        </div>
      </>
    );
  }

  if (modal.kind === 'edit-collection') {
    const existing = modal.collection;
    return (
      <>
        <div className="tv-modal-title">{existing ? '编辑专题' : '创建专题'}</div>
        <div className="tv-modal-body">
          <div className="tv-field">
            <label>名称</label>
            <input className="tv-input" value={colName} onChange={(e) => setColName(e.target.value)} />
          </div>
          <div className="tv-field">
            <label>介绍</label>
            <textarea className="tv-textarea" rows={3} value={colDesc} onChange={(e) => setColDesc(e.target.value)} />
          </div>
          {existing && (
            <button
              type="button"
              className="tv-btn"
              data-tv-focusable="true"
              onClick={async () => {
                await getApi().collections.remove(existing.id);
                onClose();
                await onRefresh();
                onToast('专题已删除，作品已保留。');
              }}
            >
              删除专题
            </button>
          )}
        </div>
        <div className="tv-modal-footer">
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={onClose}>
            取消
          </button>
          <button
            type="button"
            className="tv-btn tv-btn--primary"
            data-tv-focusable="true"
            onClick={async () => {
              try {
                const name = colName.trim();
                if (!name) {
                  onToast('请输入专题名称。');
                  return;
                }
                if (existing) {
                  await getApi().collections.update(existing.id, { name, description: colDesc.trim() || null });
                } else {
                  await getApi().collections.create({ name, description: colDesc.trim() || null });
                }
                onClose();
                await onRefresh();
                onToast(existing ? '专题已更新。' : '专题已创建。');
              } catch (error) {
                onToast(error instanceof Error ? error.message : '保存失败');
              }
            }}
          >
            保存
          </button>
        </div>
      </>
    );
  }

  if (modal.kind === 'memberships') {
    return (
      <>
        <div className="tv-modal-title">加入专题</div>
        <div className="tv-modal-body">
          {modal.allCollections.length === 0 ? (
            <p className="tv-subtext">请先在专题页面创建专题。</p>
          ) : (
            <div className="tv-modal-list">
              {modal.allCollections.map((col) => {
                const checked = selectedColIds.has(col.id);
                return (
                  <button
                    key={col.id}
                    type="button"
                    className="tv-btn tv-modal-item"
                    data-tv-focusable="true"
                    onClick={() => {
                      setSelectedColIds((prev) => {
                        const next = new Set(prev);
                        if (next.has(col.id)) next.delete(col.id);
                        else next.add(col.id);
                        return next;
                      });
                    }}
                  >
                    <span>{col.name}</span>
                    <span style={{ color: checked ? 'var(--tv-accent)' : 'var(--tv-secondary)' }}>
                      {checked ? '✓ 已加入' : '未加入'}
                    </span>
                  </button>
                );
              })}
            </div>
          )}
        </div>
        <div className="tv-modal-footer">
          <button type="button" className="tv-btn" data-tv-focusable="true" onClick={onClose}>
            取消
          </button>
          <button
            type="button"
            className="tv-btn tv-btn--primary"
            data-tv-focusable="true"
            onClick={async () => {
              const api = getApi();
              const original = new Set(modal.detail.entry.collectionIds);
              for (const col of modal.allCollections) {
                const had = original.has(col.id);
                const now = selectedColIds.has(col.id);
                if (!had && now) await api.collections.addFilm(col.id, modal.detail.entry.id);
                if (had && !now) await api.collections.removeFilm(col.id, modal.detail.entry.id);
              }
              onClose();
              await onRefresh(modal.detail.film.id);
              onToast('专题归属已更新。');
            }}
          >
            保存
          </button>
        </div>
      </>
    );
  }

  // edit-resource
  return (
    <>
      <div className="tv-modal-title">夸克资源记录</div>
      <div className="tv-modal-body">
        <div className="tv-field">
          <label>资源名称</label>
          <input className="tv-input" value={resName} onChange={(e) => setResName(e.target.value)} />
        </div>
        <div className="tv-field">
          <label>夸克分享链接（https://pan.quark.cn/s/...）</label>
          <input className="tv-input" value={resUrl} onChange={(e) => setResUrl(e.target.value)} />
        </div>
        <div className="tv-field">
          <label>提取码</label>
          <input className="tv-input" value={resCode} onChange={(e) => setResCode(e.target.value)} />
        </div>
        <div className="tv-field">
          <label>画质</label>
          <input className="tv-input" value={resQuality} onChange={(e) => setResQuality(e.target.value)} />
        </div>
        <div className="tv-field">
          <label>版本 / 编码</label>
          <input className="tv-input" value={resVersion} onChange={(e) => setResVersion(e.target.value)} />
        </div>
      </div>
      <div className="tv-modal-footer">
        <button type="button" className="tv-btn" data-tv-focusable="true" onClick={onClose}>
          取消
        </button>
        <button
          type="button"
          className="tv-btn tv-btn--primary"
          data-tv-focusable="true"
          onClick={async () => {
            try {
              const payload = {
                filmId: modal.filmId,
                resourceName: resName.trim(),
                shareUrl: resUrl.trim(),
                accessCode: resCode.trim() || null,
                qualityLabel: resQuality.trim() || null,
                versionLabel: resVersion.trim() || null,
              };
              if (modal.resource) {
                await getApi().resources.update(modal.resource.id, payload);
              } else {
                await getApi().resources.create(payload);
              }
              onClose();
              await onRefresh(modal.filmId);
              onToast('夸克资源记录已保存。');
            } catch (error) {
              onToast(error instanceof Error ? error.message : '保存失败');
            }
          }}
        >
          保存
        </button>
      </div>
    </>
  );
}
