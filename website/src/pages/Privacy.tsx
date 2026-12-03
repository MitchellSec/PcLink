import { useI18n } from '../i18n/I18nContext';

export function Privacy() {
  const { t } = useI18n();
  const p = t.privacy;
  return (
    <div className="container">
      <header className="page-head">
        <h1>{p.title}</h1>
        <p className="muted">{p.updated}</p>
        <p className="lead">{p.lead}</p>
      </header>
      <div className="prose" style={{ padding: '24px 0 56px' }}>
        {p.sections.map((s) => (
          <section key={s.title} className="stack">
            <h2>{s.title}</h2>
            {'list' in s && s.list && (
              <ul>
                {s.list.map((li) => <li key={li}>{li}</li>)}
              </ul>
            )}
            {'paragraphs' in s && s.paragraphs?.map((para) => <p key={para}>{para}</p>)}
          </section>
        ))}
      </div>
    </div>
  );
}
