// Matches the backend constraints exactly (RegisterRequest, CreateRoomRequest).
export const USERNAME_REGEX = /^[a-zA-Z0-9][a-zA-Z0-9._-]{2,31}$/;
export const ROOM_NAME_REGEX = /^[A-Za-z0-9][A-Za-z0-9._-]{2,31}$/;

export const PASSWORD_MIN = 8;
export const PASSWORD_MAX = 128;

export const MESSAGE_MAX_BYTES = 3072; // §2.5.2 — 3 KB UTF-8 ceiling.

export const IMAGE_MAX_BYTES = 3 * 1024 * 1024; // 3 MB
export const FILE_MAX_BYTES = 20 * 1024 * 1024; // 20 MB
