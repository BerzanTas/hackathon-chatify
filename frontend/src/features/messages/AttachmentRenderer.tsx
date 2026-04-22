import { File as FileIcon, ImageIcon } from 'lucide-react';
import type { AttachmentResponse } from '@/types/api';
import { useAuthStore } from '@/stores/authStore';

function formatSize(bytes: number) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function withToken(url: string, token: string | null) {
  if (!token) return url;
  const sep = url.includes('?') ? '&' : '?';
  return `${url}${sep}access_token=${encodeURIComponent(token)}`;
}

export function AttachmentRenderer({ att }: { att: AttachmentResponse }) {
  const token = useAuthStore((s) => s.accessToken);
  const href = withToken(att.downloadUrl, token);
  if (att.image) {
    return (
      <figure className="flex flex-col gap-1">
        <a href={href} target="_blank" rel="noreferrer" title={att.originalFilename}>
          <img
            src={href}
            alt={att.originalFilename}
            className="max-h-96 max-w-sm rounded-md border object-contain"
            loading="lazy"
          />
        </a>
        {att.comment && <figcaption className="text-xs text-muted-foreground">{att.comment}</figcaption>}
      </figure>
    );
  }
  return (
    <a
      href={href}
      target="_blank"
      rel="noreferrer"
      className="flex max-w-sm items-center gap-3 rounded-md border bg-muted/40 p-2 text-sm hover:bg-muted"
    >
      <FileIcon className="h-6 w-6 text-muted-foreground" />
      <div className="min-w-0 flex-1">
        <p className="truncate font-medium">{att.originalFilename}</p>
        <p className="text-xs text-muted-foreground">
          {att.mimeType} · {formatSize(att.sizeBytes)}
        </p>
        {att.comment && <p className="mt-1 truncate text-xs">{att.comment}</p>}
      </div>
      <ImageIcon className="hidden" aria-hidden />
    </a>
  );
}
