import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useI18n } from '../i18n/I18nContext';
import { DOWNLOADS_MANIFEST_URL, GITHUB_URL } from '../lib/config';
import { fetchManifest, fill, formatBytes, ManifestError, type DownloadFile, type DownloadManifest } from '../lib/downloads';

type State =
  | { kind: 'loading' }
  | { kind: 'empty' }
  | { kind: 'ready'; manifest: DownloadManifest }
  | { kind: 'error'; reason: string };

export function Downloads() {
  const { t, locale } = useI18n();
  const d = t.downloads;
  const [state, setState] = useState<State>({ kind: 'loading' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const ctrl = new AbortController();
    setState({ kind: 'loading' });
    fetchManifest(DOWNLOADS_MANIFEST_URL, ctrl.signal)
      .then((m) => setState(m && m.files.length ? { kind: 'ready', manifest: m } : { kind: 'empty' }))
      .catch((e: unknown) => {
        if ((e as Error).name === 'AbortError') return;
        setState({ kind: 'error', reason: e instanceof ManifestError && e.reason === 'network' ? d.errorNetwork : (e as Error).message });
      });
    return () => ctrl.abort();
  }, [attempt, d.errorNetwork]);

  const retry = useCallback(() => setAttempt((a) => a + 1), []);

  return (
    <div className="container">
      <header className="page-head">
        <h1>{d.title}</h1>
        <p className="lead">{d.lead}</p>
      </header>
      <div className="stack" style={{ gap: 16, padding: '32px 0 56px', maxWidth: 860 }}>
        {state.kind === 'loading' && <div className="skeleton" role="status" aria-label={d.loading} />}
        {state.kind === 'empty' && (
          <section className="card stack">
            <h2 style={{ fontSize: 22 }}>{d.emptyTitle}</h2>
            <p className="muted">{d.emptyBody}</p>
            {GITHUB_URL && <a href={GITHUB_URL}>{d.emptyAction}</a>}
          </section>
        )}
        {state.kind === 'error' && (
          <section className="card stack error" role="alert">
            <h2 style={{ fontSize: 22 }}>{d.errorTitle}</h2>
            <p className="muted">{fill(d.errorBody, { reason: state.reason })}</p>
            <div>
              <button type="button" className="btn btn-outline" onClick={retry}>{d.retry}</button>
            </div>
          </section>
        )}
        {state.kind === 'ready' && <Release manifest={state.manifest} locale={locale} />}
      </div>
    </div>
  );
}

function Release({ manifest, locale }: { manifest: DownloadManifest; locale: string }) {
  const { t } = useI18n();
  const d = t.downloads;
  const windows = manifest.files.find((f) => f.platform === 'windows');
  const android = manifest.files.find((f) => f.platform === 'android');
  const date = new Intl.DateTimeFormat(locale, { dateStyle: 'long' }).format(new Date(manifest.publishedAt));

  return (
    <>
      <div className="dl-head">
        <div className="stack" style={{ gap: 4 }}>
          <span className="muted">{d.latest}</span>
          <h2 className="mono" style={{ fontSize: 22 }}>v{manifest.version}</h2>
          <span className="muted">{fill(d.publishedOn, { date })}</span>
        </div>
        {manifest.channel === 'preview' && <span className="badge badge-warn">{d.previewBadge}</span>}
      </div>

      {manifest.channel === 'preview' && (
        <section className="card stack notice">
          <h3>{d.previewTitle}</h3>
          {d.previewBody.map((p) => <p key={p} className="muted">{p}</p>)}
          <Link to="/docs/installation">{d.previewDocs}</Link>
        </section>
      )}

      <div className="grid grid-2">
        <PlatformCard platform="windows" title={d.windows} hint={d.windowsHint} steps={d.windowsSteps} file={windows} locale={locale} missing={d.notInRelease} />
        <PlatformCard platform="android" title={d.android} hint={d.androidHint} steps={d.androidSteps} file={android} locale={locale} missing={d.androidNotYet} />
      </div>

      <section className="card stack">
        <h3>{d.checksums}</h3>
        <p className="muted">{d.checksumsHint}</p>
        {manifest.files.map((f) => (
          <div key={f.name} className="hash"><span className="muted">{f.name}</span><br />{f.sha256}</div>
        ))}
        <h4 style={{ margin: '8px 0 0' }}>{d.verifyWindows}</h4>
        <pre><code>{`Get-FileHash .\\${windows?.name ?? 'PCLink-Windows.zip'} -Algorithm SHA256`}</code></pre>
        <h4 style={{ margin: '8px 0 0' }}>{d.verifyOther}</h4>
        <pre><code>{`sha256sum ${windows?.name ?? 'PCLink-Windows.zip'}`}</code></pre>
        {manifest.checksumsUrl && <a href={manifest.checksumsUrl}>SHA256SUMS.txt</a>}
      </section>
    </>
  );
}

function PlatformCard({ platform, title, hint, steps, file, locale, missing }: {
  platform: 'windows' | 'android'; title: string; hint: string; steps: readonly string[];
  file: DownloadFile | undefined; locale: string; missing: string;
}) {
  const { t } = useI18n();
  return (
    <section className={file ? 'card dl-card' : 'card dl-card unavailable'}>
      <div className="dl-app">
        <img src="/icon-512.png" alt="" width={56} height={56} className="dl-icon" />
        <div className="stack" style={{ gap: 2 }}>
          <h3>PC Link</h3>
          <span className="dl-platform"><PlatformGlyph platform={platform} />{title}</span>
        </div>
      </div>
      {file ? (
        <>
          <p className="muted">{hint}</p>
          <div>
            <a className="btn btn-primary" href={file.url} download={file.name}>
              {fill(t.downloads.download, { name: file.name })}
            </a>
          </div>
          <span className="muted mono tabular">{formatBytes(file.size, locale)}</span>
          <ol className="dl-steps">
            {steps.map((st) => <li key={st}>{st}</li>)}
          </ol>
        </>
      ) : (
        <p className="muted">{missing}</p>
      )}
    </section>
  );
}

function PlatformGlyph({ platform }: { platform: 'windows' | 'android' }) {
  return platform === 'windows' ? (
    <svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true" fill="currentColor">
      <path d="M1 2.5 6.8 1.7v5.6H1zM7.6 1.6 15 .6v6.7H7.6zM1 8.1h5.8v5.6L1 12.9zM7.6 8.1H15v6.8l-7.4-1z" />
    </svg>
  ) : (
    <svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true" fill="currentColor">
      <path d="M3 6.5h10v6a1 1 0 0 1-1 1h-1v2h-1.5v-2h-3v2H5v-2H4a1 1 0 0 1-1-1zM3.2 5.5a4.9 4.9 0 0 1 2.3-3.3l-.8-1.3.5-.3.8 1.3a5 5 0 0 1 4 0l.8-1.3.5.3-.8 1.3a4.9 4.9 0 0 1 2.3 3.3zM6 3.6a.6.6 0 1 0 0 1.2.6.6 0 0 0 0-1.2m4 0a.6.6 0 1 0 0 1.2.6.6 0 0 0 0-1.2M1 7h1.4v4.5H1zM13.6 7H15v4.5h-1.4z" />
    </svg>
  );
}
