import { Link } from 'react-router-dom';
import { useI18n } from '../i18n/I18nContext';

export function Home() {
  const { t } = useI18n();
  const h = t.home;
  return (
    <>
      <section className="container hero">
        <div className="hero-text">
          <h1>{h.title}</h1>
          <p className="lead">{h.lead}</p>
          <ul className="facts">
            {h.facts.map((f) => (
              <li key={f} className="badge">{f}</li>
            ))}
          </ul>
          <div className="cta-row">
            <Link className="btn btn-primary" to="/downloads">{t.common.downloadWindows}</Link>
            <Link className="btn btn-outline" to="/docs">{t.common.learnMore}</Link>
          </div>
          <p className="status" role="note">
            <span className="dot" style={{ background: 'var(--warning)', marginTop: 7, flex: 'none' }} aria-hidden="true" />
            {h.status}
          </p>
        </div>
        <Demo />
      </section>

      <section className="section">
        <div className="container stack" style={{ gap: 24 }}>
          <div className="section-head">
            <h2>{h.connectTitle}</h2>
            <p className="muted">{h.connectLead}</p>
          </div>
          <ol className="grid grid-3 steps" style={{ listStyle: 'none', padding: 0, margin: 0 }}>
            {h.steps.map((s) => (
              <li key={s.title} className="card step">
                <h3>{s.title}</h3>
                <p className="muted">{s.body}</p>
              </li>
            ))}
          </ol>
        </div>
      </section>

      <section className="section">
        <div className="container stack" style={{ gap: 24 }}>
          <h2>{h.whatTitle}</h2>
          <ul className="rows">
            {h.whatItems.map((w) => (
              <li key={w.title}>
                <h3>{w.title}</h3>
                <p className="muted">{w.body}</p>
              </li>
            ))}
          </ul>
          <Link to="/features">{h.seeAll}</Link>
        </div>
      </section>

      <section className="section">
        <div className="container stack" style={{ gap: 24 }}>
          <h2>{h.principlesTitle}</h2>
          <ul className="principles">
            {h.principles.map((p) => (
              <li key={p.title}>
                <h3>{p.title}</h3>
                <p className="muted">{p.body}</p>
              </li>
            ))}
          </ul>
        </div>
      </section>

      <section className="section">
        <div className="container">
          <div className="card cta-band" style={{ padding: 32 }}>
            <div className="section-head">
              <h2>{h.ctaTitle}</h2>
              <p className="muted">{h.ctaBody}</p>
            </div>
            <Link className="btn btn-primary" to="/downloads">{h.ctaButton}</Link>
          </div>
        </div>
      </section>
    </>
  );
}

/** Conceptual illustration of the planned Android dashboard; labelled as simulated. */
function Demo() {
  const { t } = useI18n();
  const d = t.demo;
  return (
    <figure className="demo" aria-label={d.label} style={{ margin: 0 }}>
      <div className="phone" aria-hidden="true">
        <div className="phone-head">
          <strong>{d.deviceName}</strong>
          <span className="badge"><span className="dot" />{d.online}</span>
        </div>
        <span className="muted" style={{ fontSize: 13 }}>{d.direct}</span>
        <div className="tiles">
          <Tile label={d.cpu} value="23%" />
          <Tile label={d.gpuTemp} value="54°C" />
          <Tile label={d.ram} value="61%" />
          <Tile label={d.disk} value="48%" />
        </div>
        <div className="spark">
          <span className="muted" style={{ fontSize: 12 }}>{d.cpuHistory}</span>
          <svg viewBox="0 0 120 28" preserveAspectRatio="none" style={{ width: '100%', height: 28 }}>
            <path d="M0 20 L10 18 L20 22 L30 14 L40 16 L50 9 L60 13 L70 11 L80 17 L90 12 L100 15 L110 10 L120 13" fill="none" strokeWidth="2" vectorEffect="non-scaling-stroke" />
          </svg>
        </div>
        <div className="demo-actions">
          <span>{d.actions.desktop}</span>
          <span>{d.actions.files}</span>
          <span>{d.actions.power}</span>
        </div>
      </div>
      <figcaption>{d.caption}</figcaption>
    </figure>
  );
}

function Tile({ label, value }: { label: string; value: string }) {
  return (
    <div className="tile">
      <div className="label">{label}</div>
      <div className="value tabular">{value}</div>
    </div>
  );
}
