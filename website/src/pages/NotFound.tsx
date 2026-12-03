import { Link } from 'react-router-dom';
import { useI18n } from '../i18n/I18nContext';

export function NotFound() {
  const { t } = useI18n();
  return (
    <div className="container page-head" style={{ paddingBottom: 80 }}>
      <h1>{t.notFound.title}</h1>
      <p className="lead">{t.notFound.body}</p>
      <Link to="/">{t.notFound.back}</Link>
    </div>
  );
}
