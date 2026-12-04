import type { ReactNode } from 'react';
import { useI18n } from '../i18n/I18nContext';
import { GITHUB_URL, ISSUES_URL, LICENSE_URL } from '../lib/config';

export function About() {
  const { t } = useI18n();
  const a = t.about;
  return (
    <div className="container">
      <header className="page-head">
        <span className="eyebrow">{t.nav.about}</span>
        <h1>{a.title}</h1>
        <p className="lead">{a.lead}</p>
      </header>
      <div className="about-list">
        <Item title={a.projectTitle}>{a.projectBody.map((p) => <p key={p}>{p}</p>)}</Item>
        <Item title={a.licenseTitle}>
          <p>{a.licenseBody}</p>
          {LICENSE_URL && <a href={LICENSE_URL}>{a.licenseLink}</a>}
        </Item>
        <Item title={a.contributeTitle}>
          {a.contributeBody.map((p) => <p key={p}>{p}</p>)}
          {ISSUES_URL && <a href={ISSUES_URL}>{a.contributeLink}</a>}
        </Item>
        <Item title={a.notTitle}><p>{a.notBody}</p></Item>
        {GITHUB_URL && (
          <Item title={a.sourceTitle}>
            <p>{a.sourceBody}</p>
            <a href={GITHUB_URL}>{a.sourceLink}</a>
          </Item>
        )}
      </div>
    </div>
  );
}

function Item({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="about-item">
      <h2>{title}</h2>
      <div className="stack">{children}</div>
    </section>
  );
}
