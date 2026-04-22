# chatify-backend

Spring Boot 3.3 service that powers the chat app. REST for everything client-initiated, STOMP/WebSocket for real-time fan-out, Postgres for durable state, Redis for presence, RabbitMQ for async work.

## Stack

- **Java 21**, Spring Boot 3.3.5, Spring Security, Spring Data JPA, Spring AMQP, Spring WebSocket
- **PostgreSQL 16** (uses the `citext` extension for case-insensitive usernames / emails)
- **Flyway** for schema migrations (`src/main/resources/db/migration`, `V1`–`V6`)
- **Redis 7** as the presence store; the heartbeat is one atomic Lua script (`src/main/resources/presence/heartbeat.lua`)
- **RabbitMQ 3.13** queues: `email.outbound` (password-reset emails) and `files.cleanup` (orphan attachment GC, with DLQ)
- **JJWT** for HS512 access tokens; refresh sessions are opaque cookies in `user_sessions`
- **Apache Tika** for magic-byte MIME detection on uploads
- **Bucket4j** for in-memory rate limiting (`AUTH_IP`, `RESET_IP`, `MESSAGE_USER`)
- **Micrometer + Prometheus** at `/actuator/prometheus`

## Package layout (`com.chatify.*`)

```
auth         – register / login / refresh / sessions / password reset (M1)
user         – /users/me, GET, DELETE account (cascades rooms + files)
room         – rooms, members, roles, bans, invitations (M2)
conversation – unified conversations + participants + DM resolve (M3)
message      – send / edit / soft-delete, keyset pagination, unread (M3)
attachment   – multipart upload, streamed download, FS storage (M5)
realtime     – STOMP /ws, channel interceptor, message broadcaster (M4)
presence     – Redis-backed heartbeat, aggregator, per-subject topics (M6)
friendship   – friends + blocks, gates DM sends (M7)
jobs         – orphan file sweeper, RabbitMQ cleanup consumer (M8)
common       – rate limiter, security config, error handling
config       – AMQP, Redis, WebSocket, Flyway wiring
```

## Run

| Goal                                | Command                                              |
|-------------------------------------|------------------------------------------------------|
| Quick compile check                 | `mvn compile`                                        |
| Full build + unit + IT (Testcontainers, needs Docker) | `mvn verify`                       |
| Build jar without tests             | `mvn package -DskipTests`                            |
| Run against compose-provided infra  | `mvn spring-boot:run` (expects Postgres on `localhost:5432`) |
| Containerized (recommended)         | from repo root: `docker compose up -d --build backend` |

Container listens on `8080` internally; host port is `${BACKEND_PORT}` (default `8081`).

## Endpoints (high level)

Auth: `/auth/{register,login,refresh,logout,sessions,password/...}`
Users: `/users/me`, `/users/me/{rooms,invitations,conversations}`
Rooms: `/rooms`, `/rooms/{id}/{members,bans,invitations,join,leave}`
Conversations / messages: `/conversations/{id}/messages` (REST send, multipart for attachments), `/messages/{id}` (edit, delete), `/dm/{username}`
Attachments: `GET /attachments/{id}` (streaming, supports `?access_token=` for new-tab navigations)
Friendships / blocks: `/friendships`, `/blocks`
Real-time: `WS /ws` (STOMP, JWT on CONNECT), topics `/topic/conversation.{id}` and `/topic/presence.{userId}`
Ops: `/actuator/health`, `/actuator/prometheus`, `/presence?userIds=…`

Detailed contracts (request bodies, status codes, business rules) are documented in the root [`CLAUDE.md`](../CLAUDE.md).

## Configuration

Driven by environment variables read in `application.yml` (and `application-docker.yml` when `SPRING_PROFILES_ACTIVE=docker`). The defaults in the repo `.env` are dev-only; replace `JWT_SECRET`, DB credentials, and set `REFRESH_COOKIE_SECURE=true` before deploying anywhere shared.

Notable knobs: `app.presence.{tab-ttl,online-threshold,aggregator-interval,disconnect-grace}`, `app.rate-limit.*`, `app.orphan-sweeper.cron`, `app.attachment.storage-path`.

## Tests

`mvn verify` spins Postgres + RabbitMQ via Testcontainers and runs ~35 integration tests covering auth, rooms, messaging, WebSocket fan-out, attachments, presence (including Lua heartbeat semantics), friendships, rate limits, and the orphan sweeper.
