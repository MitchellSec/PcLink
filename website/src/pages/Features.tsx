import { useI18n } from '../i18n/I18nContext';
import { ROADMAP_URL } from '../lib/config';

export function Features() {
  const { t } = useI18n();
  const f = t.features;
  return (
    <div className="container">
      <header className="page-head">
        <h1>{f.title}</h1>
        <p className="lead">{f.lead}</p>
        <p className="badge badge-warn" style={{ justifySelf: 'start' }}>
          {ROADMAP_URL ? <a href={ROADMAP_URL} style={{ color: 'inherit' }}>{f.roadmapNote}</a> : f.roadmapNote}
        </p>
      </header>
      <div className="grid grid-2" style={{ padding: '32px 0 56px' }}>
        {f.sections.map((s) => (
          <section key={s.id} id={s.id} className="card feature">
            <h2 style={{ fontSize: 22 }}>{s.title}</h2>
            <p className="muted">{s.body}</p>
            <ul>
              {s.points.map((p) => (
                <li key={p}>{p}</li>
              ))}
            </ul>
          </section>
        ))}
      </div>
    </div>
  );
}
