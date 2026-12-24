import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { HashRouter } from 'react-router-dom';
import { GlassOptics } from './components/Glass';
import { App } from './App';
import { AppStateProvider } from './lib/appState';
import { ToastProvider } from './lib/toast';
import './styles/tokens.css';
import './styles/base.css';
import './styles/components.css';
import './styles/pages.css';
import './styles/gallery.css';
import './styles/home.css';
import './styles/glass.css';
import './styles/cinema.css';
import './styles/composition.css';

const container = document.getElementById('root');
if (!container) throw new Error('Root container missing');

createRoot(container).render(
  <StrictMode>
    <GlassOptics />
    <HashRouter>
      <ToastProvider>
        <AppStateProvider>
          <App />
        </AppStateProvider>
      </ToastProvider>
    </HashRouter>
  </StrictMode>,
);
