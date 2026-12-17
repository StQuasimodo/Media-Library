/** Decorative optics shared by the renderer's control surfaces. */
export function GlassOptics() {
  return (
    <svg width="0" height="0" className="glass-definitions" aria-hidden="true" focusable="false">
      <defs>
        <filter id="cinema-glass-rim" x="-8%" y="-45%" width="116%" height="190%" colorInterpolationFilters="sRGB">
          <feDisplacementMap scale="200" />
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
