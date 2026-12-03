import { afterEach, describe, expect, it, vi } from 'vitest';
import { fetchManifest, fill, formatBytes, ManifestError, parseManifest } from './downloads';

const valid = {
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

describe('parseManifest', () => {
  it('accepts the manifest written by the packaging script', () => {
    expect(parseManifest(valid)).toEqual(valid);
  });

  it.each([
    ['an external download url', { url: 'https://evil.example/x.zip' }],
    ['a protocol-relative url', { url: '//evil.example/x.zip' }],
    ['a javascript: url', { url: 'javascript:alert(1)' }],
    ['path traversal', { url: '/dl/../index.html' }],
    ['a bad hash', { sha256: 'abc' }],
    ['an uppercase hash', { sha256: valid.files[0]!.sha256.toUpperCase() }],
    ['an unknown platform', { platform: 'macos' }],
    ['a non-positive size', { size: 0 }],
  ])('rejects %s', (_label, override) => {
    expect(parseManifest({ ...valid, files: [{ ...valid.files[0], ...override }] })).toBeNull();
  });

  it.each([null, 'x', [], { ...valid, channel: 'beta' }, { ...valid, publishedAt: 'yesterday' }, { ...valid, version: '<b>' }])(
    'rejects malformed top level %#',
    (m) => expect(parseManifest(m)).toBeNull(),
  );

  it('drops a foreign checksums url instead of linking to it', () => {
    expect(parseManifest({ ...valid, checksumsUrl: 'https://evil.example/sums' })?.checksumsUrl).toBeUndefined();
  });
});

describe('fetchManifest', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('returns null when nothing is published (404)', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response('', { status: 404 })));
    await expect(fetchManifest('/dl/latest.json')).resolves.toBeNull();
  });

  it('returns null when an SPA fallback answers with HTML', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response('<!doctype html>', { status: 200 })));
    await expect(fetchManifest('/dl/latest.json')).resolves.toBeNull();
  });

  it('throws a network error when fetch fails', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('Failed to fetch'); }));
    await expect(fetchManifest('/x')).rejects.toMatchObject({ reason: 'network' });
  });

  it('throws on an invalid manifest', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => Response.json({ ...valid, files: [{ ...valid.files[0], url: 'https://evil' }] })));
    await expect(fetchManifest('/x')).rejects.toBeInstanceOf(ManifestError);
  });
});

describe('formatting', () => {
  it('formats sizes per locale', () => {
    expect(formatBytes(45390163, 'en')).toBe('43.3 MB');
    expect(formatBytes(45390163, 'pt-BR')).toBe('43,3 MB');
    expect(formatBytes(512, 'en')).toBe('512 B');
  });

  it('fills placeholders and keeps unknown ones', () => {
    expect(fill('Download {name} {x}', { name: 'a.zip' })).toBe('Download a.zip {x}');
  });
});
