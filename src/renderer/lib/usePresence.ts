import { useEffect, useState } from 'react';
import { prefersReducedMotion } from './motion';

/**
 * Keeps an overlay mounted briefly while its exit fade-out runs, while letting
 * focus and keyboard handlers release immediately when `open` becomes false.
 */
export function usePresence(open: boolean, exitMs = 360): { mounted: boolean; state: 'open' | 'closing' } {
  const [mounted, setMounted] = useState(open);

  useEffect(() => {
    if (open) {
      setMounted(true);
      return;
    }
    if (!mounted) return;
    if (prefersReducedMotion() || exitMs <= 0) {
      setMounted(false);
      return;
    }
    const timer = window.setTimeout(() => setMounted(false), exitMs);
    return () => window.clearTimeout(timer);
  }, [open, mounted, exitMs]);

  return {
    mounted: open || mounted,
    state: open ? 'open' : 'closing',
  };
}
