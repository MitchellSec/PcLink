import { Link } from 'react-router-dom';
import { useI18n } from '../i18n/I18nContext';
import { InstallIcon } from '../components/InstallIcon';
import { INSTALLER_URL } from '../lib/config';

export function Home() {
  const { t } = useI18n();
  const h = t.home;
  return (
    <>
      <section className="container hero">
        <div className="hero-text">
          <span className="eyebrow rise">{h.eyebrow}</span>
          <h1 className="rise rise-2">{h.title}</h1>
          <p className="lead rise rise-3">{h.lead}</p>
          <div className="cta-row rise rise-4">
            {INSTALLER_URL ? (
              <a className="btn btn-primary" href={INSTALLER_URL}><InstallIcon /> {t.downloads.installerButton}</a>
            ) : (
              <Link className="btn btn-primary" to="/downloads">{t.common.downloadWindows} <Arrow /></Link>
            )}
            <Link className="btn btn-outline" to="/docs">{t.common.learnMore}</Link>
          </div>
          <ul className="facts">
            {h.facts.map((f) => (
              <li key={f}>{f}</li>
            ))}
          </ul>
          <p className="status" role="note">
            <span className="dot" aria-hidden="true" />
            {h.status}
          </p>
        </div>
        <Demo />
      </section>

      <section className="section">
        <div className="container stack" style={{ gap: 48 }}>
          <div className="section-head">
            <span className="eyebrow">{h.connectEyebrow}</span>
            <h2>{h.connectTitle}</h2>
            <p className="lead">{h.connectLead}</p>
          </div>
          <ol className="steps">
            {h.steps.map((s) => (
              <li key={s.title} className="step">
                <h3>{s.title}</h3>
                <p>{s.body}</p>
              </li>
            ))}
          </ol>
        </div>
      </section>

      <section className="section">
        <div className="container stack" style={{ gap: 48 }}>
          <div className="section-head">
            <span className="eyebrow">{h.whatEyebrow}</span>
            <h2>{h.whatTitle}</h2>
          </div>
          <ul className="rows">
            {h.whatItems.map((w) => (
              <li key={w.title}>
                <h3>{w.title}</h3>
                <p>{w.body}</p>
              </li>
            ))}
          </ul>
          <Link className="see-all" to="/features">{h.seeAll} <Arrow /></Link>
        </div>
      </section>

      <section className="section">
        <div className="container principles-wrap">
          <div className="section-head" style={{ alignContent: 'start' }}>
            <span className="eyebrow">{h.principlesEyebrow}</span>
            <h2>{h.principlesTitle}</h2>
          </div>
          <ul className="principles">
            {h.principles.map((p) => (
              <li key={p.title}>
                <h3>{p.title}</h3>
                <p>{p.body}</p>
              </li>
            ))}
          </ul>
        </div>
      </section>

      <section className="section cta-section">
        <div className="container">
          <div className="cta-band">
            <div className="section-head">
              <h2>{h.ctaTitle}</h2>
              <p>{h.ctaBody}</p>
            </div>
            <Link className="btn btn-primary" to="/downloads">{h.ctaButton} <Arrow /></Link>
          </div>
        </div>
      </section>
    </>
  );
}

function Arrow() {
  return (
    <svg className="arrow" width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M3 8h10M9 4l4 4-4 4" />
    </svg>
  );
}

/** Conceptual illustration: a Windows PC and the planned Android dashboard, joined by the session link. Simulated values. */
function Demo() {
  const { t } = useI18n();
  const d = t.demo;
  return (
    <figure className="scene" aria-label={d.label}>
      <div className="scene-grid" aria-hidden="true" />
      <div className="pc" aria-hidden="true">
        <div className="pc-bar"><i /><i /><i /><span>{d.deviceName}</span></div>
        <div className="pc-screen">
          <div className="pc-pane chart">
            <svg viewBox="0 0 120 60" preserveAspectRatio="none">
              <path d="M0 48 L12 44 L24 50 L36 34 L48 38 L60 22 L72 30 L84 26 L96 36 L108 24 L120 28" fill="none" stroke="var(--primary)" strokeWidth="1.6" vectorEffect="non-scaling-stroke" />
            </svg>
          </div>
          <div className="pc-pane"><b /><b /><b /><b /></div>
          <div className="pc-pane"><b /><b /><b /></div>
        </div>
        <div className="pc-task"><span className="tray">{d.sessionTray}</span><span>Windows 11</span></div>
      </div>
      <svg className="link-line" viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
        <path d="M40 62 C 52 62, 50 78, 62 78" vectorEffect="non-scaling-stroke" />
      </svg>
      <div className="phone" aria-hidden="true">
        <div className="phone-inner">
          <div className="phone-notch" />
          <div className="phone-head">
            <strong>{d.deviceName}</strong>
            <span className="pill"><span className="dot" />{d.online}</span>
          </div>
          <span className="route">{d.direct} · 18 ms</span>
          <div className="tiles">
            <Tile label={d.cpu} value="23" unit="%" fill={23} />
            <Tile label={d.gpuTemp} value="54" unit="°C" fill={54} />
            <Tile label={d.ram} value="61" unit="%" fill={61} />
            <Tile label={d.disk} value="48" unit="%" fill={48} />
          </div>
          <div className="spark">
            <span className="label">{d.cpuHistory}</span>
            <svg viewBox="0 0 120 28" preserveAspectRatio="none" style={{ width: '100%', height: 30 }}>
              <path className="area" d="M0 20 L10 18 L20 22 L30 14 L40 16 L50 9 L60 13 L70 11 L80 17 L90 12 L100 15 L110 10 L120 13 L120 28 L0 28 Z" />
              <path className="line" d="M0 20 L10 18 L20 22 L30 14 L40 16 L50 9 L60 13 L70 11 L80 17 L90 12 L100 15 L110 10 L120 13" fill="none" strokeWidth="1.6" vectorEffect="non-scaling-stroke" />
            </svg>
          </div>
          <div className="demo-actions">
            <span>{d.actions.desktop}</span>
            <span>{d.actions.files}</span>
            <span>{d.actions.power}</span>
          </div>
        </div>
      </div>
      <figcaption>{d.caption}</figcaption>
    </figure>
  );
}

function Tile({ label, value, unit, fill }: { label: string; value: string; unit: string; fill: number }) {
  return (
    <div className="tile">
      <div className="label">{label}</div>
      <div className="value tabular">{value}<small>{unit}</small></div>
      <div className="bar"><i style={{ width: `${fill}%` }} /></div>
    </div>
  );
}
