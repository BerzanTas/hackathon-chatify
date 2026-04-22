# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

**hackathon-chatify** — a full-stack chat application built for the AI Herders Jam hackathon.

## Structure

- `backend/` — server-side code
- `frontend/` — client-side code

## Commands

### Full stack (repo root)

First-time setup: `cp .env.example .env` (defaults work for local dev; real deployments should replace the secrets).

- `docker compose up` — start Postgres, Redis, RabbitMQ, MailHog, and the backend. Reads `.env` for configuration.
- `docker compose up -d --build backend` — rebuild the backend image and relaunch it.
- `docker compose down -v` — stop services and wipe named volumes (Postgres data, uploaded files, etc.).

### Backend (`backend/`)

- `mvn spring-boot:run` — run against infra from compose (expects Postgres on `localhost:5432`).
- `mvn verify` — full build + unit + integration tests (Testcontainers, requires Docker).
- `mvn package -DskipTests` — build the jar without tests.
- `mvn compile` — quick compile check.

### Endpoints (backend)

- `http://localhost:8081/actuator/health` — liveness/readiness (host port; container is 8080)
- `http://localhost:8025` — MailHog UI (inbox for dev emails)
- `http://localhost:15672` — RabbitMQ management UI (`chatify` / `chatify_dev`)

### Auth (M1)

Public routes: `POST /auth/register`, `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout`, `POST /auth/password/reset-request`, `POST /auth/password/reset-confirm`.
Authenticated routes (Bearer JWT): `POST /auth/password/change`, `GET /auth/sessions`, `DELETE /auth/sessions/{id}`.
Refresh token is an HttpOnly cookie (`chatify_refresh`) scoped to `/auth`. Access JWT is HS512, 15 min TTL. Refresh TTL slides 30 d on each use. Password reset tokens are one-shot, 1 h TTL, and the email is enqueued to RabbitMQ `email.outbound` → consumer sends via JavaMailSender → MailHog.

### Rooms (M2)

All routes authenticated. Rooms are a specialization of a unified `conversations` table — DMs will slot into the same structure in M3/M4.

- `POST /rooms` — create (name 3–32 chars, `^[A-Za-z0-9][A-Za-z0-9._-]{2,31}$`, visibility PUBLIC or PRIVATE). Caller becomes OWNER.
- `GET /rooms/public?q=&page=&size=` — public catalog with case-insensitive name/description search + member count.
- `GET /rooms/{id}` — details. Private rooms hidden from non-members (404).
- `PATCH /rooms/{id}` — owner-only: description, visibility.
- `DELETE /rooms/{id}` — owner-only. Cascades: participants, bans, invitations (and later messages + attachments).
- `POST /rooms/{id}/join` — public rooms: any authenticated user who isn't banned. Private rooms: consumes a pending invitation. Idempotent.
- `POST /rooms/{id}/leave` — any member except the owner (owner must delete instead).
- `GET /rooms/{id}/members` — list with roles.
- `PUT /rooms/{id}/members/{userId}/role` — admin/owner can change roles. Admins may only demote other admins to member (cannot demote owner, cannot promote members). Owner has full authority.
- `DELETE /rooms/{id}/members/{userId}` — admin/owner: atomic ban (drops participant + records `room_bans`). Owner cannot be banned.
- `GET /rooms/{id}/bans` — admin/owner: list with `bannedBy` usernames.
- `DELETE /rooms/{id}/bans/{userId}` — admin/owner: unban.
- `POST /rooms/{id}/invitations` — any member can invite by username (private rooms only; public rooms 400).
- `GET /rooms/{id}/invitations` — admin/owner: list pending.
- `DELETE /rooms/{id}/invitations/{userId}` — admin/owner: cancel pending invitation.
- `GET /users/me/rooms` — my memberships.
- `GET /users/me/invitations` — invitations waiting for me.

### Messaging (M3)

Rooms and DMs are the same `conversations` table under the hood — messaging routes work for both. Sending happens over REST; WebSocket fan-out (M4) broadcasts the result to subscribers.

- `POST /conversations/{id}/messages` — send (≤3 KB UTF-8, optional `replyToId`). Member-only. After commit, publishes `WsMessageEnvelope{kind:CREATED, message}` on `/topic/conversation.{id}`.
- `GET /conversations/{id}/messages?before=<messageId>&size=<n>` — infinite-scroll history via keyset pagination (newest first; `before` is a message id cursor, `size` ≤200, default 50). Member-only; non-members 403.
- `GET /conversations/{id}/messages?since=<messageId>&size=<n>` — reconnect catch-up: messages strictly newer than the cursor, oldest-first so clients can append in order. Mutually exclusive with `before` (400 if both supplied).
- `POST /conversations/{id}/read` — marks the conversation read up to `{messageId}` in the body, or the newest message if absent. Returns the updated `{lastReadMessageId, unreadCount}`.
- `GET /conversations/{id}` — unified view: common fields + `room` details for rooms or `dm.otherUsername` for DMs. Private rooms return 404 to non-members.
- `PATCH /messages/{id}` — edit (author only). Sets `edited_at`; response flips `edited:true`. Cannot edit a deleted message.
- `DELETE /messages/{id}` — soft-delete. Author always allowed. In rooms, admins/owner can delete others' messages. In DMs, only the author (no admins).
- `POST /dm/{username}` — resolve-or-create the DM with that user; canonical `(user_low_id < user_high_id)` lookup in `personal_dm_pairs` makes the call idempotent and symmetric across both parties. 400 on self-DM, 404 on unknown user.
- `GET /users/me/conversations` — list of my conversations (rooms + DMs) with `unreadCount`, role, and a `MessagePreview` of the latest message.

Deleted messages appear in the history feed with `deleted:true` and `content:null` so clients can render a "[deleted]" placeholder in place. Reply-to targets that are soft-deleted surface as `replyTo:{deleted:true, snippet:null}`. The 3 KB ceiling is enforced at the service (UTF-8 byte count) and on the DB (`octet_length(content) <= 3072` CHECK).

### WebSocket (M4)

STOMP over WebSocket, in-JVM `SimpleBroker`, fan-out only — messages are still sent via REST.

- **Endpoint**: `ws://.../ws` (with SockJS fallback). The handshake is open; auth happens on the STOMP `CONNECT` frame.
- **Auth**: `CONNECT` must carry `Authorization: Bearer <jwt>`. The channel interceptor validates the token, binds a `StompPrincipal{userId, username}`, and rejects unauthenticated connects.
- **Topic `/topic/conversation.{conversationId}`**: subscription gated by `conversation_participants`. Non-members get denied + disconnected. On message `CREATED`, `EDITED`, or `DELETED`, subscribers receive `WsMessageEnvelope{kind, message}` (the `message` is a full `MessageResponse`).
- **Broadcast timing**: `WsMessageBroadcaster` is a `@TransactionalEventListener(AFTER_COMMIT)` on `MessageSentEvent`, so rolled-back transactions don't leak to subscribers.
- **Limits**: 8 KB inbound message size, 512 KB send buffer, 10 s send time.
- **Reconnect**: clients reconnect → `GET /conversations/{id}/messages?since=<lastSeenId>` to backfill anything missed while offline → resubscribe to the topic.

### Attachments (M5)

- **Upload**: `POST /conversations/{id}/messages` with `Content-Type: multipart/form-data`. Parts: `content` (optional if a `file` is present), `replyToId` (optional), `comment` (optional, applied to every file in the request), `file` (one or more). The JSON variant of the same route still works for text-only sends. Member-only.
- **Download**: `GET /attachments/{id}`. Streams via `FileSystemResource` + Tomcat `sendfile`; every request re-checks `conversation_participants` so banned/removed users lose access instantly (403). Unknown id → 404. Response carries the original filename in an RFC 5987 `Content-Disposition: attachment; filename*=UTF-8''...` header.
- **Validation**: MIME type is detected from the bytes via Apache Tika (client-supplied `Content-Type` is ignored for routing decisions). Images get a 3 MB cap; all other files are 20 MB. Spring's multipart resolver rejects oversize requests up front (`max-file-size=20MB`, `max-request-size=24MB`, spill threshold 1 MB).
- **Storage**: local FS at `${APP_ATTACHMENT_STORAGE_PATH:/data/files}/{yyyy}/{MM}/{uuid[:2]}/{uuid}` — bucketed by upload date + hex prefix to avoid million-files-in-one-dir. Filename on disk is the attachment UUID; the original name lives only in the DB.
- **Cleanup**: deleting a room captures all attachment paths before the conversation cascade, emits `RoomDeletedEvent`, and an `AFTER_COMMIT` listener unlinks the blobs (§2.4.6).
- **Enrichment**: every `MessageResponse` now carries an `attachments[]` array; each entry has `id`, `originalFilename`, `mimeType`, `sizeBytes`, `image`, `comment`, `uploadedAt`, and a relative `downloadUrl`.

### Presence (M6)

Per-tab heartbeat over STOMP, Redis-backed store, a 5 s aggregator, broadcast over a per-subject topic. Observers are anyone sharing a conversation with the subject OR (M7) an accepted friend.

- **Heartbeat**: clients send a STOMP SEND to `/app/presence.heartbeat` per tab, throttled to one per ~20 s. Server stamps the current time in Redis hash `presence:user:{userId}` keyed by STOMP session id; TTL on the key is bumped.
- **Dirty set**: every heartbeat / disconnect adds `userId` to Redis set `presence:dirty`.
- **Aggregator**: `@Scheduled(fixedDelayString="${app.presence.aggregator-interval}")` drains the dirty set, derives per-user state from tab timestamps (ONLINE if any tab is within `online-threshold`, AFK if all are stale, OFFLINE if no tabs), and publishes to `/topic/presence.{userId}` only when the state differs from the last published value (stored at `presence:state:{userId}`).
- **Topic**: `/topic/presence.{subjectUserId}` carries `PresenceEvent{userId, username, state, at}`. `SUBSCRIBE` is gated by `PresenceObservers` — the observer must share a conversation with the subject or be an accepted friend, or be the subject themselves.
- **Disconnect**: `SessionDisconnectEvent` removes the tab entry and marks the user dirty so the next tick flips state to AFK/OFFLINE as appropriate.

### Friendships & Blocks (M7)

- `POST /friendships` — send a friend request by username. Body `{username, message?}`. Self-request 400; duplicate pending 409; already-friends 409; blocked-either-way 403.
- `POST /friendships/{userId}/accept` — only the addressee may accept (sender gets 403). Idempotent: accepting an already-accepted friendship returns the same row.
- `DELETE /friendships/{userId}` — cancels a pending request (from either side) or unfriends an accepted pair. Row-level delete, no `deleted_at`.
- `GET /friendships` — accepted friends only. `GET /friendships/pending` — incoming pending. `GET /friendships/outgoing` — requests I sent.
- `POST /blocks/{userId}` — atomic: inserts `user_blocks(blocker, blocked)` AND deletes any `friendships` row in either direction (§2.3.5). Idempotent on re-block (returns existing row).
- `DELETE /blocks/{userId}` — unblock. Does NOT restore the friendship; the pair must re-request to reconnect.
- `GET /blocks` — my active blocks.
- **DM send authorization**: before inserting a message in a `PERSONAL` conversation, `MessageService` checks (a) no `user_blocks` in either direction, (b) an accepted friendship exists. Either fails → 403. Read paths are unaffected; existing DM history remains visible to both parties after block/unfriend.
- **Presence observers extended**: a user's accepted friends can observe their presence even if they share no conversation.

### Hardening (M8)

- **Rate limits (Bucket4j)**: servlet filter in the security chain after the JWT filter. Keys:
  - `AUTH_IP` — `POST /auth/login` and `POST /auth/register`, keyed by client IP, default 20 / 1 min.
  - `RESET_IP` — `POST /auth/password/reset-request`, keyed by IP, default 5 / 1 h.
  - `MESSAGE_USER` — `POST /conversations/{id}/messages`, keyed by authenticated user id (falls back to IP if anonymous), default 30 / 10 s.
  Buckets live in an in-memory `ConcurrentHashMap` (single-instance deployment). A denied request returns 429 with `Retry-After` seconds and `{code:"RATE_LIMITED"}`. Configurable via `app.rate-limit.*`; set `app.rate-limit.enabled=false` to disable.
- **Orphan file sweeper**: `@Scheduled(cron="${app.orphan-sweeper.cron:0 0 3 * * *}")` walks `${APP_ATTACHMENT_STORAGE_PATH}`, collects UUID-named files, and for any UUID that no longer has a matching `attachments` row enqueues a `FileCleanupEvent{storedPath}` on the `files.cleanup` RabbitMQ queue. The `FileCleanupConsumer` `@RabbitListener` performs the `Files.deleteIfExists` and hands off to the `files.cleanup.dlq` on repeated failure. Disable via `app.orphan-sweeper.enabled=false`.
- **Metrics** (`/actuator/prometheus`, exposed publicly):
  - `chatify_messages_sent_total{kind}` — created/edited/deleted counters.
  - `chatify_ws_connections` — gauge of distinct principals in `SimpUserRegistry`.
  - `chatify_presence_tick_seconds` — timer around the aggregator drain loop (p50/p95/p99).
  - `chatify_ratelimit_denied_total` — requests rejected with 429.
  - `chatify_files_cleanup_{scheduled,deleted,failed}_total` — orphan sweeper activity.
- **Load test**: `load/k6-chat.js` — 300 VUs across ~6 rooms sending 1 msg/s for 2 min. Run with `docker run --rm -i --network host grafana/k6 run - <load/k6-chat.js`. Thresholds: p95 send latency < 3 s, failure rate < 1 %.
- **Graceful shutdown**: `server.shutdown=graceful` with a 30 s per-phase timeout (already in place from M0; re-validated here).

## Prompt History

After **every prompt** that results in a change (file creation, code edit, configuration, etc.), append an entry to `PROMPT_HISTORY.md` following this format:

```markdown
### N. Short title
**Prompt:** What the user asked.
**Result:** What was created, changed, or decided.
```

Group entries under a `## Session: YYYY-MM-DD` heading. If the session heading already exists, append to it.
