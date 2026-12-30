/** Central motion preference check: explicit setting first, then the OS. */
export function prefersReducedMotion(): boolean {
  const attr = document.documentElement.dataset.motion;
  if (attr === 'reduce') return true;
  if (attr === 'full') return false;
  return typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
}

export function motionTiming(element: HTMLElement, token: string, fallback: number): KeyframeAnimationOptions {
  const style = getComputedStyle(element);
  const time = style.getPropertyValue(token).trim();
  // Chromium may serialize a millisecond token in seconds.
  const duration = parseFloat(time) * (time.endsWith('ms') ? 1 : 1000);
  return { duration: Number.isFinite(duration) ? duration : fallback, easing: style.getPropertyValue('--ease').trim() || 'ease-out' };
}
