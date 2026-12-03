/** PC Link mark (assets/branding/logo-mark.svg); the outline follows the text colour for both themes. */
export function LogoMark() {
  return (
    <svg viewBox="0 0 64 64" aria-hidden="true" focusable="false">
      <g fill="none" strokeLinecap="round" strokeLinejoin="round">
        <g stroke="var(--ink)" strokeWidth="4">
          <rect x="4" y="10" width="34" height="24" rx="4" />
          <path d="M3 41H41" />
          <rect x="45" y="26" width="15" height="30" rx="4" />
        </g>
        <path d="M24 22L52 41" stroke="var(--primary)" strokeWidth="4.5" />
      </g>
    </svg>
  );
}
