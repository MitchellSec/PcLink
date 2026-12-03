import installation from '../../../docs/installation/windows-preview.md?raw';
import selfHosting from '../../../docs/installation/free-deployment.md?raw';
import tailscale from '../../../docs/tutorials/tailscale.md?raw';
import wakeOnLan from '../../../docs/tutorials/wake-on-lan.md?raw';
import troubleshooting from '../../../docs/troubleshooting/README.md?raw';
import type { Dictionary } from '../i18n/dictionaries';

export type DocSlug = keyof Dictionary['docs']['pages'];

export interface DocPage {
  slug: DocSlug;
  content: string;
}

/**
 * Documentation pages, bundled from the repository's docs/ folder at build time (each file is bilingual).
 * Topics without a written page yet (pairing, WebRTC/TURN, gamer mode, FAQ) are not listed.
 */
export const DOC_PAGES: readonly DocPage[] = [
  { slug: 'installation', content: installation },
  { slug: 'self-hosting', content: selfHosting },
  { slug: 'tailscale', content: tailscale },
  { slug: 'wake-on-lan', content: wakeOnLan },
  { slug: 'troubleshooting', content: troubleshooting },
];

export function findDoc(slug: string): DocPage | undefined {
  return DOC_PAGES.find((p) => p.slug === slug);
}
