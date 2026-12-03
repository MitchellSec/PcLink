import { NavLink, useParams } from 'react-router-dom';
import Markdown from 'react-markdown';
import { useI18n } from '../i18n/I18nContext';
import { DOC_PAGES, findDoc } from '../lib/docs';

export function Docs() {
  const { t } = useI18n();
  const { slug } = useParams();
  const doc = findDoc(slug ?? DOC_PAGES[0]!.slug);

  return (
    <div className="container">
      <header className="page-head">
        <h1>{t.docs.title}</h1>
        <p className="lead">{t.docs.lead}</p>
      </header>
      <div className="docs">
        <nav className="docs-nav" aria-label={t.docs.topics}>
          {DOC_PAGES.map((p, i) => (
            <NavLink
              key={p.slug}
              to={`/docs/${p.slug}`}
              className={({ isActive }) => (isActive || (!slug && i === 0) ? 'active' : undefined)}
            >
              {t.docs.pages[p.slug]}
            </NavLink>
          ))}
        </nav>
        <article className="prose">
          {doc ? (
            <Markdown
              components={{
                // Docs are our own files, but links to repository-relative markdown files have no page here.
                a: ({ href, children }) =>
                  href && /^https?:\/\//.test(href) ? <a href={href} rel="noreferrer">{children}</a> : <span>{children}</span>,
              }}
            >
              {doc.content}
            </Markdown>
          ) : (
            <p>{t.docs.notFound}</p>
          )}
        </article>
      </div>
    </div>
  );
}
