// Backend DTOs — keep in exact sync with backend/src/main/java/**/dto/*.

export type UUID = string;
export type IsoInstant = string;

export type RoomVisibility = 'PUBLIC' | 'PRIVATE';
export type ParticipantRole = 'OWNER' | 'ADMIN' | 'MEMBER';
export type ConversationType = 'ROOM' | 'PERSONAL';
export type PresenceState = 'ONLINE' | 'AFK' | 'OFFLINE';
export type FriendshipStatus = 'PENDING' | 'ACCEPTED';
export type FriendshipDirection = 'INCOMING' | 'OUTGOING' | 'MUTUAL';
export type MessageKind = 'CREATED' | 'EDITED' | 'DELETED';

export interface ErrorResponse {
  timestamp: IsoInstant;
  status: number;
  code: string;
  message: string;
  errors?: { field: string; message: string }[];
}

export interface AuthUser {
  id: UUID;
  email: string;
  username: string;
}

export interface AuthResponse {
  accessToken: string;
  expiresInSeconds: number;
  user: AuthUser;
}

export interface SessionResponse {
  id: UUID;
  userAgent: string;
  ip: string;
  createdAt: IsoInstant;
  lastSeenAt: IsoInstant;
  expiresAt: IsoInstant;
  current: boolean;
}

export interface RoomResponse {
  id: UUID;
  name: string;
  description: string;
  visibility: RoomVisibility;
  createdAt: IsoInstant;
  updatedAt: IsoInstant;
  memberCount: number;
  viewerRole: ParticipantRole;
}

export interface RoomCatalogEntry {
  id: UUID;
  name: string;
  description: string;
  memberCount: number;
}

export interface MemberResponse {
  userId: UUID;
  username: string;
  role: ParticipantRole;
  joinedAt: IsoInstant;
}

export interface BanResponse {
  userId: UUID;
  username: string;
  bannedBy: UUID;
  bannedByUsername: string;
  createdAt: IsoInstant;
}

export interface InvitationResponse {
  roomId: UUID;
  roomName: string;
  userId: UUID;
  username: string;
  invitedBy: UUID;
  invitedByUsername: string;
  createdAt: IsoInstant;
}

export interface AttachmentResponse {
  id: UUID;
  originalFilename: string;
  mimeType: string;
  sizeBytes: number;
  image: boolean;
  comment: string | null;
  uploadedAt: IsoInstant;
  downloadUrl: string;
}

export interface ReplyToRef {
  id: UUID;
  senderId: UUID;
  senderUsername: string;
  snippet: string | null;
  deleted: boolean;
}

export interface MessageResponse {
  id: UUID;
  conversationId: UUID;
  senderId: UUID;
  senderUsername: string;
  content: string | null;
  edited: boolean;
  deleted: boolean;
  createdAt: IsoInstant;
  editedAt: IsoInstant | null;
  replyTo: ReplyToRef | null;
  attachments: AttachmentResponse[];
}

export interface MarkReadResponse {
  lastReadMessageId: UUID | null;
  unreadCount: number;
}

export interface MessagePreview {
  id: UUID;
  senderId: UUID;
  senderUsername: string;
  snippet: string;
  createdAt: IsoInstant;
}

export interface ConversationSummary {
  id: UUID;
  type: ConversationType;
  displayName: string;
  otherUserId: UUID | null;
  myRole: ParticipantRole;
  unreadCount: number;
  lastMessage: MessagePreview | null;
}

export interface RoomViewBlock {
  name: string;
  description: string;
  visibility: RoomVisibility;
  updatedAt: IsoInstant;
}

export interface DmViewBlock {
  otherUserId: UUID;
  otherUsername: string;
}

export interface ConversationView {
  id: UUID;
  type: ConversationType;
  createdAt: IsoInstant;
  memberCount: number;
  unreadCount: number;
  myRole: ParticipantRole;
  room: RoomViewBlock | null;
  dm: DmViewBlock | null;
}

export interface FriendshipResponse {
  otherUserId: UUID;
  otherUsername: string;
  status: FriendshipStatus;
  direction: FriendshipDirection;
  requestMessage: string | null;
  requestedAt: IsoInstant;
  respondedAt: IsoInstant | null;
}

export interface BlockResponse {
  blockedUserId: UUID;
  blockedUsername: string;
  createdAt: IsoInstant;
}
