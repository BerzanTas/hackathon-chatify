import { Client, type IMessage, type StompSubscription } from '@stomp/stompjs';
import SockJS from 'sockjs-client';
import { useAuthStore } from '@/stores/authStore';

type Handler = (body: string, headers: IMessage['headers']) => void;

interface Subscription {
  destination: string;
  handler: Handler;
  stomp?: StompSubscription;
}

const subs: Subscription[] = [];
const connectedListeners = new Set<(connected: boolean) => void>();
let connected = false;

function notify(c: boolean) {
  connected = c;
  connectedListeners.forEach((cb) => cb(c));
}

const client = new Client({
  webSocketFactory: () => new SockJS('/ws') as unknown as WebSocket,
  reconnectDelay: 2_000,
  heartbeatIncoming: 10_000,
  heartbeatOutgoing: 10_000,
  debug: () => {},
  beforeConnect: () => {
    const token = useAuthStore.getState().accessToken;
    client.connectHeaders = token ? { Authorization: `Bearer ${token}` } : {};
  },
  onConnect: () => {
    for (const s of subs) {
      if (!s.stomp) {
        s.stomp = client.subscribe(s.destination, (msg) => s.handler(msg.body, msg.headers));
      }
    }
    notify(true);
  },
  onDisconnect: () => {
    for (const s of subs) s.stomp = undefined;
    notify(false);
  },
  onStompError: () => notify(false),
  onWebSocketClose: () => notify(false),
});

export function ensureConnected() {
  if (!client.active) client.activate();
}

export function deactivateStomp() {
  void client.deactivate();
}

export function subscribe(destination: string, handler: Handler): () => void {
  const entry: Subscription = { destination, handler };
  subs.push(entry);
  if (client.connected) {
    entry.stomp = client.subscribe(destination, (msg) => handler(msg.body, msg.headers));
  } else {
    ensureConnected();
  }
  return () => {
    const idx = subs.indexOf(entry);
    if (idx >= 0) subs.splice(idx, 1);
    try {
      entry.stomp?.unsubscribe();
    } catch {
      // ignore
    }
  };
}

export function publish(destination: string, body: string = '{}') {
  if (!client.connected) return;
  client.publish({ destination, body });
}

export function isConnected() {
  return connected;
}

export function onConnectionChange(cb: (connected: boolean) => void): () => void {
  connectedListeners.add(cb);
  cb(connected);
  return () => {
    connectedListeners.delete(cb);
  };
}
