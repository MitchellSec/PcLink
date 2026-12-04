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
