import type { MessageKind, MessageResponse, PresenceState, UUID, IsoInstant } from './api';

export interface WsMessageEnvelope {
  kind: MessageKind;
  message: MessageResponse;
}

export interface PresenceEvent {
  userId: UUID;
  username: string;
  state: PresenceState;
  at: IsoInstant;
}
