function sanitizeRepo(value: string | undefined): string | null {
  const v = (value ?? '').trim();
  return /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(v) ? v : null;
}

/**
 * Public GitHub repository (owner/name), or null while the source is not public. Every GitHub link on the site is
 * hidden when this is null, so the site never points visitors at a page that does not exist.
 */
export const GITHUB_REPO = sanitizeRepo(import.meta.env.VITE_GITHUB_REPO);
export const GITHUB_URL = GITHUB_REPO ? `https://github.com/${GITHUB_REPO}` : null;
export const ISSUES_URL = GITHUB_URL ? `${GITHUB_URL}/issues` : null;
export const LICENSE_URL = GITHUB_URL ? `${GITHUB_URL}/blob/main/LICENSE` : null;
export const ROADMAP_URL = GITHUB_URL ? `${GITHUB_URL}/blob/main/ROADMAP.md` : null;


/** Files published with the site by scripts/deploy-website.ps1 (fixed names: always the latest build). */
export const SOURCE_ZIP_URL = '/dl/PcLink-source.zip';
export const APK_URL = '/dl/PCLink-Android.apk';
export const CHECKSUMS_URL = '/dl/SHA256SUMS.txt';

/**
 * The ready-to-install bundle of the current release (1.0.1): Windows installer + Android app + PDF manual +
 * checksums, built by scripts/release-bundle.ps1 and published on the GitHub release (the manual also with the site).
 */
export const RELEASE_VERSION = '1.0.1';
/** A file of the current release on GitHub Releases (kept off the website: Vercel has storage and transfer limits). */
export function releaseAssetUrl(repoUrl: string | null, file: string): string | null {
  return repoUrl ? `${repoUrl}/releases/download/v${RELEASE_VERSION}/${file}` : null;
}
/** The Windows installer alone (149 MB) and the bundle ZIP; hidden while the repository is not public. */
export const INSTALLER_URL = releaseAssetUrl(GITHUB_URL, `PCLink-Setup-${RELEASE_VERSION}.exe`);
export const BUNDLE_URL = releaseAssetUrl(GITHUB_URL, `PCLink-${RELEASE_VERSION}.zip`);
export const MANUAL_URL = `/dl/Manual-PC-Link-${RELEASE_VERSION}.pdf`;
