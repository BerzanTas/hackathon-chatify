import axios, { AxiosError } from 'axios';
import type { ErrorResponse } from '@/types/api';

export class ApiError extends Error {
  status: number;
  code: string;
  fieldErrors?: Record<string, string>;
  retryAfterSeconds?: number;

  constructor(resp: ErrorResponse, retryAfterSeconds?: number) {
    super(resp.message || resp.code);
    this.status = resp.status;
    this.code = resp.code;
    this.retryAfterSeconds = retryAfterSeconds;
    if (resp.errors?.length) {
      this.fieldErrors = {};
      for (const e of resp.errors) this.fieldErrors[e.field] = e.message;
    }
  }
}

export function parseAxiosError(err: unknown): ApiError {
  if (axios.isAxiosError(err)) {
    const ax = err as AxiosError<ErrorResponse>;
    const body = ax.response?.data;
    const status = ax.response?.status ?? 0;
    const retryAfter = Number(ax.response?.headers?.['retry-after']);
    if (body && typeof body === 'object' && 'code' in body) {
      return new ApiError(body, isFinite(retryAfter) ? retryAfter : undefined);
    }
    return new ApiError(
      {
        timestamp: new Date().toISOString(),
        status,
        code: status === 0 ? 'NETWORK_ERROR' : 'UNKNOWN',
        message: ax.message || 'Request failed',
      },
      isFinite(retryAfter) ? retryAfter : undefined,
    );
  }
  if (err instanceof Error) {
    return new ApiError({
      timestamp: new Date().toISOString(),
      status: 0,
      code: 'UNKNOWN',
      message: err.message,
    });
  }
  return new ApiError({
    timestamp: new Date().toISOString(),
    status: 0,
    code: 'UNKNOWN',
    message: 'Unknown error',
  });
}
