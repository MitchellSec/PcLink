import { afterEach, describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { App } from './App';
import { dictionaries } from './i18n/dictionaries';
import type { Locale } from './i18n/dictionaries';
import { releaseAssetUrl } from './lib/config';

function renderAt(path: string, locale: Locale = 'en') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <App initialLocale={locale} />
    </MemoryRouter>,
  );
}

afterEach(() => vi.unstubAllGlobals());

describe('pages', () => {
  it.each(['en', 'pt-BR'] as const)('home renders in %s', (locale) => {
    renderAt('/', locale);
    expect(screen.getByRole('heading', { level: 1, name: dictionaries[locale].home.title })).toBeInTheDocument();
  });

  it.each(['en', 'pt-BR'] as const)('credits the author at the bottom of the page in %s', (locale) => {
    renderAt('/', locale);
    const credit = document.querySelector('.footer-credit');
    expect(credit?.textContent).toBe(dictionaries[locale].footer.madeBy + " Mayck Mitchell C. Da Silva");
  });

  it('shows no GitHub links while the repository is not public', () => {
    renderAt('/about');
    expect(document.querySelector('a[href*="github.com"]')).toBeNull();
  });

  it('unknown routes show the not-found page', () => {
    renderAt('/nope');
    expect(screen.getByRole('heading', { name: dictionaries.en.notFound.title })).toBeInTheDocument();
  });

  it('docs render the installation guide from the repository docs', async () => {
    renderAt('/docs/installation');
    expect(await screen.findByRole('heading', { level: 1, name: /Build and run your own PC Link/ }, { timeout: 5000 })).toBeInTheDocument();
  });

  it('switching language updates the page', async () => {
    renderAt('/');
    await userEvent.selectOptions(screen.getByLabelText(dictionaries.en.common.language), 'pt-BR');
    expect(screen.getByRole('heading', { level: 1, name: dictionaries['pt-BR'].home.title })).toBeInTheDocument();
    expect(document.documentElement.lang).toBe('pt-BR');
  });
});

describe('download page', () => {
  it('offers the code and the Android app with the steps', () => {
    renderAt('/downloads');
    expect(screen.getByRole('heading', { level: 1, name: dictionaries.en.downloads.title })).toBeInTheDocument();
    for (const step of dictionaries.en.downloads.steps) {
      expect(screen.getByRole('heading', { level: 2, name: new RegExp(step.title) })).toBeInTheDocument();
    }
    for (const link of screen.getAllByRole('link', { name: dictionaries.en.downloads.sourceButton })) {
      expect(link).toHaveAttribute('href', '/dl/PcLink-source.zip');
    }
    for (const link of screen.getAllByRole('link', { name: dictionaries.en.downloads.apkButton })) {
      expect(link).toHaveAttribute('href', '/dl/PCLink-Android.apk');
    }
    expect(screen.getByText('./scripts/build-installer.ps1')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: dictionaries.en.downloads.manualButton })).toHaveAttribute('href', '/dl/Manual-PC-Link-1.0.1.pdf');
  });

  it('points the installer and the bundle at the GitHub release', () => {
    expect(releaseAssetUrl('https://github.com/o/r', 'PCLink-Setup-1.0.1.exe')).toBe('https://github.com/o/r/releases/download/v1.0.1/PCLink-Setup-1.0.1.exe');
    expect(releaseAssetUrl(null, 'x.exe')).toBeNull();
  });

  it('renders in pt-BR', () => {
    renderAt('/downloads', 'pt-BR');
    expect(screen.getByRole('heading', { level: 1, name: dictionaries['pt-BR'].downloads.title })).toBeInTheDocument();
  });
});

describe('dictionaries', () => {
  it('pt-BR has every key en has', () => {
    const keys = (o: unknown, p = ''): string[] =>
      o && typeof o === 'object' && !Array.isArray(o)
        ? Object.entries(o).flatMap(([k, v]) => keys(v, `${p}${k}.`))
        : [p];
    expect(keys(dictionaries['pt-BR']).sort()).toEqual(keys(dictionaries.en).sort());
  });
});
