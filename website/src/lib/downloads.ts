export type Platform = 'windows' | 'android';

export interface DownloadFile {
  platform: Platform;
  name: string;
  url: string;
  size: number;
  sha256: string;
}

export interface DownloadManifest {
  version: string;
  channel: 'preview' | 'stable';
  publishedAt: string;
  files: DownloadFile[];
  checksumsUrl?: string;
}

export class ManifestError extends Error {
  constructor(public readonly reason: 'network' | 'invalid' | 'status', message: string) {
    super(message);
  }
}

const SHA256 = /^[0-9a-f]{64}$/;
/** Only same-site paths: the manifest must never be able to point a download at another host. */
const LOCAL_PATH = /^\/dl\/[A-Za-z0-9_-][A-Za-z0-9._-]*$/;

/** Validates untrusted JSON into a manifest; returns null when the shape is wrong. */
export function parseManifest(data: unknown): DownloadManifest | null {
  if (!data || typeof data !== 'object') return null;
  const m = data as Record<string, unknown>;
  if (typeof m.version !== 'string' || !/^[0-9A-Za-z.+-]{1,64}$/.test(m.version)) return null;
  if (m.channel !== 'preview' && m.channel !== 'stable') return null;
  if (typeof m.publishedAt !== 'string' || Number.isNaN(Date.parse(m.publishedAt))) return null;
  if (!Array.isArray(m.files)) return null;
  const files: DownloadFile[] = [];
  for (const f of m.files as unknown[]) {
    if (!f || typeof f !== 'object') return null;
    const x = f as Record<string, unknown>;
    if (x.platform !== 'windows' && x.platform !== 'android') return null;
    if (typeof x.name !== 'string' || typeof x.url !== 'string' || !LOCAL_PATH.test(x.url)) return null;
    if (typeof x.size !== 'number' || !Number.isFinite(x.size) || x.size <= 0) return null;
    if (typeof x.sha256 !== 'string' || !SHA256.test(x.sha256)) return null;
    files.push({ platform: x.platform, name: x.name, url: x.url, size: x.size, sha256: x.sha256 });
  }
  const checksumsUrl = typeof m.checksumsUrl === 'string' && LOCAL_PATH.test(m.checksumsUrl) ? m.checksumsUrl : undefined;
  return { version: m.version, channel: m.channel, publishedAt: m.publishedAt, files, checksumsUrl };
}

/** Fetches the manifest. Resolves null when no build has been published (404). */
export async function fetchManifest(url: string, signal?: AbortSignal): Promise<DownloadManifest | null> {
  let res: Response;
  try {
    res = await fetch(url, { signal, cache: 'no-cache', headers: { Accept: 'application/json' } });
  } catch (e) {
    if ((e as Error).name === 'AbortError') throw e;
    throw new ManifestError('network', 'network error');
  }
  if (res.status === 404) return null;
  if (!res.ok) throw new ManifestError('status', `HTTP ${res.status}`);
  let body: unknown;
  try {
    body = await res.json();
  } catch {
    // SPA fallbacks answer unknown paths with index.html: treat as "nothing published".
    return null;
  }
  const manifest = parseManifest(body);
  if (!manifest) throw new ManifestError('invalid', 'invalid manifest');
  return manifest;
}

export function formatBytes(bytes: number, locale: string): string {
  const units = ['B', 'KB', 'MB', 'GB'];
  let v = bytes;
  let i = 0;
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024;
    i++;
  }
  return `${new Intl.NumberFormat(locale, { maximumFractionDigits: i === 0 ? 0 : 1 }).format(v)} ${units[i]}`;
}

/** Replaces {key} placeholders. */
export function fill(template: string, values: Record<string, string>): string {
  return template.replace(/\{(\w+)\}/g, (m, k: string) => values[k] ?? m);
}
