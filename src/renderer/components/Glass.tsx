/**
 * Shared optical displacement lens for Apple Liquid Glass control surfaces.
 * Uses a single zero-size SVG definition referenced by `.glass-rim` so every
 * liquid glass vessel shares one GPU filter pass without duplicating DOM nodes.
 */
const LENS_NORMAL_MAP =
  "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 120 120'%3E%3Cdefs%3E%3ClinearGradient id='x' x1='0' y1='0' x2='1' y2='0'%3E%3Cstop offset='0' stop-color='%23ff8080'/%3E%3Cstop offset='0.22' stop-color='%23808080'/%3E%3Cstop offset='0.78' stop-color='%23808080'/%3E%3Cstop offset='1' stop-color='%23008080'/%3E%3C/linearGradient%3E%3ClinearGradient id='y' x1='0' y1='0' x2='0' y2='1'%3E%3Cstop offset='0' stop-color='%2380ff80'/%3E%3Cstop offset='0.22' stop-color='%23808080'/%3E%3Cstop offset='0.78' stop-color='%23808080'/%3E%3Cstop offset='1' stop-color='%23800080'/%3E%3C/linearGradient%3E%3C/defs%3E%3Crect width='120' height='120' fill='%23808080'/%3E%3Crect width='120' height='120' fill='url(%23x)' style='mix-blend-mode:screen' opacity='0.5'/%3E%3Crect width='120' height='120' fill='url(%23y)' style='mix-blend-mode:multiply' opacity='0.5'/%3E%3C/svg%3E";

export function GlassOptics() {
  return (
    <svg width="0" height="0" className="glass-definitions" aria-hidden="true" focusable="false">
      <defs>
        <filter id="cinema-glass-rim" x="-12%" y="-40%" width="124%" height="180%" colorInterpolationFilters="sRGB">
          <feImage href={LENS_NORMAL_MAP} result="lens" preserveAspectRatio="none" />
          <feDisplacementMap in="SourceGraphic" in2="lens" scale="34" xChannelSelector="R" yChannelSelector="G" result="bent" />
          <feGaussianBlur in="bent" stdDeviation="0.55" />
        </filter>
      </defs>
    </svg>
  );
}

export function GlassLayers() {
  return (
    <span className="glass-layers" aria-hidden="true">
      <span className="glass-rim" />
      <span className="glass-cover" />
      <span className="glass-edge" />
      <span className="glass-reflection" />
    </span>
  );
}
