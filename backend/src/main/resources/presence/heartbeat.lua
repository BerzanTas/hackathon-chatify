-- Atomic per-tab heartbeat.
--
-- KEYS[1] = presence:user:{userId}         -- hash of tabId -> "beatAt:activeAt"
-- KEYS[2] = presence:dirty                 -- set of userIds awaiting re-evaluation
-- KEYS[3] = presence:state:{userId}        -- last published state
--
-- ARGV[1] = tabId (this STOMP session's id)
-- ARGV[2] = now epoch seconds
-- ARGV[3] = tab TTL seconds
-- ARGV[4] = userId
-- ARGV[5] = active flag, "1" if the user interacted with this tab within the
--           last onlineThreshold, "0" otherwise
--
-- Returns 1 if this tabId was NOT previously in the hash (i.e. a brand-new
-- tab or a page refresh that opened a fresh STOMP session), 0 if the same
-- tab has already been heartbeating.
--
-- Value format: each hash entry stores two epoch-second timestamps joined by
-- a colon, "beatAt:activeAt". `beatAt` always advances to `now` (proves the
-- tab is alive for the §2.2.3 "offline only when all tabs are closed" rule);
-- `activeAt` only advances on active=1 beats (drives the §2.2.2 ONLINE/AFK
-- split). On active=0 we preserve the prior `activeAt` so that a tab that
-- was active 30 s ago and has since gone idle stays derivable as ONLINE for
-- another 30 s, then flips to AFK on the next tick — without the tab hash
-- ever emptying.
--
-- Legacy fallback: a hash value that's a plain number (written by older
-- backends before the schema change) is treated as `beatAt == activeAt`.
--
-- Semantics: whenever we see a *new* session for this user we DEL the state
-- cache. Without this, page refresh triggers a bug: the old STOMP session's
-- tab entry is still in the hash (3 s disconnect-grace window), so a plain
-- HLEN check reports "not a 0->1 transition" and the subsequent
-- evaluateAndBroadcast dedupes against the pre-refresh ONLINE — the freshly
-- mounted frontend's empty presenceStore then never gets an event and every
-- dot renders OFFLINE. Clearing the cache forces the next broadcast so the
-- new observer (or refreshed self) always sees current state.

local hashKey   = KEYS[1]
local dirtyKey  = KEYS[2]
local stateKey  = KEYS[3]
local tabId     = ARGV[1]
local now       = tonumber(ARGV[2])
local ttl       = tonumber(ARGV[3])
local userId    = ARGV[4]
local active    = tonumber(ARGV[5]) or 0

local wasPresent = redis.call('HEXISTS', hashKey, tabId)
if tonumber(wasPresent) == 0 then
  redis.call('DEL', stateKey)
end

local priorActiveAt = 0
local existing = redis.call('HGET', hashKey, tabId)
if existing then
  local colon = string.find(existing, ':', 1, true)
  if colon then
    priorActiveAt = tonumber(string.sub(existing, colon + 1)) or 0
  else
    -- legacy single-number entry: treat it as both beatAt and activeAt
    priorActiveAt = tonumber(existing) or 0
  end
end

local activeAt
if active == 1 then
  activeAt = now
else
  activeAt = priorActiveAt
end

redis.call('HSET',   hashKey, tabId, now .. ':' .. activeAt)
redis.call('EXPIRE', hashKey, ttl)
redis.call('SADD',   dirtyKey, userId)
return 1 - tonumber(wasPresent)
