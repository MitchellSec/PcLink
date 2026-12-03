const DEFAULT_REPO = 'pclink-project/PC-Link';

function sanitizeRepo(value: string | undefined): string {
  const v = (value ?? '').trim();
  return /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(v) ? v : DEFAULT_REPO;
}

export const GITHUB_REPO = sanitizeRepo(import.meta.env.VITE_GITHUB_REPO);
export const GITHUB_URL = `https://github.com/${GITHUB_REPO}`;
export const RELEASES_URL = `${GITHUB_URL}/releases`;
export const ISSUES_URL = `${GITHUB_URL}/issues`;
export const LICENSE_URL = `${GITHUB_URL}/blob/main/LICENSE`;
export const ROADMAP_URL = `${GITHUB_URL}/blob/main/ROADMAP.md`;
export const LATEST_RELEASE_API = `https://api.github.com/repos/${GITHUB_REPO}/releases/latest`;
