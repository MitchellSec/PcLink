import { useI18n } from '../i18n/I18nContext';
import { ROADMAP_URL } from '../lib/config';

export function Features() {
  const { t } = useI18n();
  const f = t.features;
  return (
    <div className="container">
      <header className="page-head">
        <span className="eyebrow">{t.nav.features}</span>
        <h1>{f.title}</h1>
        <p className="lead">{f.lead}</p>
        <p className="badge badge-warn" style={{ justifySelf: 'start' }}>
          {ROADMAP_URL ? <a href={ROADMAP_URL} style={{ color: 'inherit' }}>{f.roadmapNote}</a> : f.roadmapNote}
        </p>
      </header>
      <ol className="feature-list">
        {f.sections.map((s) => (
          <li key={s.id} id={s.id} className="feature">
            <h2>{s.title}</h2>
            <div className="feature-body">
              <p>{s.body}</p>
              <ul>
                {s.points.map((p) => (
                  <li key={p}>{p}</li>
                ))}
              </ul>
            </div>
          </li>
        ))}
      </ol>
    </div>
  );
}
