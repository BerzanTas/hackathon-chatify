// k6 load smoke for Chatify. Matches the plan's scenario: 300 concurrent
// users in rooms of ~50, each sending 1 message/s for 2 minutes. Asserts
// p95 send latency under 3s.
//
//   docker run --rm -i --network host grafana/k6 run - <load/k6-chat.js
//     (or with a local k6 binary: `k6 run load/k6-chat.js`)
//
// Environment:
//   BASE_URL            — backend base URL (default http://localhost:8081)
//   VUS                 — concurrent users (default 300)
//   DURATION            — total run time (default 2m)
//   ROOMS               — how many rooms to fan users across (default 6 → ~50 per room)
//   MSG_INTERVAL_MS     — per-VU send cadence in ms (default 1000)

import http from 'k6/http';
import { check, sleep } from 'k6';
import { Trend, Rate } from 'k6/metrics';
import { uuidv4 } from 'https://jslib.k6.io/k6-utils/1.4.0/index.js';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8081';
const VUS = parseInt(__ENV.VUS || '300', 10);
const DURATION = __ENV.DURATION || '2m';
const ROOMS = parseInt(__ENV.ROOMS || '6', 10);
const MSG_INTERVAL_MS = parseInt(__ENV.MSG_INTERVAL_MS || '1000', 10);

const sendLatency = new Trend('chat_send_latency_ms', true);
const sendFailures = new Rate('chat_send_failures');
const rateLimited = new Rate('chat_rate_limited');

export const options = {
  vus: VUS,
  duration: DURATION,
  thresholds: {
    chat_send_latency_ms: ['p(95)<3000'],
    chat_send_failures: ['rate<0.01'],
    http_req_failed: ['rate<0.05'],
  },
};

const ROOM_HOLDER = new SharedKeeper();

function SharedKeeper() {
  this.rooms = [];
  this.setup = false;
}

export function setup() {
  const rooms = [];
  for (let i = 0; i < ROOMS; i++) {
    const adminUser = registerUser(`k6adm_${i}_${uuidv4().slice(0, 8)}`);
    if (!adminUser) continue;
    const roomName = `k6room_${i}_${Date.now().toString().slice(-6)}`;
    const res = http.post(`${BASE_URL}/rooms`, JSON.stringify({
      name: roomName,
      description: 'k6 load-test room',
      visibility: 'PUBLIC',
    }), { headers: authHeaders(adminUser.token) });
    if (res.status === 201) {
      const room = JSON.parse(res.body);
      rooms.push(room.id);
    }
  }
  return { rooms };
}

export default function (data) {
  if (!data.rooms.length) {
    console.error('No rooms set up; aborting VU.');
    return;
  }
  const user = registerUser(`k6u_${__VU}_${uuidv4().slice(0, 6)}`);
  if (!user) return;

  const roomId = data.rooms[__VU % data.rooms.length];
  http.post(`${BASE_URL}/rooms/${roomId}/join`, null, { headers: authHeaders(user.token) });

  const deadline = Date.now() + toMillis(DURATION);
  while (Date.now() < deadline) {
    const body = JSON.stringify({ content: `hello from VU ${__VU} @ ${Date.now()}` });
    const start = Date.now();
    const res = http.post(`${BASE_URL}/conversations/${roomId}/messages`, body,
      { headers: authHeaders(user.token), tags: { endpoint: 'send_message' } });
    sendLatency.add(Date.now() - start);
    const ok = check(res, {
      'message accepted or throttled': r => r.status === 201 || r.status === 429,
    });
    sendFailures.add(!ok);
    if (res.status === 429) rateLimited.add(1); else rateLimited.add(0);
    sleep(jitter(MSG_INTERVAL_MS) / 1000);
  }
}

function registerUser(username) {
  const email = `${username}@k6.local`;
  const body = JSON.stringify({ email, username, password: 'k6_pwd_1234567' });
  const res = http.post(`${BASE_URL}/auth/register`, body,
    { headers: { 'Content-Type': 'application/json' }, tags: { endpoint: 'register' } });
  if (res.status !== 200 && res.status !== 201) {
    console.warn(`register ${username} failed: ${res.status} ${res.body}`);
    return null;
  }
  const parsed = JSON.parse(res.body);
  return { token: parsed.accessToken, username };
}

function authHeaders(token) {
  return {
    'Content-Type': 'application/json',
    Authorization: `Bearer ${token}`,
  };
}

function jitter(ms) {
  return ms * (0.85 + Math.random() * 0.3);
}

function toMillis(duration) {
  const m = duration.match(/^(\d+)([smh])$/);
  if (!m) return 60_000;
  const n = parseInt(m[1], 10);
  return n * ({ s: 1_000, m: 60_000, h: 3_600_000 }[m[2]] || 1);
}
