import { installStudioBridge } from './browserBridge';

installStudioBridge();

// Studio preview only: inject a minimal floating switch back to TV preview
// without modifying any production file under `src/renderer/`.
function mountStudioModeSwitch(): void {
  if (typeof document === 'undefined' || document.getElementById('tv-root')) return;
  if (document.getElementById('studio-tv-switch')) return;

  const link = document.createElement('a');
  link.id = 'studio-tv-switch';
  link.href = '/?mode=tv';
  link.textContent = '切换电视端预览 (Android TV)';
  link.setAttribute('aria-label', '切换到 My Cinema Android TV 预览');
  Object.assign(link.style, {
    position: 'fixed',
    right: '16px',
    bottom: '16px',
    zIndex: '9999',
    padding: '8px 14px',
    borderRadius: '6px',
    background: 'rgba(20, 24, 31, 0.92)',
    border: '1px solid rgba(138, 180, 255, 0.45)',
    color: '#e9ecf2',
    fontSize: '12px',
    fontFamily: 'system-ui, -apple-system, sans-serif',
    textDecoration: 'none',
    boxShadow: '0 8px 24px rgba(0, 0, 0, 0.45)',
  });
  document.body.appendChild(link);
}

if (typeof document !== 'undefined') {
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', mountStudioModeSwitch, { once: true });
  } else {
    mountStudioModeSwitch();
  }
}
