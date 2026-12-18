import { Link } from 'react-router-dom';
import { useI18n } from '../i18n/I18nContext';
import { InstallIcon } from '../components/InstallIcon';
import { APK_URL, BUNDLE_URL, CHECKSUMS_URL, GITHUB_URL, INSTALLER_URL, MANUAL_URL, SOURCE_ZIP_URL } from '../lib/config';

/**
 * "Get PC Link": the source code (to build and run the personal server on your own PC) and the Android app,
 * with the step-by-step. Both files are published with this site by scripts/deploy-website.ps1.
 */
export function Downloads() {
  const { t } = useI18n();
  const d = t.downloads;
  const clone = GITHUB_URL ? `git clone ${GITHUB_URL}.git` : null;

  return (
    <div className="container">
      <header className="page-head">
        <h1>{d.title}</h1>
        <p className="lead">{d.lead}</p>
        <div className="row" style={{ display: 'flex', flexWrap: 'wrap', gap: 12, marginTop: 20 }}>
          {INSTALLER_URL && (
            <a className="btn btn-primary" href={INSTALLER_URL}><InstallIcon /> {d.installerButton}</a>
          )}
          <a className="btn btn-outline" href={APK_URL} download>{d.apkButton}</a>
          <a className={INSTALLER_URL ? 'btn btn-outline' : 'btn btn-primary'} href={SOURCE_ZIP_URL} download>{d.sourceButton}</a>
        </div>
        {INSTALLER_URL && <p className="muted" style={{ fontSize: 14, marginTop: 10 }}>{d.installerNote}</p>}
      </header>
      <div className="stack" style={{ gap: 16, padding: '32px 0 56px', maxWidth: 860 }}>
        <section className="card stack" aria-labelledby="bundle-title">
          <h2 id="bundle-title" style={{ fontSize: 22 }}>{d.bundleTitle}</h2>
          <p className="muted">{d.bundleBody}</p>
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 12 }}>
            {BUNDLE_URL && <a className="btn btn-outline" href={BUNDLE_URL}>{d.bundleButton}</a>}
            <a className="btn btn-outline" href={MANUAL_URL} target="_blank" rel="noreferrer">{d.manualButton}</a>
          </div>
          <p className="muted" style={{ fontSize: 14 }}>{d.bundleNote}</p>
        </section>
        <h2 style={{ fontSize: 22, marginTop: 16 }}>{d.buildTitle}</h2>
        <section className="card stack">
          <h2 style={{ fontSize: 22 }}>{d.prereqTitle}</h2>
          <ul className="dl-steps">
            {d.prereqs.map((p) => <li key={p}>{p}</li>)}
          </ul>
        </section>

        <ol className="stack" style={{ gap: 16, listStyle: 'none', padding: 0, margin: 0 }}>
          {d.steps.map((step, i) => {
            const download = 'download' in step ? step.download : undefined;
            const code = 'code' in step ? step.code : undefined;
            return (
              <li key={step.title} className="card stack">
                <h2 style={{ fontSize: 20 }}>
                  <span className="mono muted">{String(i + 1).padStart(2, '0')}</span> {step.title}
                </h2>
                <p className="muted">{step.body}</p>
                {download && (
                  <div>
                    <a className="btn btn-primary" href={download === 'apk' ? APK_URL : SOURCE_ZIP_URL} download>
                      {download === 'apk' ? d.apkButton : d.sourceButton}
                    </a>
                  </div>
                )}
                {download === 'source' && clone && (
                  <>
                    <p className="muted">{d.orClone}</p>
                    <pre><code>{clone}</code></pre>
                  </>
                )}
                {code && <pre><code>{code}</code></pre>}
              </li>
            );
          })}
        </ol>

        <section className="card stack notice">
          <p className="muted">{d.closeNote}</p>
          <div className="stack" style={{ gap: 4 }}>
            <Link to="/docs/installation">{d.guide}</Link>
            <Link to="/docs/tailscale">{d.tailscale}</Link>
            <a href={CHECKSUMS_URL}>{d.checksums}</a>
            {GITHUB_URL && <a href={GITHUB_URL}>{t.common.github}</a>}
          </div>
        </section>
      </div>
    </div>
  );
}
