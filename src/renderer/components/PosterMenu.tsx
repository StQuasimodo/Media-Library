import { useLayoutEffect, useRef, type CSSProperties, type KeyboardEvent } from 'react';
import { createPortal } from 'react-dom';
import { BrowseLink } from './BrowseLink';
import { GlassLayers } from './Glass';
import { Icon } from './icons';

export interface PosterMenuAnchor {
  filmId: string;
  title: string;
  element: HTMLAnchorElement;
  x: number;
  y: number;
}

/** An anchored menu for the selected poster, including the keyboard menu gesture. */
export function PosterMenu({ anchor, onClose }: { anchor: PosterMenuAnchor; onClose: (restore?: boolean) => void }) {
  const ref = useRef<HTMLDivElement>(null);
  const closeRef = useRef(onClose);
  closeRef.current = onClose;

  useLayoutEffect(() => {
    const menu = ref.current;
    if (!menu) return;
    menu.style.left = Math.max(8, Math.min(anchor.x, innerWidth - menu.offsetWidth - 8)) + 'px';
    menu.style.top = Math.max(8, Math.min(anchor.y, innerHeight - menu.offsetHeight - 8)) + 'px';
    menu.querySelector<HTMLElement>('a')?.focus({ preventScroll: true });
    const outside = (event: PointerEvent) => {
      if (!(event.target instanceof Node) || !menu.contains(event.target)) closeRef.current(false);
    };
    const dismiss = () => closeRef.current(Boolean(menu.contains(document.activeElement)));
    window.addEventListener('pointerdown', outside, true);
    window.addEventListener('resize', dismiss);
    window.addEventListener('scroll', dismiss, true);
    return () => {
      window.removeEventListener('pointerdown', outside, true);
      window.removeEventListener('resize', dismiss);
      window.removeEventListener('scroll', dismiss, true);
    };
  }, [anchor]);

  const key = (event: KeyboardEvent<HTMLDivElement>) => {
    if (event.key === 'Escape') {
      event.preventDefault();
      closeRef.current(true);
    } else if (['ArrowDown', 'ArrowUp', 'Home', 'End'].includes(event.key)) {
      event.preventDefault();
      const items = Array.from(event.currentTarget.querySelectorAll<HTMLAnchorElement>('a'));
      const i = items.findIndex(item => item === document.activeElement);
      const next = event.key === 'Home' ? 0 : event.key === 'End' ? items.length - 1
        : (i + items.length + (event.key === 'ArrowDown' ? 1 : -1)) % items.length;
      items[next]?.focus();
    } else if (event.key === 'Tab') {
      event.preventDefault();
      closeRef.current(true);
    }
  };

  return createPortal(
    <div ref={ref} className="poster-context glass" data-glass="dark" role="menu" aria-label={anchor.title}
      onKeyDown={key} style={{ '--glass-radius': 'var(--r-lg)' } as CSSProperties}>
      <GlassLayers />
      <BrowseLink to={`/film/${anchor.filmId}`} role="menuitem" onClick={() => closeRef.current(false)}>
        <Icon name="film" size={16} /> 打开详情
      </BrowseLink>
      <BrowseLink to={`/film/${anchor.filmId}?panel=resources`} role="menuitem" onClick={() => closeRef.current(false)}>
        <Icon name="database" size={16} /> 查看夸克资源
      </BrowseLink>
    </div>,
    document.body,
  );
}
