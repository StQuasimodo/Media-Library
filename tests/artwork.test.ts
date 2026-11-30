// @vitest-environment jsdom
import { act, createElement } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { HeroBackdrop } from '../src/renderer/components/HeroBackdrop';
import { PosterImage } from '../src/renderer/components/PosterImage';

class PendingImage {
  static all: PendingImage[] = [];
  src = '';
  resolve!: () => void;
  reject!: (reason: Error) => void;
  decode = () => new Promise<void>((resolve, reject) => {
    this.resolve = resolve;
    this.reject = reject;
  });
  constructor() { PendingImage.all.push(this); }
}

class TestAnimation {
  playbackRate = 1;
  onfinish: (() => void) | null = null;
  cancel = vi.fn();
  updatePlaybackRate = vi.fn((rate: number) => { this.playbackRate = rate; });
}

let container: HTMLDivElement;
let root: Root;
let animations: TestAnimation[];

beforeEach(() => {
  vi.useFakeTimers();
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
  vi.stubGlobal('Image', PendingImage);
  vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
  animations = [];
  Object.defineProperty(HTMLElement.prototype, 'animate', { configurable: true, value: () => {
    const animation = new TestAnimation();
    animations.push(animation);
    return animation;
  } });
  document.documentElement.dataset.motion = 'full';
  PendingImage.all = [];
  container = document.createElement('div');
  document.body.append(container);
  root = createRoot(container);
});

afterEach(async () => {
  await act(async () => root.unmount());
  container.remove();
  Reflect.deleteProperty(HTMLElement.prototype, 'animate');
  delete document.documentElement.dataset.motion;
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

async function hero(src: string | null) {
  await act(async () => root.render(createElement(HeroBackdrop, { src })));
}
async function loaded(image = PendingImage.all.at(-1)!) {
  await act(async () => image.resolve());
}
async function settled(animation = animations.at(-1)!) {
  await act(async () => animation.onfinish?.());
}
const layers = () => container.querySelectorAll<HTMLElement>('.hero-layer');
const newest = () => layers()[layers().length - 1];

describe('主视觉切换', () => {
  it('解码完成前保留当前画面，完成后才显示新背景', async () => {
    await hero('a.jpg');
    await loaded();
    await settled();
    await hero('b.jpg');
    expect(newest().style.backgroundImage).toContain('a.jpg');
    await loaded();
    expect(newest().style.backgroundImage).toContain('b.jpg');
  });

  it('连续切换时保留当前过渡，并只应用最后请求的第三张图', async () => {
    await hero('a.jpg');
    await loaded();
    await settled();
    await hero('b.jpg');
    await loaded();
    await hero('c.jpg');
    await loaded();
    await hero('d.jpg');
    await loaded();
    expect(layers()).toHaveLength(2);
    expect(newest().style.backgroundImage).toContain('b.jpg');
    await settled();
    expect(newest().style.backgroundImage).toContain('d.jpg');
    await settled();
    expect(layers()).toHaveLength(1);
  });

  it('快速切回上一张时从当前进度反向播放同一过渡', async () => {
    await hero('a.jpg');
    await loaded();
    await settled();
    await hero('b.jpg');
    await loaded();
    const blend = animations.at(-1)!;
    await hero('a.jpg');
    await loaded();
    expect(animations.at(-1)).toBe(blend);
    expect(blend.updatePlaybackRate).toHaveBeenCalledWith(-1);
    await settled(blend);
    expect(layers()).toHaveLength(1);
    expect(newest().style.backgroundImage).toContain('a.jpg');
  });

  it('过期图片加载完成不会覆盖当前选择', async () => {
    await hero('slow.jpg');
    const stale = PendingImage.all.at(-1)!;
    await hero('current.jpg');
    await loaded();
    await loaded(stale);
    expect(newest().style.backgroundImage).toContain('current.jpg');
  });

  it('背景失败后显示空背景，不加载竖版海报', async () => {
    await hero('missing.jpg');
    await act(async () => PendingImage.all.at(-1)!.reject(new Error('Artwork unavailable')));
    expect(PendingImage.all).toHaveLength(1);
    expect(newest().dataset.empty).toBe('true');
    expect(newest().style.backgroundImage).toBe('');
  });

  it('无横图时清除上一部作品背景，不以海报填充', async () => {
    await hero('wide.jpg');
    await loaded();
    await settled();
    await hero(null);
    expect(PendingImage.all).toHaveLength(1);
    expect(newest().dataset.empty).toBe('true');
    expect(container.querySelector<HTMLElement>('.hero-layers')?.dataset.empty).toBe('false');
    await settled();
    expect(container.querySelector<HTMLElement>('.hero-layers')?.dataset.empty).toBe('true');
  });

  it('减少动效时直接替换画面，卸载后不遗留定时器', async () => {
    document.documentElement.dataset.motion = 'reduce';
    await hero('a.jpg');
    await loaded();
    await hero('b.jpg');
    await loaded();
    expect(layers()).toHaveLength(1);
    expect(newest().style.backgroundImage).toContain('b.jpg');
    await act(async () => root.render(null));
    expect(vi.getTimerCount()).toBe(0);
  });
});

describe('海报缓存失败回退', () => {
  it('路径存在但加载失败时显示作品信息；路径更新后重新尝试', async () => {
    const film = { title: '收藏作品', year: 2000, posterPath: 'poster/aa/old.png' };
    await act(async () => root.render(createElement(PosterImage, { film })));
    await act(async () => container.querySelector('img')!.dispatchEvent(new Event('error')));
    expect(container.querySelector('img')).toBeNull();
    expect(container.textContent).toContain('收藏作品');
    expect(container.textContent).toContain('2000');
    await act(async () => root.render(createElement(PosterImage, {
      film: { ...film, posterPath: 'poster/bb/new.png' },
    })));
    expect(container.querySelector('img')?.src).toContain('new.png');
    await act(async () => container.querySelector('img')!.dispatchEvent(new Event('load')));
    expect(container.querySelector('img')?.classList.contains('is-loaded')).toBe(true);
  });
});
