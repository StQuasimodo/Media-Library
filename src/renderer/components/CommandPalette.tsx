import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import type { CollectionEntry } from '@shared/types';
import { api } from '../lib/api';
import { useAsyncData, useDebounced } from '../lib/useAsync';
import { imageUrl, formatRating, statusLabel } from '../lib/format';
import { Icon, type IconName } from './icons';
import { GlassLayers } from './Glass';
import { NAV_ITEMS } from './navigation';
import { usePresence } from '../lib/usePresence';

interface ActionItem {
  kind: 'action';
  id: string;
  label: string;
  icon: IconName;
  run: () => void;
}

interface FilmItem {
  kind: 'film';
  id: string;
  entry: CollectionEntry;
  run: () => void;
}

type Item = ActionItem | FilmItem;

export function CommandPalette({
  open,
  onClose,
  onOpenImport,
}: {
  open: boolean;
  onClose: () => void;
  onOpenImport: () => void;
}) {
  const navigate = useNavigate();
  const [query, setQuery] = useState('');
  const [activeIndex, setActiveIndex] = useState(0);
  const inputRef = useRef<HTMLInputElement | null>(null);
  const activeRef = useRef<HTMLButtonElement | null>(null);
  const panelRef = useRef<HTMLDivElement | null>(null);
  const debounced = useDebounced(query, 220);

  const results = useAsyncData<CollectionEntry[]>(
    async () => {
      const term = debounced.trim();
      if (!term) return [];
      return api.library.list({ search: term, sort: 'collected_desc' });
    },
    [debounced],
  );

  const restoreTargetRef = useRef<HTMLElement | null>(null);

  useLayoutEffect(() => {
    if (!open) {
      const target = restoreTargetRef.current;
      restoreTargetRef.current = null;
      const panel = panelRef.current;
      if ((document.activeElement === document.body || panel?.contains(document.activeElement)) &&
          target?.isConnected) {
        target.focus({ preventScroll: true });
      }
      return;
    }
    const trigger = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    restoreTargetRef.current = trigger;
    const panel = panelRef.current;
    setQuery('');
    setActiveIndex(0);
    const frame = requestAnimationFrame(() => inputRef.current?.focus());
    return () => {
      cancelAnimationFrame(frame);
      if ((document.activeElement === document.body || panel?.contains(document.activeElement)) &&
          trigger?.isConnected)
        trigger.focus({ preventScroll: true });
    };
  }, [open]);

  useEffect(() => {
    if (open && document.activeElement === inputRef.current)
      activeRef.current?.scrollIntoView({ block: 'nearest', behavior: 'instant' });
  }, [open, activeIndex]);

  const actions = useMemo<ActionItem[]>(() => {
    const navigation = NAV_ITEMS.map((item) => ({
      kind: 'action' as const,
      id: `nav-${item.to}`,
      label: `前往${item.label}`,
      icon: item.icon,
      run: () => {
        navigate(item.to);
        onClose();
      },
    }));
    return [
      {
        kind: 'action',
        id: 'import',
        label: '添加影视作品…',
        icon: 'plus',
        run: () => {
          onClose();
          onOpenImport();
        },
      },
      ...navigation,
    ];
  }, [navigate, onClose, onOpenImport]);

  const items = useMemo<Item[]>(() => {
    const term = query.trim().toLowerCase();
    const matchedActions = term
      ? actions.filter((action) => action.label.toLowerCase().includes(term))
      : actions;
    const films: FilmItem[] = (results.data ?? []).slice(0, 20).map((entry) => ({
      kind: 'film',
      id: `film-${entry.id}`,
      entry,
      run: () => {
        navigate(`/film/${entry.film.id}`);
        onClose();
      },
    }));
    return [...films, ...matchedActions];
  }, [actions, query, results.data, navigate, onClose]);

  useEffect(() => {
    setActiveIndex((current) => (current >= items.length ? 0 : current));
  }, [items.length]);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.isComposing) return;
      if (event.key === 'Tab') {
        const candidates = panelRef.current?.querySelectorAll<HTMLElement>('input, button');
        if (candidates?.length) {
          const first = candidates[0], last = candidates[candidates.length - 1];
          if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus(); }
          else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus(); }
        }
        return;
      }
      if (event.key === 'Escape') {
        event.preventDefault();
        onClose();
        return;
      }
      if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
        event.preventDefault();
        if (items.length === 0) return;
        const step = event.key === 'ArrowDown' ? 1 : -1;
        const focusedItem = document.activeElement instanceof HTMLButtonElement;
        const buttons = panelRef.current?.querySelectorAll<HTMLButtonElement>('.palette-item');
        const current = focusedItem && buttons ? Array.from(buttons).findIndex(button => button === document.activeElement) : activeIndex;
        const next = (current + step + items.length) % items.length;
        setActiveIndex(next);
        if (focusedItem) buttons?.[next]?.focus();
        return;
      }
      if (event.key === 'Enter' && document.activeElement === inputRef.current) {
        const item = items[activeIndex];
        if (item) {
          event.preventDefault();
          item.run();
        }
      }
    };
    document.addEventListener('keydown', onKeyDown, true);
    return () => document.removeEventListener('keydown', onKeyDown, true);
  }, [open, items, activeIndex, onClose]);

  const { mounted, state } = usePresence(open, 360);
  if (!mounted) return null;

  const films = items.filter((item): item is FilmItem => item.kind === 'film');
  const actionItems = items.filter((item): item is ActionItem => item.kind === 'action');

  return (
    <div
      className="palette"
      data-state={state}
      aria-hidden={state === 'closing' ? true : undefined}
      onMouseDown={(event) => {
        if (state === 'open' && event.target === event.currentTarget) onClose();
      }}
    >
      <div ref={panelRef} className="palette-panel glass" data-glass="dark" data-state={state} role="dialog" aria-modal={state === 'open'} aria-label="全局搜索">
        <GlassLayers />
        <div className="palette-input-row">
          <Icon name="search" size={17} />
          <input
            ref={inputRef}
            className="palette-input"
            placeholder="搜索影视库，或跳转到页面…"
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            aria-label="搜索"
          />
          {results.loading ? <span className="spinner" /> : null}
          <kbd className="kbd">Esc</kbd>
        </div>

        <div className="palette-results">
          {films.length > 0 ? <div className="palette-section">收藏</div> : null}
          {films.map((item, index) => {
            const poster = imageUrl(item.entry.film.posterPath);
            const globalIndex = index;
            return (
              <button
                key={item.id}
                type="button"
                className="palette-item"
                data-active={globalIndex === activeIndex}
                ref={globalIndex === activeIndex ? activeRef : undefined}
                onFocus={() => setActiveIndex(globalIndex)}
                onMouseEnter={() => setActiveIndex(globalIndex)}
                onClick={item.run}
              >
                {poster ? (
                  <img className="palette-thumb" src={poster} alt="" />
                ) : (
                  <span className="palette-thumb" />
                )}
                <span className="palette-item-main">
                  <span className="palette-item-title">{item.entry.film.title}</span>
                  <span className="palette-item-sub">
                    {[
                      item.entry.film.year,
                      statusLabel(item.entry.watchStatus),
                      item.entry.personalRating != null
                        ? `${formatRating(item.entry.personalRating)} 分`
                        : null,
                    ]
                      .filter(Boolean)
                      .join(' · ')}
                  </span>
                </span>
              </button>
            );
          })}

          {query.trim() && !results.loading && films.length === 0 ? (
            <div className="palette-empty">
              没有找到匹配的作品。
              {results.error ? <div style={{ marginTop: 6 }}>{results.error}</div> : null}
            </div>
          ) : null}

          {actionItems.length > 0 ? <div className="palette-section">操作</div> : null}
          {actionItems.map((item, index) => {
            const globalIndex = films.length + index;
            return (
              <button
                key={item.id}
                type="button"
                className="palette-item"
                data-active={globalIndex === activeIndex}
                ref={globalIndex === activeIndex ? activeRef : undefined}
                onFocus={() => setActiveIndex(globalIndex)}
                onMouseEnter={() => setActiveIndex(globalIndex)}
                onClick={item.run}
              >
                <span className="palette-thumb" style={{ display: 'grid', placeItems: 'center' }}>
                  <Icon name={item.icon} size={16} />
                </span>
                <span className="palette-item-main">
                  <span className="palette-item-title">{item.label}</span>
                </span>
              </button>
            );
          })}
        </div>

        <div className="palette-footer">
          <span>↑↓ 选择</span>
          <span>Enter 打开</span>
          <span>Esc 关闭</span>
        </div>
      </div>
    </div>
  );
}
