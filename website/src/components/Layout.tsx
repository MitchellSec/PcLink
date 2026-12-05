import { useEffect, useState } from 'react';
import { Link, NavLink, Outlet, useLocation } from 'react-router-dom';
import { useI18n } from '../i18n/I18nContext';
import { LOCALES, type Locale } from '../i18n/dictionaries';
import { useTheme } from '../theme/ThemeContext';
import { GITHUB_URL, ISSUES_URL, LICENSE_URL, ROADMAP_URL } from '../lib/config';
import { LogoMark } from './LogoMark';

/** The person who created PC Link, credited at the bottom of every page. */
export const AUTHOR = 'Mayck Mitchell C. Da Silva';

const LOCALE_NAMES: Record<Locale, string> = { en: 'English', 'pt-BR': 'Português' };

export function Layout() {
  const { t, locale, setLocale } = useI18n();
  const { theme, toggle } = useTheme();
  const [menuOpen, setMenuOpen] = useState(false);
  const { pathname } = useLocation();

  useEffect(() => {
    setMenuOpen(false);
    window.scrollTo?.(0, 0);
  }, [pathname]);

  const nav = [
    { to: '/features', label: t.nav.features },
    { to: '/downloads', label: t.nav.downloads },
    { to: '/docs', label: t.nav.docs },
    { to: '/about', label: t.nav.about },
  ];

  return (
    <>
      <a className="skip" href="#main">
        {t.common.skipToContent}
      </a>
      <header className="header">
        <div className="container header-row">
          <Link to="/" className="brand" aria-label={t.common.home}>
            <LogoMark />
            <span>PC Link</span>
          </Link>
          <nav id="main-nav" className={`nav${menuOpen ? ' open' : ''}`} aria-label={t.common.mainNav}>
            {nav.map((n) => (
              <NavLink key={n.to} to={n.to} className={({ isActive }) => (isActive ? 'active' : undefined)}>
                {n.label}
              </NavLink>
            ))}
          </nav>
          <div className="header-tools">
            <select
              id="locale"
              className="select"
              value={locale}
              onChange={(e) => setLocale(e.target.value as Locale)}
              aria-label={t.common.language}
            >
              {LOCALES.map((l) => (
                <option key={l} value={l}>
                  {LOCALE_NAMES[l]}
                </option>
              ))}
            </select>
            <button
              type="button"
              className="icon-btn"
              onClick={toggle}
              aria-label={theme === 'dark' ? t.common.switchToLight : t.common.switchToDark}
              title={theme === 'dark' ? t.common.switchToLight : t.common.switchToDark}
            >
              {theme === 'dark' ? <SunIcon /> : <MoonIcon />}
            </button>
            <Link className="btn btn-primary btn-sm header-cta" to="/downloads">{t.nav.downloads}</Link>
            <button
              type="button"
              className="icon-btn menu-btn"
              aria-expanded={menuOpen}
              aria-controls="main-nav"
              aria-label={menuOpen ? t.common.closeMenu : t.common.menu}
              onClick={() => setMenuOpen((o) => !o)}
            >
              <MenuIcon />
            </button>
          </div>
        </div>
      </header>
      <main id="main" tabIndex={-1}>
        <Outlet />
      </main>
      <footer className="footer">
        <div className="container footer-row">
          <div className="stack" style={{ maxWidth: 360 }}>
            <Link to="/" className="brand" aria-label={t.common.home}>
              <LogoMark />
              <span>PC Link</span>
            </Link>
            <p>{t.footer.tagline}</p>
            <p>{t.footer.noTracking}</p>
          </div>
          <div>
            <h2>{t.footer.project}</h2>
            <ul>
              <li><Link to="/features">{t.nav.features}</Link></li>
              <li><Link to="/downloads">{t.nav.downloads}</Link></li>
              <li><Link to="/docs">{t.nav.docs}</Link></li>
              {ROADMAP_URL && <li><a href={ROADMAP_URL}>{t.footer.roadmap}</a></li>}
              {ISSUES_URL && <li><a href={ISSUES_URL}>{t.footer.issues}</a></li>}
              {GITHUB_URL && <li><a href={GITHUB_URL}>{t.common.githubShort}</a></li>}
            </ul>
          </div>
          <div>
            <h2>{t.footer.legal}</h2>
            <ul>
              <li><Link to="/privacy">{t.nav.privacy}</Link></li>
              <li>{LICENSE_URL ? <a href={LICENSE_URL}>{t.footer.license}</a> : t.footer.license}</li>
            </ul>
          </div>
        </div>
        <div className="container">
          <div className="footer-wordmark">
            <span>© {new Date().getFullYear()} PC Link</span>
            <span className="footer-credit">{t.footer.madeBy} <strong>{AUTHOR}</strong></span>
          </div>
        </div>
      </footer>
    </>
  );
}

function SunIcon() {
  return (
    <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" aria-hidden="true">
      <circle cx="12" cy="12" r="4" />
      <path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4" />
    </svg>
  );
}

function MoonIcon() {
  return (
    <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z" />
    </svg>
  );
}

function MenuIcon() {
  return (
    <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" aria-hidden="true">
      <path d="M4 7h16M4 12h16M4 17h16" />
    </svg>
  );
}
