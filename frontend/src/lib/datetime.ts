import { format, formatDistanceToNowStrict, isToday, isYesterday } from 'date-fns';

export function formatMessageTime(iso: string): string {
  const d = new Date(iso);
  if (isToday(d)) return format(d, 'HH:mm');
  if (isYesterday(d)) return `Yesterday ${format(d, 'HH:mm')}`;
  return format(d, 'yyyy-MM-dd HH:mm');
}

export function formatRelative(iso: string): string {
  return formatDistanceToNowStrict(new Date(iso), { addSuffix: true });
}

export function formatSessionTime(iso: string): string {
  return format(new Date(iso), 'yyyy-MM-dd HH:mm');
}
