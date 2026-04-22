import { cn } from '@/lib/cn';

function hashString(s: string): number {
  let h = 0;
  for (let i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) | 0;
  return Math.abs(h);
}

const palette = [
  'bg-rose-500',
  'bg-amber-500',
  'bg-lime-500',
  'bg-emerald-500',
  'bg-cyan-500',
  'bg-sky-500',
  'bg-indigo-500',
  'bg-fuchsia-500',
];

export function Avatar({ username, size = 32, className }: { username: string; size?: number; className?: string }) {
  const bg = palette[hashString(username) % palette.length];
  const initials = username.slice(0, 2).toUpperCase();
  return (
    <div
      style={{ width: size, height: size, fontSize: size * 0.4 }}
      className={cn(
        'inline-flex items-center justify-center rounded-full text-white font-semibold shrink-0',
        bg,
        className,
      )}
      aria-label={username}
      title={username}
    >
      {initials}
    </div>
  );
}
