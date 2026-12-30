import {
  Children,
  cloneElement,
  isValidElement,
  useEffect,
  useLayoutEffect,
  useId,
  useRef,
  type ReactNode,
  type InputHTMLAttributes,
  type CSSProperties,
} from 'react';
import { createPortal } from 'react-dom';
import { GlassLayers } from './Glass';
import { FilmLink } from './BrowseLink';
import { imageUrl } from '../lib/format';
import type { CollectionEntry } from '@shared/types';
import { Icon, type IconName } from './icons';
import { PosterImage } from './PosterImage';
import { formatRating, statusLabel } from '../lib/format';
import { usePresence } from '../lib/usePresence';

/* ------------------------------------------------------------------ */
/* Modal                                                               */
/* ------------------------------------------------------------------ */

const FOCUSABLE =
  'a[href], button:not([disabled]), textarea:not([disabled]), input:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])';

export function Modal({
  open,
  title,
  subtitle,
  onClose,
  children,
  footer,
  wide = false,
  labelledBy,
}: {
  open: boolean;
  title: string;
  subtitle?: string;
  onClose: () => void;
  children: ReactNode;
  footer?: ReactNode;
  wide?: boolean;
  labelledBy?: string;
}) {
  const panelRef = useRef<HTMLDivElement | null>(null);
  const fallbackId = useId();
  const titleId = labelledBy ?? fallbackId;
  const returnFocus = useRef<HTMLElement | null>(document.activeElement as HTMLElement | null);
  const closeRef = useRef(onClose);
  useLayoutEffect(() => { closeRef.current = onClose; }, [onClose]);
  useEffect(() => {
    if (open) return;
    const remember = (event: FocusEvent) => {
      const target = event.target as HTMLElement;
      if (target.closest('[data-modal-id]')?.getAttribute('data-modal-id') !== fallbackId) returnFocus.current = target;
    };
    document.addEventListener('focusin', remember, true);
    return () => document.removeEventListener('focusin', remember, true);
  }, [open, fallbackId]);

  const restoreTargetRef = useRef<HTMLElement | null>(null);

  useLayoutEffect(() => {
    if (!open) {
      const target = restoreTargetRef.current;
      restoreTargetRef.current = null;
      if (target) {
        if (target.isConnected && target !== document.body) target.focus({ preventScroll: true });
        else document.querySelector<HTMLElement>('.page h1')?.focus({ preventScroll: true });
      }
      return;
    }
    const previous = returnFocus.current;
    restoreTargetRef.current = previous;
    const panel = panelRef.current;

    // Prefer the first text field so typing can start immediately, otherwise
    // the first focusable control. Re-queried on every Tab because dialog
    // content loads asynchronously.
    const collect = () =>
      panel ? Array.from(panel.querySelectorAll<HTMLElement>(FOCUSABLE)).filter(node => node.tabIndex >= 0 && !node.closest('[hidden], [inert]') && !node.matches('input[type=hidden]') && getComputedStyle(node).display !== 'none' && getComputedStyle(node).visibility !== 'hidden') : [];
    const initial = collect();
    const preferred =
      initial.find((node) => node.matches('input, textarea, select')) ?? initial[0] ?? panel;
    preferred?.focus();

    const onKeyDown = (event: KeyboardEvent) => {
      const dialogs = document.querySelectorAll<HTMLElement>('[role=dialog][aria-modal=true]');
      if (dialogs[dialogs.length - 1] !== panel) return;
      if (event.key === 'Escape') {
        event.preventDefault();
        event.stopImmediatePropagation();
        closeRef.current();
        return;
      }
      if (event.key !== 'Tab') return;
      const focusable = collect();
      if (focusable.length === 0) { event.preventDefault(); panel?.focus(); return; }
      const first = focusable[0];
      const last = focusable[focusable.length - 1];
      if (event.shiftKey && document.activeElement === first) {
        event.preventDefault();
        last.focus();
      } else if (!event.shiftKey && document.activeElement === last) {
        event.preventDefault();
        first.focus();
      } else if (!panel?.contains(document.activeElement)) {
        event.preventDefault();
        (event.shiftKey ? last : first).focus();
      }
    };

    document.addEventListener('keydown', onKeyDown, true);
    return () => {
      document.removeEventListener('keydown', onKeyDown, true);
      if (previous?.isConnected && previous !== document.body) previous.focus({ preventScroll: true });
      else document.querySelector<HTMLElement>('.page h1')?.focus({ preventScroll: true });
    };
  }, [open]);

  const { mounted, state } = usePresence(open, 360);
  if (!mounted) return null;

  return createPortal(
    <div
      className="modal-backdrop"
      data-state={state}
      aria-hidden={state === 'closing' ? true : undefined}
      onMouseDown={(event) => {
        if (state === 'open' && event.target === event.currentTarget) onClose();
      }}
    >
      <div
        className={`modal glass${wide ? ' is-wide' : ''}`}
        data-glass="dark"
        data-state={state}
        role="dialog"
        aria-modal={state === 'open'}
        aria-labelledby={titleId}
        data-modal-id={fallbackId}
        ref={panelRef}
        tabIndex={-1}
      >
        <GlassLayers />
        <header className="modal-header">
          <div style={{ minWidth: 0, flex: 1 }}>
            <h2 className="modal-title" id={titleId}>
              {title}
            </h2>
            {subtitle ? <p className="modal-subtitle">{subtitle}</p> : null}
          </div>
          <button type="button" className="btn btn-icon" onClick={onClose} aria-label="关闭" title="关闭">
            <Icon name="close" size={17} />
          </button>
        </header>
        <div className="modal-body">{children}</div>
        {footer ? <footer className="modal-footer"><div className="modal-actions glass" data-glass="lightweight"><GlassLayers />{footer}</div></footer> : null}
      </div>
    </div>,
    document.body,
  );
}

export function ConfirmDialog({
  open,
  title,
  message,
  confirmLabel = '确认',
  cancelLabel = '取消',
  danger = false,
  busy = false,
  onConfirm,
  onCancel,
}: {
  open: boolean;
  title: string;
  message: ReactNode;
  confirmLabel?: string;
  cancelLabel?: string;
  danger?: boolean;
  busy?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}) {
  return (
    <Modal
      open={open}
      title={title}
      onClose={onCancel}
      footer={
        <>
          <button type="button" className="btn btn-secondary" onClick={onCancel} disabled={busy}>
            {cancelLabel}
          </button>
          <button
            type="button"
            className={`btn ${danger ? 'btn-danger' : 'btn-primary'}`}
            onClick={onConfirm}
            disabled={busy}
          >
            {busy ? <span className="spinner" /> : null}
            {confirmLabel}
          </button>
        </>
      }
    >
      <div className="stack gap-2" style={{ color: 'var(--text-secondary)', lineHeight: 1.65 }}>
        {message}
      </div>
    </Modal>
  );
}

/* ------------------------------------------------------------------ */
/* Form helpers                                                        */
/* ------------------------------------------------------------------ */

export function Field({
  label,
  hint,
  error,
  htmlFor,
  children,
  optional = false,
}: {
  label: string;
  hint?: string;
  error?: string | null;
  htmlFor?: string;
  children: ReactNode;
  optional?: boolean;
}) {
  const fieldId = useId();
  const controlId = htmlFor ?? fieldId;
  const descriptionId = `${controlId}-${error ? 'error' : 'hint'}`;
  const controls = Children.map(children, child => {
    if (!isValidElement<InputHTMLAttributes<HTMLInputElement>>(child) || typeof child.type !== 'string' || !['input', 'textarea', 'select'].includes(child.type)) return child;
    return cloneElement(child, { id: child.props.id ?? controlId, 'aria-invalid': error ? true : child.props['aria-invalid'], 'aria-describedby': [child.props['aria-describedby'], error || hint ? descriptionId : null].filter(Boolean).join(' ') || undefined });
  });
  return (
    <div className="field">
      <label className="field-label" htmlFor={controlId}>
        {label}
        {optional ? <span className="dim">（可选）</span> : null}
      </label>
      {controls}
      {error ? <span id={descriptionId} role="alert" className="field-error">{error}</span> : null}
      {!error && hint ? <span id={descriptionId} className="field-hint">{hint}</span> : null}
    </div>
  );
}

export function Segmented<T extends string>({
  value,
  options,
  onChange,
  ariaLabel,
}: {
  value: T;
  options: Array<{ value: T; label: string }>;
  onChange: (value: T) => void;
  ariaLabel: string;
}) {
  return (
    <div className="segmented" role="group" aria-label={ariaLabel}>
      {options.map((option) => (
        <button
          key={option.value}
          type="button"
          aria-pressed={value === option.value}
          onClick={() => onChange(option.value)}
        >
          {option.label}
        </button>
      ))}
    </div>
  );
}

export function RatingInput({
  value,
  onChange,
  disabled = false,
}: {
  value: number | null;
  onChange: (value: number | null) => void;
  disabled?: boolean;
}) {
  return (
    <div className="rating-control">
      {Array.from({ length: 10 }, (_, index) => index + 1).map((score) => (
        <button
          key={score}
          type="button"
          className="rating-dot"
          data-filled={value != null && value >= score}
          aria-label={`${score} 分`}
          aria-pressed={value === score}
          disabled={disabled}
          onClick={() => onChange(value === score ? null : score)}
        />
      ))}
      <input
        className="input rating-value-input"
        type="number"
        min={0}
        max={10}
        step={0.5}
        value={value ?? ''}
        placeholder="—"
        aria-label="个人评分"
        disabled={disabled}
        onChange={(event) => {
          const raw = event.target.value;
          if (raw === '') {
            onChange(null);
            return;
          }
          const parsed = Number(raw);
          if (Number.isFinite(parsed)) onChange(Math.min(10, Math.max(0, parsed)));
        }}
      />
    </div>
  );
}

/* ------------------------------------------------------------------ */
/* States                                                              */
/* ------------------------------------------------------------------ */

export function EmptyState({
  icon = 'film',
  title,
  text,
  children,
}: {
  icon?: IconName;
  title: string;
  text?: ReactNode;
  children?: ReactNode;
}) {
  return (
    <div className="state-panel">
      <span className="state-icon">
        <Icon name={icon} size={20} />
      </span>
      <h3 className="state-title">{title}</h3>
      {text ? <p className="state-text">{text}</p> : null}
      {children ? <div className="state-actions">{children}</div> : null}
    </div>
  );
}

export function ErrorState({
  title = '加载失败',
  message,
  onRetry,
}: {
  title?: string;
  message: string;
  onRetry?: () => void;
}) {
  return (
    <div className="state-panel is-error">
      <span className="state-icon">
        <Icon name="alert" size={20} />
      </span>
      <h3 className="state-title">{title}</h3>
      <p className="state-text">{message}</p>
      {onRetry ? (
        <div className="state-actions">
          <button type="button" className="btn btn-secondary btn-sm" onClick={onRetry}>
            <Icon name="refresh" size={14} />
            重试
          </button>
        </div>
      ) : null}
    </div>
  );
}

export function SkeletonGrid({ count = 12, compact = false }: { count?: number; compact?: boolean }) {
  return (
    <div className={`poster-grid${compact ? ' is-compact' : ''}`} aria-hidden="true">
      {Array.from({ length: count }, (_, index) => (
        <div key={index}>
          <div className="skeleton" style={{ aspectRatio: '2 / 3', borderRadius: 9 }} />
          <div
            className="skeleton"
            style={{ height: 12, marginTop: 12, width: '70%', borderRadius: 4 }}
          />
        </div>
      ))}
    </div>
  );
}

export function LoadingRow({ label = '加载中…' }: { label?: string }) {
  return (
    <div className="row gap-2 muted" style={{ padding: '18px 0', fontSize: 13 }}>
      <span className="spinner" />
      {label}
    </div>
  );
}

/* ------------------------------------------------------------------ */
/* Poster                                                              */
/* ------------------------------------------------------------------ */

export function PosterCard({
  entry,
  compact = false,
  showStatus = true,
}: {
  entry: CollectionEntry;
  compact?: boolean;
  showStatus?: boolean;
}) {
  const artwork = imageUrl(entry.film.posterPath);
  return (
    <FilmLink
      film={entry.film}
      title={entry.film.title}
      className={`poster-card${compact ? ' poster-only' : ''}`}
      style={artwork ? { '--poster-light-source': `url("${artwork}")` } as CSSProperties : undefined}
      aria-label={`${entry.film.title}${entry.film.year ? `（${entry.film.year}）` : ''}`}
    >
      <div className="poster-frame">
        <PosterImage film={entry.film} />
        {entry.film.mediaType === 'tv' ? <span className="poster-badge">剧集</span> : null}
        {showStatus ? (
          <div className="poster-overlay">
            <span className={`status-chip status-${entry.watchStatus}`}>
              <span className="chip-dot" />
              {statusLabel(entry.watchStatus)}
            </span>

          </div>
        ) : null}
      </div>
      <div className="poster-caption">
        <div className="poster-caption-heading"><div className="poster-title">{entry.film.title}</div>{entry.personalRating != null ? <span className="poster-personal-rating" aria-label={`个人评分 ${formatRating(entry.personalRating)} 分`}><Icon name="star" size={12} />{formatRating(entry.personalRating)}</span> : null}</div>
        <div className="poster-sub">
          <span>{entry.film.year ?? '—'}</span>{!compact && entry.film.originalTitle ? <span className="meta-sep">{entry.film.originalTitle}</span> : null}
        </div>
      </div>
    </FilmLink>
  );
}

export function AddPosterTile({ onClick, label }: { onClick: () => void; label: string }) {
  return (
    <button type="button" className="poster-add" onClick={onClick}>
      <span className="poster-add-icon">
        <Icon name="plus" size={17} />
      </span>
      <span style={{ fontSize: 12.5 }}>{label}</span>
    </button>
  );
}
