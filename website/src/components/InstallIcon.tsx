/** A monitor with a down arrow: "install on the computer". Decorative; the button text says what it does. */
export function InstallIcon({ size = 20 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2"
      strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
      <rect x="2" y="3" width="20" height="14" rx="2" />
      <path d="M8 21h8M12 17v4M12 6v7M9 10l3 3 3-3" />
    </svg>
  );
}
