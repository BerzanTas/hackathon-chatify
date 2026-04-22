import type { UUID } from '@/types/api';

// Backend returns a relative downloadUrl like "/attachments/{id}". Since we serve
// same-origin, the browser can use it directly. We also expose a helper.
export function attachmentUrl(id: UUID): string {
  return `/attachments/${id}`;
}
