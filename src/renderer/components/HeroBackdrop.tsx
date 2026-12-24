import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { motionTiming, prefersReducedMotion } from '../lib/motion';

interface DecodedArtwork {
  request: string | null;
  source: string | null;
}

/** Hold the displayed artwork during decoding and reverse an active blend in place. */
export function HeroBackdrop({
  src,
  className = 'hero-layer',
}: {
  src: string | null;
  className?: string;
}) {
  const [ready, setReady] = useState<DecodedArtwork | null>(null);
  const [layers, setLayers] = useState<(string | null)[]>([null]);
  const backRef = useRef<HTMLDivElement>(null);
  const frontRef = useRef<HTMLDivElement>(null);
  const transition = useRef<Animation | null>(null);

  useEffect(() => {
    if (!src) {
      setReady({ request: null, source: null });
      return;
    }
    let current = true;
    const image = new Image();
    image.src = src;
    void image.decode().then(() => {
      if (current) setReady({ request: src, source: src });
    }, () => {
      if (current) setReady({ request: src, source: null });
    });
    return () => { current = false; };
  }, [src]);

  useLayoutEffect(() => {
    if (layers.length < 2) return;
    const [outgoing, incoming] = layers;
    const element = incoming ? frontRef.current : backRef.current;
    if (!element) return;
    const animation = element.animate(
      incoming ? [{ opacity: 0 }, { opacity: 1 }] : [{ opacity: 1 }, { opacity: 0 }],
      { ...motionTiming(element, '--dur-hero', 360), fill: 'both' },
    );
    transition.current = animation;
    const finish = () => setLayers([animation.playbackRate < 0 ? outgoing : incoming]);
    const preferenceChanged = () => {
      if (prefersReducedMotion()) finish();
    };
    const systemPreference = window.matchMedia('(prefers-reduced-motion: reduce)');
    const appPreference = new MutationObserver(preferenceChanged);
    systemPreference.addEventListener('change', preferenceChanged);
    appPreference.observe(document.documentElement, { attributes: true, attributeFilter: ['data-motion'] });
    animation.onfinish = finish;
    return () => {
      systemPreference.removeEventListener('change', preferenceChanged);
      appPreference.disconnect();
      animation.onfinish = null;
      animation.cancel();
      transition.current = null;
    };
  }, [layers]);

  useLayoutEffect(() => {
    if (!ready || ready.request !== src) return;
    const target = ready.source;
    const [outgoing, incoming] = layers;
    if (prefersReducedMotion()) {
      if (incoming !== undefined || outgoing !== target) setLayers([target]);
      return;
    }
    if (incoming === undefined) {
      if (outgoing !== target) setLayers([outgoing, target]);
      return;
    }
    // A third decoded image waits for the current pair. Only the latest request survives.
    const direction = target === outgoing ? -1 : target === incoming ? 1 : 0;
    const animation = transition.current;
    if (animation && direction && animation.playbackRate !== direction) animation.updatePlaybackRate(direction);
  }, [layers, ready, src]);

  return (
    <div className="hero-layers" aria-hidden="true" data-empty={layers.every(layer => layer === null)}>
      {layers.map((layer, index) => (
        <div
          key={layer ?? 'empty'}
          ref={index === 0 ? backRef : frontRef}
          className={className}
          style={layer ? { backgroundImage: `url("${layer}")` } : undefined}
          data-empty={!layer}
        />
      ))}
    </div>
  );
}
