import { lazy, Suspense } from 'react';
import { Route, Routes } from 'react-router-dom';
import { I18nProvider } from './i18n/I18nContext';
import type { Locale } from './i18n/dictionaries';
import { ThemeProvider } from './theme/ThemeContext';
import { Layout } from './components/Layout';
import { Home } from './pages/Home';
import { Features } from './pages/Features';
import { Downloads } from './pages/Downloads';
import { About } from './pages/About';
import { Privacy } from './pages/Privacy';
import { NotFound } from './pages/NotFound';

// Markdown rendering is only needed on the docs pages.
const Docs = lazy(() => import('./pages/Docs').then((m) => ({ default: m.Docs })));
const docs = (
  <Suspense fallback={<div className="container"><div className="skeleton" style={{ marginTop: 48 }} /></div>}>
    <Docs />
  </Suspense>
);

export function App({ initialLocale }: { initialLocale?: Locale }) {
  return (
    <ThemeProvider>
      <I18nProvider initialLocale={initialLocale}>
        <Routes>
          <Route element={<Layout />}>
            <Route index element={<Home />} />
            <Route path="features" element={<Features />} />
            <Route path="downloads" element={<Downloads />} />
            <Route path="docs" element={docs} />
            <Route path="docs/:slug" element={docs} />
            <Route path="about" element={<About />} />
            <Route path="privacy" element={<Privacy />} />
            <Route path="*" element={<NotFound />} />
          </Route>
        </Routes>
      </I18nProvider>
    </ThemeProvider>
  );
}
