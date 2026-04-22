import type { PresenceState } from '@/types/api';
import { cn } from '@/lib/cn';

// Always-visible solid colored dot — green/yellow/grey for ONLINE/AFK/OFFLINE.
// The earlier text-glyph implementation (●/◐/○) rendered the offline ring as
// near-blank at 12 px and made AFK visually indistinguishable from OFFLINE,
// so users reported "there is no yellow AFK indicator". A filled pill with a
// thin contrast ring guarantees all three states are legible at any size and
// against either theme.
const map: Record<PresenceState, { label: string; bg: string }> = {
  ONLINE: { label: 'online', bg: 'bg-presence-online' },
  AFK: { label: 'AFK', bg: 'bg-presence-afk' },
  OFFLINE: { label: 'offline', bg: 'bg-presence-offline' },
};

export function PresenceDot({
  state,
  className,
  withLabel,
  size = 10,
}: {
  state: PresenceState;
  className?: string;
  withLabel?: boolean;
  size?: number;
}) {
  const { label, bg } = map[state];
  return (
    <span
      className={cn('inline-flex items-center gap-1.5 text-xs leading-none', className)}
      aria-label={label}
      title={label}
    >
      <span
        className={cn('inline-block shrink-0 rounded-full ring-1 ring-black/15 dark:ring-white/15', bg)}
        style={{ width: size, height: size }}
        aria-hidden
      />
      {withLabel && <span className="text-muted-foreground">{label}</span>}
    </span>
  );
}
