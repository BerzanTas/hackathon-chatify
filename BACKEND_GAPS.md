# Backend Gaps

Surfaced while implementing the `frontend/` SPA against the M1–M8 backend on 2026-04-21. Each item lists the requirement it touches, what the frontend needed, what the backend is missing, and a suggested shape for the fix. Fix these before claiming full §2 compliance.

---

## 3. CORS is disabled — frontend is locked to same-origin

- **Requirement:** §7 submission requires `docker compose up` to run the whole stack; no rule on origin.
- **Frontend impact:** Non-blocking today. `backend/src/main/java/com/chatify/config/SecurityConfig.java:65` calls `.cors(AbstractHttpConfigurer::disable)`; only `/ws` has `setAllowedOriginPatterns("*")` (`WebSocketConfig.java:26-27`). The frontend solves this with an nginx reverse proxy (`frontend/nginx.conf`) and a Vite dev proxy (`frontend/vite.config.ts`) so browser and backend always share an origin.
- **Becomes blocking if:** Anyone wants to host the SPA on a different origin (e.g. a CDN, a separate subdomain), or run the Vite dev server without a proxy against a non-localhost backend.
- **Suggested implementation:** Add a Spring `WebMvcConfigurer` that enables CORS with `allowedOriginPatterns` from a configurable property (e.g. `app.cors.allowed-origins`), `allowCredentials(true)` (required for the `chatify_refresh` cookie), and the methods/headers the API uses. Leave disabled by default to keep the same-origin posture; flip on via env in deploys that need it.

---

## 4. Rate-limit buckets are per-instance, not shared

- **Requirement:** §M8 plan decision; not in §2/§3 directly.
- **Frontend impact:** None today — the frontend just needs a 429 + `Retry-After`, which it already handles. But horizontal scaling of the backend will let a client sidestep the limits by round-robin-hitting different instances.
- **Backend today:** `com.chatify.common.ratelimit.RateLimitFilter` keeps buckets in a `ConcurrentHashMap` inside the JVM.
- **Suggested implementation:** Swap in a Redis-backed Bucket4j proxy (`io.github.bucket4j:bucket4j-redis`) so AUTH_IP / RESET_IP / MESSAGE_USER share state across instances. Redis is already in compose.

---

## How to use this file

When a future Claude session needs to close one of these gaps, point it at this file first. Each item is self-contained: the requirement, what's missing, the shape of the fix, and the follow-up frontend work. Cross-reference with `CLAUDE.md` (API surface) and the plan at `~/.claude/plans/based-on-the-2026-04-18-ai-herders-jam-r-binary-glacier.md`.

When a gap is closed, delete its section from this file rather than marking it "done" — drift is worse than absence.
