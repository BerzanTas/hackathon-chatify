# hackathon-chatify

A full-stack real-time chat application built for the **AI Herders Jam** hackathon. Users can register, join public rooms or be invited to private ones, exchange direct messages, send file attachments, and see each other's online / AFK / offline presence in near real-time.

> The complete prompt-by-prompt history of how this project was built with Claude Code lives in [`PROMPT_HISTORY.md`](./PROMPT_HISTORY.md).

## Architecture

```
┌──────────┐    HTTP + WS     ┌──────────┐    JDBC    ┌────────────┐
│ frontend │ ───────────────► │ backend  │ ─────────► │ PostgreSQL │
│ (nginx)  │ ◄─── /ws STOMP ──│ (Spring) │            └────────────┘
└──────────┘                  │          │  ┌─────┐   ┌────────────┐
                              │          │──│Redis│   │  RabbitMQ  │
                              │          │  └─────┘   │ (mail+jobs)│
                              └──────────┘            └────────────┘
                                                           │
                                                       ┌───────┐
                                                       │MailHog│
                                                       └───────┘
```

- **Same-origin reverse proxy**: nginx in the `frontend` container proxies `/auth`, `/rooms`, `/conversations`, `/messages`, `/attachments`, `/friendships`, `/blocks`, `/users`, `/dm/`, `/actuator`, and `/ws` to the backend, so the SPA and API share an origin (no CORS).
- **Unified conversations model**: rooms and DMs are rows in the same `conversations` table, so messaging, attachments, and WebSocket fan-out work identically for both.
- **Real-time fan-out**: messages are sent over REST and broadcast to subscribers via STOMP topics (`/topic/conversation.{id}`, `/topic/presence.{userId}`) using Spring's in-JVM `SimpleBroker`.
- **Presence**: per-tab heartbeats stored in Redis with a two-timestamp `beatAt:activeAt` schema; an aggregator publishes ONLINE / AFK / OFFLINE diffs to per-subject topics.

## Tech stack

| Layer        | Tech                                                                                   |
|--------------|----------------------------------------------------------------------------------------|
| Backend      | Java 21, Spring Boot 3.3, Spring Security (JWT HS512), Spring Data JPA, STOMP/WS       |
| Database     | PostgreSQL 16 (with `citext`) + Flyway migrations                                      |
| Cache / pub  | Redis 7 (presence store, atomic Lua heartbeat)                                         |
| Async / mail | RabbitMQ 3.13 (password-reset emails, orphan file cleanup) + MailHog for local SMTP    |
| Frontend     | React 18 + TypeScript, Vite, Tailwind v3, shadcn-style Radix primitives                |
| State / data | TanStack Query v5, Zustand, `@stomp/stompjs` over SockJS                               |
| Infra        | Docker Compose (6 services), nginx reverse proxy                                       |

## Run it

The hackathon requirement is one command from a fresh clone:

```bash
git clone <repo>
cd hackathon-chatify
docker compose up
```

`.env` is checked in with safe local defaults so the stack boots without further setup. For real deployments, replace `JWT_SECRET`, the Postgres / RabbitMQ credentials, and set `REFRESH_COOKIE_SECURE=true`.

Once everything is healthy:

| URL                                | Purpose                                |
|------------------------------------|----------------------------------------|
| http://localhost:3000              | Frontend SPA — register and start chat |
| http://localhost:8081/actuator/health | Backend liveness / readiness        |
| http://localhost:8025              | MailHog inbox (password-reset emails)  |
| http://localhost:15672             | RabbitMQ management (`chatify` / `chatify_dev`) |

Tear everything down with `docker compose down -v` (the `-v` flag wipes Postgres, uploaded files, and Redis volumes).

## Repository layout

- [`backend/`](./backend) — Spring Boot service. See [`backend/README.md`](./backend/README.md).
- [`frontend/`](./frontend) — React + TS SPA. See [`frontend/README.md`](./frontend/README.md).
- [`docker-compose.yml`](./docker-compose.yml) — full topology used for both dev and the hackathon demo.
- [`load/k6-chat.js`](./load/k6-chat.js) — 300-VU k6 load scenario used for M8 hardening.
- [`CLAUDE.md`](./CLAUDE.md) — Claude Code working notes (commands, endpoint contracts, milestone summaries).
- [`PROMPT_HISTORY.md`](./PROMPT_HISTORY.md) — **complete prompt-by-prompt build history** (every change made to this repo by Claude Code).
