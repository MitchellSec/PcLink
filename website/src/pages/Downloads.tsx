import { Link } from 'react-router-dom';
import { useI18n } from '../i18n/I18nContext';
import { GITHUB_URL } from '../lib/config';

/**
 * "Get the code" page. PC Link is shared as source only: no prebuilt binaries are hosted. Each person builds the
 * Windows installer and the Android app and runs a personal server on their own PC.
 */
export function Downloads() {
  const { t } = useI18n();
  const d = t.downloads;
  const clone = GITHUB_URL ? `git clone ${GITHUB_URL}.git\ncd ${GITHUB_URL.split('/').pop()}` : null;

  return (
    <div className="container">
      <header className="page-head">
        <h1>{d.title}</h1>
        <p className="lead">{d.lead}</p>
      </header>
      <div className="stack" style={{ gap: 16, padding: '32px 0 56px', maxWidth: 860 }}>
        <section className="card stack">
          <h2 style={{ fontSize: 22 }}>{d.prereqTitle}</h2>
          <ul className="dl-steps">
            {d.prereqs.map((p) => <li key={p}>{p}</li>)}
          </ul>
        </section>

        <ol className="stack" style={{ gap: 16, listStyle: 'none', padding: 0, margin: 0 }}>
          {d.steps.map((step, i) => {
            const code = i === 0 ? clone : 'code' in step ? step.code : null;
            return (
              <li key={step.title} className="card stack">
                <h2 style={{ fontSize: 20 }}>
                  <span className="mono muted">{String(i + 1).padStart(2, '0')}</span> {step.title}
                </h2>
                <p className="muted">{step.body}</p>
                {code && <pre><code>{code}</code></pre>}
                {i === 0 && (GITHUB_URL ? <a href={GITHUB_URL}>{t.common.github}</a> : <p className="muted">{d.noRepo}</p>)}
              </li>
            );
          })}
        </ol>

        <section className="card stack notice">
          <p className="muted">{d.closeNote}</p>
          <div className="stack" style={{ gap: 4 }}>
            <Link to="/docs/installation">{d.guide}</Link>
            <Link to="/docs/tailscale">{d.tailscale}</Link>
          </div>
        </section>
      </div>
    </div>
  );
}
