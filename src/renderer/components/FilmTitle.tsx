import { useEffect, useState } from 'react';
import type { Film } from '@shared/types';
import { imageUrl } from '../lib/format';

export function FilmTitle({ film, logoPath, className }: { film: Film; logoPath?: string | null; className: string }) {
  const logo = imageUrl(logoPath);
  const [ready, setReady] = useState<string | null>(null);
  useEffect(() => {
    if (!logo) return;
    let live = true;
    const image = new Image();
    image.src = logo;
    void image.decode().then(() => { if (live) setReady(logo); }).catch(() => {});
    return () => { live = false; };
  }, [logo]);
  return <h1 className={`${className} feature-title`}>
    {logo && ready === logo
      ? <><span className="visually-hidden">{film.title}</span><img className="feature-logo" src={logo} alt="" /></>
      : film.title}
  </h1>;
}
