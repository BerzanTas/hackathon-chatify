# chatify-frontend

React + TypeScript single-page app that talks to the Spring backend. Built with Vite, styled with Tailwind, served in production by nginx as a same-origin reverse proxy in front of the API and `/ws` WebSocket.

## Stack

- **React 18 + TypeScript**, Vite 5 build
- **Tailwind v3** + a small set of **shadcn-style Radix primitives** (`Dialog`, `Tabs`, `DropdownMenu`, `ScrollArea`, `Accordion`, `Tooltip`, `Popover`, …)
- **TanStack Query v5** for server state (with a central `queryKeys` factory)
- **Zustand** for local UI / auth / presence state (`stores/{auth,ui,presence}Store.ts`)
- **axios** client with a 401 → `/auth/refresh` → retry interceptor and a single in-flight refresh
- **`@stomp/stompjs` + SockJS** singleton with JWT-on-CONNECT and reconnect backfill via `?since=<lastSeenId>`
- **react-virtuoso** for virtualized infinite-scroll message lists
- **react-hook-form + zod** for forms, **sonner** for toasts, **emoji-picker-react**, **date-fns**, **lucide-react**
- **Vitest + jsdom + @testing-library/react** for unit tests

## Layout (`src/`)

```
api/           – axios client, endpoint modules, queryKeys, queryClient
components/    – layout (TopMenu, SideList) + UI primitives
features/      – feature modules: auth, rooms, dm, friendships, presence, profile…
routes/        – React Router routes (AppShell, Login, Register, ChatPage, …)
stores/        – Zustand stores
ws/            – STOMP singleton, heartbeat, activity tracker, topic hooks
lib/           – small helpers (cn, withToken, formatters)
types/         – shared TS types mirroring the backend DTOs
```

## Run

| Goal                              | Command                          |
|-----------------------------------|----------------------------------|
| Dev server (Vite, HMR)            | `npm run dev` (proxies `/auth`, `/ws`, etc. to `localhost:8081` per `vite.config.ts`) |
| Type-check only                   | `npm run typecheck`              |
| Production build                  | `npm run build`                  |
| Preview production build          | `npm run preview`                |
| Unit tests                        | `npm test` / `npm run test:watch`|
| Containerized (recommended)       | from repo root: `docker compose up -d --build frontend` |

Container build is multi-stage: `node` builds the static bundle, then `nginx:alpine` serves it on port `80` (host port `${FRONTEND_PORT}`, default `3000`). `nginx.conf` reverse-proxies all backend paths under the same origin so the SPA never needs CORS or a separate API URL.

## Notable design choices

- **Same origin via nginx** — the SPA fetches `/auth/login` etc. directly; nginx forwards to the backend container and upgrades `/ws` to a WebSocket.
- **Persistent login** — `AuthBootstrap` calls `/auth/refresh` on cold start; the axios interceptor seeds / clears `qk.me` on success / failure so the app reflects auth state immediately.
- **Presence** — per-tab 20 s heartbeat to `/app/presence.heartbeat` carries an `{active}` flag (true if mouse / keyboard / scroll / focus within the last 60 s). A REST `/presence?userIds=…` snapshot seeds the store on mount; live updates flow over `/topic/presence.{userId}`. The store does a timestamp-monotonic merge so a slow snapshot never clobbers a fresh live event.
- **Attachments** — new-tab navigations to `/attachments/{id}` use `?access_token=<jwt>` (the backend allows the query-param fallback only on `GET /attachments/**`); inline images and PDFs render via `Content-Disposition: inline`.
- **Reconnect** — on STOMP reconnect the message hook calls `GET /conversations/{id}/messages?since=<lastSeenId>` to backfill anything missed before resubscribing to the topic.

Detailed REST contract that the client targets is documented in the root [`CLAUDE.md`](../CLAUDE.md).
