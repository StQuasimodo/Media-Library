/** Sample a small image only when the user focuses it. Canvas failures keep the neutral token. */
const colors = new Map<string, string>();
let canvas: HTMLCanvasElement | undefined;

export function artworkTone(image: HTMLImageElement | null): string | undefined {
  if (!image?.complete || !image.naturalWidth || !image.currentSrc) return;
  const src = image.currentSrc;
  if (colors.has(src)) return colors.get(src);
  try {
    if (!canvas) {
      canvas = document.createElement('canvas');
      canvas.width = canvas.height = 12;
    }
    const context = canvas.getContext('2d', { willReadFrequently: true });
    if (!context) return;
    context.clearRect(0, 0, 12, 12);
    context.drawImage(image, 0, 0, 12, 12);
    const pixels = context.getImageData(0, 0, 12, 12).data;
    let red = 0, green = 0, blue = 0, weight = 0;
    for (let i = 0; i < pixels.length; i += 4) {
      const max = Math.max(pixels[i], pixels[i + 1], pixels[i + 2]);
      const min = Math.min(pixels[i], pixels[i + 1], pixels[i + 2]);
      if (max < 38 || min > 218) continue;
      const strength = (max - min + 16) * pixels[i + 3];
      red += pixels[i] * strength;
      green += pixels[i + 1] * strength;
      blue += pixels[i + 2] * strength;
      weight += strength;
    }
    if (!weight) return;
    const channels = [red, green, blue].map(channel => Math.round(42 + .82 * channel / weight));
    const color = `rgb(${channels.join(' ')} / .24)`;
    if (colors.size >= 72) colors.delete(colors.keys().next().value!);
    colors.set(src, color);
    return color;
  } catch {
    canvas = undefined;
  }
}
