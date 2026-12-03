import { useI18n } from '../i18n/I18nContext';
import { GITHUB_URL, ISSUES_URL, LICENSE_URL } from '../lib/config';

export function About() {
  const { t } = useI18n();
  const a = t.about;
  return (
    <div className="container">
      <header className="page-head">
        <h1>{a.title}</h1>
        <p className="lead">{a.lead}</p>
      </header>
      <div className="grid grid-2" style={{ padding: '32px 0 56px' }}>
        <section className="card stack">
          <h2 style={{ fontSize: 22 }}>{a.projectTitle}</h2>
          {a.projectBody.map((p) => <p key={p}>{p}</p>)}
        </section>
        <section className="card stack">
          <h2 style={{ fontSize: 22 }}>{a.licenseTitle}</h2>
          <p>{a.licenseBody}</p>
          {LICENSE_URL && <a href={LICENSE_URL}>{a.licenseLink}</a>}
        </section>
        <section className="card stack">
          <h2 style={{ fontSize: 22 }}>{a.contributeTitle}</h2>
          {a.contributeBody.map((p) => <p key={p}>{p}</p>)}
          {ISSUES_URL && <a href={ISSUES_URL}>{a.contributeLink}</a>}
        </section>
        <section className="card stack">
          <h2 style={{ fontSize: 22 }}>{a.notTitle}</h2>
          <p>{a.notBody}</p>
        </section>
        {GITHUB_URL && (
          <section className="card stack">
            <h2 style={{ fontSize: 22 }}>{a.sourceTitle}</h2>
            <p>{a.sourceBody}</p>
            <a href={GITHUB_URL}>{a.sourceLink}</a>
          </section>
        )}
      </div>
    </div>
  );
}
