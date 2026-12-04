import { afterEach, describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { App } from './App';
import { dictionaries } from './i18n/dictionaries';
import type { Locale } from './i18n/dictionaries';

const manifest = {
  version: '0.1.0-preview.1',
  channel: 'preview',
  publishedAt: '2026-12-03T20:55:57Z',
  files: [
    {
      platform: 'windows',
      name: 'PCLink-Windows-0.1.0-preview.1.zip',
      url: '/dl/PCLink-Windows-0.1.0-preview.1.zip',
      size: 45390163,
      sha256: '0e416608bef28fe81a858ddac20317c6f2b3d5d99854dab1becd1a5c0f7731f4',
    },
  ],
  checksumsUrl: '/dl/SHA256SUMS.txt',
};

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
    expect(await screen.findByRole('heading', { level: 1, name: /Windows developer preview/ }, { timeout: 5000 })).toBeInTheDocument();
  });

  it('switching language updates the page', async () => {
    renderAt('/');
    await userEvent.selectOptions(screen.getByLabelText(dictionaries.en.common.language), 'pt-BR');
    expect(screen.getByRole('heading', { level: 1, name: dictionaries['pt-BR'].home.title })).toBeInTheDocument();
    expect(document.documentElement.lang).toBe('pt-BR');
  });
});

describe('downloads page', () => {
  it('lists the Windows preview with size, hash and preview notice', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => Response.json(manifest)));
    renderAt('/downloads');
    const link = await screen.findByRole('link', { name: /Download PCLink-Windows-0\.1\.0-preview\.1\.zip/ });
    expect(link).toHaveAttribute('href', '/dl/PCLink-Windows-0.1.0-preview.1.zip');
    expect(screen.getByText(dictionaries.en.downloads.previewTitle)).toBeInTheDocument();
    expect(screen.getByText('43.3 MB')).toBeInTheDocument();
    expect(screen.getByText(manifest.files[0]!.sha256)).toBeInTheDocument();
    expect(screen.getByText(dictionaries.en.downloads.androidNotYet)).toBeInTheDocument();
  });

  it('shows the empty state when nothing is published', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response('', { status: 404 })));
    renderAt('/downloads');
    expect(await screen.findByText(dictionaries.en.downloads.emptyTitle)).toBeInTheDocument();
  });

  it('shows an error with retry, and retrying recovers', async () => {
    const fetchMock = vi
      .fn()
      .mockRejectedValueOnce(new TypeError('Failed to fetch'))
      .mockResolvedValue(Response.json(manifest));
    vi.stubGlobal('fetch', fetchMock);
    renderAt('/downloads');
    expect(await screen.findByRole('alert')).toHaveTextContent(dictionaries.en.downloads.errorNetwork);
    await userEvent.click(screen.getByRole('button', { name: dictionaries.en.downloads.retry }));
    expect(await screen.findByRole('link', { name: /Download PCLink-Windows/ })).toBeInTheDocument();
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
