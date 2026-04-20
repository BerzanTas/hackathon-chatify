# Prompt History

This file documents all prompts given in this repository and their outcomes.
It is automatically maintained by Claude Code — update it after every prompt that results in a change.

---

## Session: 2026-04-20

### 1. Create `.gitignore`

**Prompt:** Create a `.gitignore` file and add the requirements `.docx` file to avoid pushing it to the remote repository.
**Result:** Created `.gitignore` at repo root excluding `2026_04_18_AI_herders_jam_-_requirements_v3 1.docx`.

### 2. `/init` — Create CLAUDE.md (second attempt)

**Prompt:** Same as #1 — analyze codebase and create CLAUDE.md.
**Result:** Created `CLAUDE.md` at repo root with project name, directory structure (`backend/`, `frontend/`), and a placeholder commands section.

### 3. Create prompt history documentation

**Prompt:** Keep a documentation of the prompt history in a markdown file. Document each prompt and its result. Add instructions to CLAUDE.md to automatically update this file after every prompt/code change.
**Result:** Created `PROMPT_HISTORY.md` (this file). Updated `CLAUDE.md` with instructions to maintain it.

### 4. Design backend implementation plan

**Prompt:** Based on the requirements `.docx`, produce a detailed, production-ready backend implementation plan. Stack: Java + Spring Boot, PostgreSQL, WebSocket, a queue of choice; `git pull && docker compose up` must run the app.
**Result:** Wrote `C:\Users\btas\.claude\plans\valiant-orbiting-scone.md`: Spring Boot 3.3 on Java 21, Postgres 16 + Flyway, Redis for presence/rate-limits, RabbitMQ for async jobs (emails, file cleanup), MailHog for dev email, SimpleBroker for WebSocket/STOMP, BCrypt + JWT + refresh-cookie sessions, local-FS attachments with per-request auth, unified `conversations` model for rooms + DMs, feature-based package layout, nine milestones (M0–M8). XMPP deferred per user choice. Subsequent patch added username immutability, role-demotion rules, atomic room-ban transaction, REST-send/WS-receive split, `Idempotency-Key` header, explicit friendship/block section with auto-termination of friendship on block.

### 5. M0 — boot skeleton

**Prompt:** Begin the M0 milestone from the plan.
**Result:** Scaffolded the backend Maven project and docker topology:
- `backend/pom.xml` — Spring Boot 3.3.5 / Java 21, deps: web, actuator, data-jpa, validation, Flyway (core + postgresql), Postgres driver, Testcontainers for tests.
- `backend/src/main/java/com/chatify/ChatifyApplication.java` — entrypoint.
- `backend/src/main/resources/application.yml` — datasource, Hikari sizing, JPA (validate), Flyway, graceful shutdown, Tomcat sendfile, actuator health probes.
- `backend/src/main/resources/application-docker.yml` — overrides for compose (Postgres service name).
- `backend/src/main/resources/db/migration/V1__baseline.sql` — `citext`/`pgcrypto` extensions + `users` + `user_sessions` tables with indices.
- `backend/src/test/java/com/chatify/ChatifyApplicationTests.java` — Testcontainers-backed context-loads smoke test using `@ServiceConnection`.
- `backend/Dockerfile` — multi-stage (Maven+JDK build → JRE runtime), layered-jar extraction via `jarmode=tools`, non-root user, curl for healthchecks.
- `backend/.dockerignore` — excludes `target/`, IDE files, etc.
- `docker-compose.yml` (repo root) — `postgres`, `redis`, `rabbitmq`, `mailhog`, `backend` with healthchecks, `depends_on: service_healthy`, named volumes (`postgres-data`, `redis-data`, `rabbitmq-data`, `chatify-files`).
- `.env` (repo root) — dev-default creds and port mappings for the full stack.
- `CLAUDE.md` — populated the Commands section with compose + Maven commands and the dev endpoint URLs.
Verified `mvn compile` and `docker compose config` both pass.

### 6. M0 — end-to-end boot verification

**Prompt:** Continue with the M0 verification after starting Docker.
**Result:** Brought up the full compose stack. Two adjustments needed:
- Shifted host-side ports in `.env` to avoid clashes with local services: `POSTGRES_PORT` 5432→5433, `REDIS_PORT` 6379→6380, `BACKEND_PORT` 8080→8081. Containers still speak to Postgres/Redis internally on their canonical ports via service DNS.
- Simplified `backend/Dockerfile` to run the fat jar directly (`java -jar /app/app.jar`). The earlier layered-jar extraction via `jarmode=tools` produced a layout missing `org.springframework.boot.loader.launch.JarLauncher`, so the container failed to start. Layered optimization can be reintroduced later.
Confirmed end-to-end: all 5 containers report `healthy`; `curl http://localhost:8081/actuator/health` returns `{"status":"UP","groups":["liveness","readiness"]}`; Flyway applied V1 baseline migration successfully; `users` + `user_sessions` tables present in Postgres. M0 complete.

### 7. M1 — authentication, sessions, password reset

**Prompt:** Start the M1 phase.
**Result:** Implemented the full auth slice from the plan.

Schema:
- `V1__baseline.sql` changed `user_sessions.ip` from `INET` to `TEXT` to simplify JPA mapping. `docker compose down -v` wiped the Postgres volume so the new V1 ran clean (checksum change is only a concern against a pre-existing DB).
- `V2__password_reset_tokens.sql` — one-shot reset tokens, hashed, with `expires_at` + `used_at`.

Code (`com.chatify.*`):
- `user/User` + `user/UserRepository` — user entity with soft-delete, unique email/username.
- `auth/entity/UserSession`, `auth/entity/PasswordResetToken` + repos.
- `auth/security/JwtService` (jjwt 0.12, HS-256+ HMAC, 15 min TTL), `JwtAuthenticationFilter`, `AppUserPrincipal`, `RestAuthenticationEntryPoint` (JSON 401).
- `config/SecurityConfig` — stateless filter chain, CSRF/form/basic off, public-allows only auth + actuator health/info, everything else authenticated, JWT filter before `UsernamePasswordAuthenticationFilter`.
- `auth/AuthService` — register (conflict on duplicate email/username), login (email or username), refresh (rotates token + slides expiry), logout (deletes session row), change-password.
- `auth/SessionService` — list active sessions with `current` flag; revoke-by-id with ownership guard.
- `auth/PasswordResetService` — enqueues email via RabbitMQ; confirm validates + marks used + deletes all of user's sessions.
- `auth/AuthController`, `auth/SessionController` — REST endpoints, `ResponseCookie` refresh cookie scoped to `/auth`.
- `common/TokenHasher` — SHA-256 hash for opaque tokens (refresh + reset); `SecureRandom` URL-safe base64 generator.
- `common/AppException`, `common/ErrorResponse`, `common/GlobalExceptionHandler` — consistent JSON errors.
- `email/EmailEvent`, `email/EmailPublisher`, `email/EmailConsumer` (`@RabbitListener`) — password-reset template rendered to plain text and sent via `JavaMailSender` → MailHog.
- `config/RabbitConfig` — `chatify.email` direct exchange + `email.outbound` queue with DLQ (`email.outbound.dlq`), Jackson2JsonMessageConverter.

Config:
- `application.yml` gained `spring.rabbitmq.*`, `spring.mail.*`, `app.jwt.*`, `app.refresh-token.*`, `app.password-reset.*`, `app.mail.from`, `app.frontend.*`. `ddl-auto` switched from `validate` to `none` because Hibernate rejects Postgres `citext` columns against `String` (expects `varchar`); Flyway remains the schema source of truth.
- `application-docker.yml` points `spring.rabbitmq.host=rabbitmq` and `spring.mail.host=mailhog`.
- `src/test/resources/application-test.yml` disables `management.health.mail` (mocking `JavaMailSender` breaks the auto-configured contributor) and shortens refresh TTL for tests.
- `.env` + `docker-compose.yml` wire JWT secret, rabbit creds, mail-from, and frontend base URL into the backend container.

Build:
- `pom.xml` now includes `spring-boot-starter-security/amqp/mail`, `jjwt-api/impl/jackson 0.12.6`, `lombok` (with explicit `maven-compiler-plugin` annotation-processor path so Lombok actually generates accessors), `spring-security-test`, and `testcontainers-rabbitmq` for IT.

Tests (`AuthFlowIT`, Testcontainers-backed — Postgres + RabbitMQ):
- End-to-end flow: register → duplicate 409 → login → wrong-password 401 → refresh rotates cookie → old cookie 401 → JWT protects `/auth/sessions` → list includes 2 sessions with one `current:true` → password change → old password 401, new password 200 → revoke session → refresh with its cookie 401 → logout 204.
- Password reset flow: register → reset-request 204 (seeded email) → reset-request for unknown email also 204 (no enumeration) → spy captures published `EmailEvent` to extract the raw token (DB only stores the hash) → `JavaMailSender.send()` invoked within 5 s → reset-confirm 204 → same token reused returns 400 → old password 401, new password 200.

`mvn verify` passes (2 IT, 0 errors). Rebuilt image; `docker compose up -d --build backend` runs healthy. Live smoke: register + login return JWT, `/auth/sessions` requires and honors Bearer token, password-reset posts an email to MailHog (verified via `GET http://localhost:8025/api/v2/messages`: 2 messages from `no-reply@chatify.local` to `alice@example.com`, subject "Reset your Chatify password").

### 8. M1 — post-verification cleanup

**Prompt:** Ensure the program is running correctly and without errors after M1.
**Result:** Ran a 19-point live smoke (register, duplicate conflict, validation, login by email and username, JWT required/honored/invalid, refresh rotation, password change + old-password rejection, reset-request with email landing in MailHog, logout) — all green. Found one Spring Security warning about a generated in-memory-user password; since the project uses JWT exclusively, excluded `UserDetailsServiceAutoConfiguration` via `spring.autoconfigure.exclude` so backend logs are now warning-free. Confirmed Flyway schema history, table row counts match the flow, and both Rabbit queues empty (`email.outbound` + `email.outbound.dlq`).

### 9. M2 — rooms, conversations, participants, bans, invitations

**Prompt:** Implement the phase M2. After the implementation ensure the correctness.
**Result:** Implemented the room/conversation slice per the plan.

Schema (`V3__rooms_and_conversations.sql`):
- `conversations(id, type[ROOM/PERSONAL], created_at)` — unified for rooms + future DMs.
- `rooms(conversation_id PK/FK→conversations ON DELETE CASCADE, name CITEXT UNIQUE CHECK(name ~ '^[A-Za-z0-9][A-Za-z0-9._-]{2,31}$'), description, visibility[PUBLIC/PRIVATE], updated_at)`.
- `conversation_participants(conversation_id, user_id, role[OWNER/ADMIN/MEMBER], joined_at, last_read_message_id)` + partial unique index `uq_conversation_single_owner` enforcing at most one owner per conversation.
- `room_bans(room_id, user_id, banned_by ON DELETE SET NULL, created_at)` — composite PK.
- `room_invitations(room_id, user_id, invited_by, created_at)` — composite PK, cascades from both FKs.

Domain (`com.chatify.conversation.*` + `com.chatify.room.*`):
- Enums `ConversationType`, `ParticipantRole`, `RoomVisibility` mapped with `EnumType.STRING` against CHECK constraints (uppercase on both sides).
- Entities: `Conversation`, `ConversationParticipant` (with `@EmbeddedId ConversationParticipantId`), `Room`, `RoomBan`, `RoomInvitation` (both with `@EmbeddedId RoomMembershipId`).
- Repos: `ConversationRepository`, `ConversationParticipantRepository` (custom `existsMembership`, `countByIdConversationId`, `findByIdUserId`), `RoomRepository` (JPQL catalog query with name/description search + correlated `COUNT` subquery projected to `RoomCatalogEntry`), `RoomBanRepository`, `RoomInvitationRepository`.
- DTOs: `CreateRoomRequest`, `UpdateRoomRequest`, `RoomResponse`, `RoomCatalogEntry`, `MemberResponse`, `BanResponse`, `InvitationResponse`, `InviteUserRequest`, `RoleUpdateRequest`.
- `RoomService` owns all business logic; notable rules:
  - Atomic ban transaction: delete participant + insert `room_bans` in one `@Transactional` method.
  - Admin-scope guard: admins may demote other admins to member; cannot demote the owner; cannot promote.
  - Owner immutability: no role endpoint can set OWNER; owner cannot leave, cannot be demoted, cannot be banned.
  - Join is idempotent; consumes the pending invitation for private rooms and 403s without one.
  - Private rooms return 404 for non-members on `/rooms/{id}` to avoid leaking existence.

Controllers: `RoomController` (17 endpoints under `/rooms/**`) and `MeController` (`/users/me/rooms`, `/users/me/invitations`). All routes authenticated via existing JWT filter; Spring Security's anyRequest().authenticated() catches them.

Tests (`RoomsIT` — Testcontainers Postgres + RabbitMQ + `@MockBean JavaMailSender`):
- `createPublicAndJoinCatalog` — create public room, duplicate-name 409, bad-name 400, catalog search finds it, non-owner joins, member count becomes 2, owner-cannot-leave 400.
- `privateRoomRequiresInvitation` — private room hidden from catalog, 404 for non-member, join without invitation 403, invite + accept flow, invitation consumed on join, cancelInvitation works.
- `rolesAndBans` — promote to ADMIN, admin cannot demote owner, admin cannot promote (ADMIN_SCOPE), admin bans member, banned user cannot rejoin, ban list visible to admin, unban by owner, owner cannot be banned, demotion by owner removes admin visibility.
- `deletionCascades` — non-owner 403 on delete, owner deletes, subsequent GET 404, deleted room disappears from `/users/me/rooms`.

`mvn verify` → 6 IT total (2 auth + 4 rooms), 0 failures, 132 s.

Live verification after a clean `docker compose down -v && docker compose up -d --build backend`:
- 24-point curl smoke test against 17 endpoints — all PASS.
- `flyway_schema_history` contains V1/V2/V3 all `success=t`.
- Table row counts match the flow (3 users, 3 sessions, 1 conversation + 1 room after the private room was deleted at the end, 3 participants, 0 bans, 0 invitations, 0 reset tokens).
- Backend log scan for error/warn/exception/failed → empty.
- All 5 containers healthy.

M2 complete and verified.

### 10. M3 — messaging REST (rooms + DMs, keyset pagination, unread tracking)

**Prompt:** Start the M3 phase implementation.
**Result:** Implemented the messaging slice over the unified conversation model.

Schema (`V4__messages_and_dm_pairs.sql`):
- `messages(id, conversation_id FK CASCADE, sender_id FK SET NULL, content TEXT CHECK(octet_length(content) <= 3072), reply_to_id FK SET NULL, created_at, edited_at, deleted_at)` — soft-deleted by default so reply-to chains stay intact; sender_id nullable so future hard-deletes render as "[deleted user]".
- `(conversation_id, created_at DESC, id DESC)` index powers infinite scroll.
- `personal_dm_pairs(user_low_id, user_high_id, conversation_id UNIQUE, CHECK(user_low_id < user_high_id))` canonicalizes 1:1 DMs.
- Retrofitted `conversation_participants.last_read_message_id → messages.id ON DELETE SET NULL` now that `messages` exists.

Domain (new `com.chatify.message`, extended `com.chatify.conversation`):
- `Message` entity + `MessageRepository` with two JPQL pagination variants (`findNewest` and `findBefore`) and two unread counters (`countUnreadTotal` and `countUnreadAfter`) — split because Postgres cannot infer the type of `:param IS NULL` bind values when nothing else constrains them.
- `PersonalDmPair` + `PersonalDmPairId` (composite PK); canonical pair ordering uses `UUID.toString().compareTo` to match Postgres byte-wise UUID ordering — Java's `UUID.compareTo` treats most/least significant bits as signed longs and disagrees with Postgres for UUIDs whose MSB has the top bit set (CHECK `(user_low_id < user_high_id)` would reject those inserts).
- `MessageService`: send/edit/delete with author + admin guards; 3 KB UTF-8 byte validation pre-persist; reply-to linkage with cross-conversation rejection; DM path disallows admin-delete (`§2.5.1` — personal chats have no admins); enrichment batch-loads replies + users + usernames, degrades soft-deleted senders and replies to placeholders.
- `ConversationService`: DM resolve-or-create in a `REQUIRES_NEW` transaction so a concurrent unique-constraint violation can be caught and the existing row looked up without rolling back the caller; unified `ConversationView` renders differently per type; `listMyConversations` returns `ConversationSummary` entries with preview and unread count, sorted by last activity.
- `MessageSentEvent` (`CREATED` / `EDITED` / `DELETED`) published via `ApplicationEventPublisher` — M4's WebSocket fan-out will subscribe, no refactor needed.

API: `POST` + `GET /conversations/{id}/messages`, `POST /conversations/{id}/read`, `GET /conversations/{id}`, `PATCH` + `DELETE /messages/{id}`, `POST /dm/{username}`, `GET /users/me/conversations`.

Tests (`MessagingIT`, Testcontainers Postgres + RabbitMQ + `@MockBean JavaMailSender`):
- `roomMessagingWithPaginationEditDeleteReplyAndUnread` — seeds 75 messages, walks two pages via keyset cursor, edits own / non-author-403, admin-delete by room owner, reply-to snippet, reply to a soft-deleted message flags `replyTo.deleted:true`, deleted messages surface with `deleted:true/content:null` in feed, 3 KB over-limit rejected, mark-read clears unread, new message restores unread.
- `dmLazyCreationAndAuthorDeleteOnly` — DM created once and returned from both sides, self-DM 400, non-author cannot delete DM message, author can, `/users/me/conversations` lists the DM.
- `nonMemberCannotReadOrSend` — 404 on view, 403 on send, 403 on history for non-member of a private room.

`mvn verify` → 9/9 IT green across auth + rooms + messaging in ~175 s.

Live verification after `docker compose down -v && docker compose up -d --build backend`:
- 20+ curl checks over all endpoints all PASS; the one "fail" in the smoke script was a bash-grep false positive (counting `"id":` occurrences also hits nested `replyTo.id` in the JSON).
- `flyway_schema_history` has V1–V4 all `success=t`; 11 tables present.
- Backend log scan for `error|warn|exception|failed` → empty.
- All 5 containers healthy.

Two bugs fixed during the IT run and retained here as lessons:
- `PersonalDmPairId.ordered()` now sorts by canonical UUID string, not Java's signed `compareTo`, to agree with Postgres.
- `MessageService.enrich()` guards `replies.get(...)` against null reply-to ids (`Map.of()` throws NPE on null keys).

M3 complete and verified.
