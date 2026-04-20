# Prompt History

This file documents all prompts given in this repository and their outcomes.
It is automatically maintained by Claude Code — update it after every prompt that results in a change.

---

## Session: 2026-04-20

### 1. Create `.gitignore`

**Prompt:** Create a `.gitignore` file and add the requirements `.docx` file to avoid pushing it to the remote repository.
**Result:** Created `.gitignore` at repo root excluding the requirements `.docx`.

### 2. `/init` — Create CLAUDE.md (second attempt)

**Prompt:** Same as #1 — analyze codebase and create CLAUDE.md.
**Result:** Created `CLAUDE.md` at repo root with project name, directory structure, and a placeholder commands section.

### 3. Create prompt history documentation

**Prompt:** Keep a documentation of the prompt history in a markdown file. Document each prompt and its result. Add instructions to CLAUDE.md to automatically update this file after every prompt/code change.
**Result:** Created `PROMPT_HISTORY.md` (this file) and updated `CLAUDE.md` with instructions to keep it current.

### 4. Design backend implementation plan

**Prompt:** Based on the requirements `.docx`, produce a detailed, production-ready backend implementation plan. Stack: Java + Spring Boot, PostgreSQL, WebSocket, a queue of choice; `git pull && docker compose up` must run the app.
**Result:** Wrote the plan at `C:\Users\btas\.claude\plans\valiant-orbiting-scone.md` — Spring Boot 3.3 on Java 21, Postgres + Flyway, Redis, RabbitMQ, MailHog, JWT + refresh-cookie sessions, unified conversations model, nine milestones (M0–M8). XMPP deferred per user choice; later patched with username immutability, role-demotion rules, atomic room-ban, REST-send/WS-receive split, idempotency key, and friendship/block rules.

### 5. M0 — boot skeleton

**Prompt:** Begin the M0 milestone from the plan.
**Result:** Scaffolded the Maven project (Spring Boot 3.3.5 / Java 21), Docker topology (`docker-compose.yml` with five services + healthchecks), and `V1__baseline.sql` (`users` + `user_sessions`). Verified `mvn compile` and `docker compose config` both pass.

### 6. M0 — end-to-end boot verification

**Prompt:** Continue with the M0 verification after starting Docker.
**Result:** Shifted host ports (5433/6380/8081) to avoid local conflicts and simplified the Dockerfile to run the fat jar directly after the layered extraction lost `JarLauncher`. All five containers report healthy, Flyway applied V1, and `/actuator/health` returns UP.

### 7. M1 — authentication, sessions, password reset

**Prompt:** Start the M1 phase.
**Result:** Shipped the auth slice: BCrypt + JWT (HS-512, 15 min) + opaque sliding-30d refresh cookie scoped to `/auth`, session list/revoke, password change, password reset enqueued to RabbitMQ and sent via MailHog. `V2__password_reset_tokens.sql` added; JPA `ddl-auto=none` chosen so Postgres `citext` doesn't trip schema validation. `mvn verify` is green (2 IT) and the live stack passes end-to-end against MailHog.

### 8. M1 — post-verification cleanup

**Prompt:** Ensure the program is running correctly and without errors after M1.
**Result:** Ran a 19-point live smoke across auth — all green. Silenced the one stray Spring Security warning by excluding `UserDetailsServiceAutoConfiguration` (JWT-only flow), confirming the backend log is now warning-free.

### 9. M2 — rooms, conversations, participants, bans, invitations

**Prompt:** Implement the phase M2. After the implementation ensure the correctness.
**Result:** Added `V3__rooms_and_conversations.sql` (unified `conversations` + rooms + participants + bans + invitations, with a partial unique index enforcing one owner per room) and 17 `/rooms/**` + 2 `/users/me/**` routes. Business rules encoded: atomic ban, owner immutability, admin-only demotion scope, idempotent join. `mvn verify` → 6/6 IT in 132 s; 24-point live smoke all green.

### 10. M3 — messaging REST (rooms + DMs, keyset pagination, unread tracking)

**Prompt:** Start the M3 phase implementation.
**Result:** Added `V4__messages_and_dm_pairs.sql` (messages with 3 KB CHECK + soft-delete, keyset index, canonical DM pair) and the `com.chatify.message` + extended `com.chatify.conversation` layers covering send/edit/delete, infinite-scroll history, unread counts, DM resolve-or-create, and `/users/me/conversations`. Two bugs fixed during the IT run: Java's signed `UUID.compareTo` disagreed with Postgres byte-wise ordering so DM pair inserts violated the CHECK, and `Map.of()` NPE'd on null reply-to lookups. `mvn verify` → 9/9 IT in ~175 s; 20+ curl smoke checks all PASS.

### 11. M4 — WebSocket broadcast (STOMP over `/ws`)

**Prompt:** Start implementing M4 phase.
**Result:** Added `com.chatify.realtime` (STOMP `/ws` endpoint, `SimpleBroker` on `/topic/**` + `/user/**`, `StompAuthChannelInterceptor` that authenticates CONNECT via JWT and gates SUBSCRIBE to `/topic/conversation.{id}` by participant membership, and a `WsMessageBroadcaster` `@TransactionalEventListener(AFTER_COMMIT)` that publishes `WsMessageEnvelope{kind, message}` on CREATE/EDIT/DELETE). Extended history with `?since={messageId}` for reconnect catch-up (oldest-first; mutually exclusive with `before`). `WebSocketIT` (3 tests, real port + `WebSocketStompClient`) plus `mvn verify` → 12/12 IT in ~205 s; 9-point live smoke all green with the broker starting cleanly and `/ws` handshake endpoint live.

### 12. M5 — attachments (multipart upload, Tika detection, streamed download, room-delete cleanup)

**Prompt:** Start implementing M5.
**Result:** Added `V5__attachments.sql` and the `com.chatify.attachment` package: multipart `POST /conversations/{id}/messages` (text optional when files are present), Tika magic-byte MIME detection with a 3 MB image / 20 MB file ceiling, dated + hex-prefixed `/data/files/{yyyy}/{MM}/{uuid[:2]}/{uuid}` storage layout, streaming `GET /attachments/{id}` (Tomcat `sendfile`, RFC 5987 `Content-Disposition`, per-request participant recheck), and a `RoomDeletedEvent` + `AFTER_COMMIT` listener that unlinks blobs on room delete per §2.4.6. One bug fixed during verification: Hibernate's `@GeneratedValue` was overwriting the UUID I used to build the storage path — removed it from `Attachment` so DB id and FS filename agree. `mvn verify` → 17/17 IT in ~275 s; 13-point live smoke all green.

### 13. M6 — presence (Redis-backed heartbeat + aggregator + per-subject topic)

**Prompt:** Start implementing the M6 phase.
**Result:** Added the `com.chatify.presence` package (`PresenceStore` over Redis hashes, `PresenceStompHandler` for `/app/presence.heartbeat`, `PresenceAggregator` on a 5 s fixed-delay schedule that drains `presence:dirty` and publishes diffs to `/topic/presence.{userId}`, `PresenceDisconnectListener` for session cleanup) and extended `StompAuthChannelInterceptor` to gate `SUBSCRIBE` on the presence topic by the observer relationship. Switched from `/user/queue/presence` to per-subject topics because `/user/` routing wasn't delivering in tests and the topic model is easier to authorize. `mvn verify` → 19/19 IT in ~325 s; live smoke on a clean compose rebuild shows all five containers healthy with no real errors.

### 14. M7 — friendships & blocks (DM gating + presence observer extension)

**Prompt:** Yes, proceed the M7 implementation phase.
**Result:** Added `V6__friendships_and_blocks.sql` and the `com.chatify.friendship` package: `/friendships` (send / accept / remove / list accepted / pending / outgoing) with addressee-only accept and a 403 when either party is blocked, and `/blocks` (block atomically deletes any friendship row in either direction per §2.3.5; unblock does not restore). Wired the DM send guard in `MessageService` — PERSONAL conversations now require a mutual friendship and no block between the pair, and a new `PresenceObservers` component extends the presence observer set to include accepted friends. `mvn verify` → 21/21 IT in ~380 s; live end-to-end smoke (pre-friendship 403, request+accept, DM 201, block freezes DM + wipes friendship, unblock doesn't restore) all green.

### 15. M8 — hardening (rate limits, orphan sweeper, metrics, Prometheus, k6)

**Prompt:** Start the next phase, I believe M8 phase of the backend implementation plan.
**Result:** Added the `com.chatify.common.ratelimit` package (Bucket4j `RateLimiter` + `RateLimitFilter` wired into the security chain after JwtAuthenticationFilter; keys AUTH_IP 20/1m, RESET_IP 5/1h, MESSAGE_USER 30/10s by user id; disables the Boot auto-registration on both filters so each runs exactly once) and `com.chatify.jobs` (`OrphanFileSweeper` nightly cron walks `/data/files`, diffs UUID-named filenames against the `attachments` table, enqueues orphans to the new `files.cleanup` RabbitMQ queue; `FileCleanupConsumer` unlinks blobs with DLQ retry). Added `micrometer-registry-prometheus`, exposed `/actuator/prometheus`, and registered custom meters (`chatify_messages_sent_total{kind}`, `chatify_ws_connections` gauge, `chatify_presence_tick_seconds` timer, `chatify_ratelimit_denied_total`, `chatify_files_cleanup_*`). `load/k6-chat.js` ships the 300-VU load scenario at repo root. `mvn verify` → 24/24 IT in ~440 s (added RateLimitIT 2, OrphanSweeperIT 1); live smoke against the compose stack: prometheus scrape, counter increment, ws gauge, 33/80 parallel sends denied, auth burst → 429 with Retry-After — all green.
