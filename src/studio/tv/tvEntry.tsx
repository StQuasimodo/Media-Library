import React from 'react';
import { createRoot } from 'react-dom/client';
import { installStudioBridge } from '../browserBridge';
import { TvApp } from './TvApp';
import './tv.css';

installStudioBridge();

const rootEl = document.getElementById('tv-root');
if (!rootEl) {
  throw new Error('缺少 #tv-root 挂载节点');
}

createRoot(rootEl).render(
  <React.StrictMode>
    <TvApp />
  </React.StrictMode>,
);
