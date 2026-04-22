import { useEffect, useMemo } from 'react';
import { Outlet } from 'react-router-dom';
import { TopMenu } from '@/components/layout/TopMenu';
import { SideList } from '@/components/layout/SideList';
import { ensureConnected, deactivateStomp } from '@/ws/stompClient';
import { startHeartbeat, stopHeartbeat } from '@/ws/heartbeat';
import { usePresenceStream } from '@/ws/usePresenceStream';
import { useAuthStore } from '@/stores/authStore';

export default function AppShell() {
  const userId = useAuthStore((s) => s.user?.id ?? null);
  // Always subscribe to our own presence topic and seed the snapshot, so the
  // caller's own ONLINE/AFK/OFFLINE transitions land in the presence store
  // regardless of which page they're on. Without this, every page other than
  // a room's MembersPanel leaves `presenceStore.map[me.id]` empty and the UI
  // falls back to the OFFLINE default.
  const selfIds = useMemo(() => (userId ? [userId] : []), [userId]);
  usePresenceStream(selfIds);

  useEffect(() => {
    ensureConnected();
    startHeartbeat();
    return () => {
      stopHeartbeat();
      deactivateStomp();
    };
  }, []);

  return (
    <div className="flex h-screen flex-col">
      <TopMenu />
      <div className="flex flex-1 overflow-hidden">
        <SideList />
        <main className="flex flex-1 overflow-hidden">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
