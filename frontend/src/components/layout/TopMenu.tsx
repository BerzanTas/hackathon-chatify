import { Link, NavLink, useNavigate } from 'react-router-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { LogOut } from 'lucide-react';
import { authApi } from '@/api/endpoints/auth';
import { qk } from '@/api/queryKeys';
import { useAuthStore } from '@/stores/authStore';
import { usePresenceStore } from '@/stores/presenceStore';
import { deactivateStomp } from '@/ws/stompClient';
import { stopHeartbeat } from '@/ws/heartbeat';
import { PresenceDot } from '@/features/presence/PresenceDot';
import { Avatar } from '@/components/common/Avatar';
import { Button } from '@/components/ui/button';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { cn } from '@/lib/cn';

const navClasses = ({ isActive }: { isActive: boolean }) =>
  cn('rounded-md px-3 py-1.5 text-sm transition-colors hover:bg-accent hover:text-accent-foreground',
    isActive && 'bg-accent text-accent-foreground font-medium');

export function TopMenu() {
  const user = useAuthStore((s) => s.user);
  const clearAuth = useAuthStore((s) => s.clearAuth);
  const selfPresence = usePresenceStore((s) => (user?.id ? s.map[user.id] : undefined));
  const navigate = useNavigate();
  const qc = useQueryClient();

  const logout = useMutation({
    mutationFn: authApi.logout,
    onSettled: () => {
      // Tear down presence-related state *before* clearAuth so the final
      // STOMP DISCONNECT frame still carries the current principal (the
      // backend's disconnect listener schedules tab removal from it), and
      // so a subsequent login does not see the previous user's stale dots.
      stopHeartbeat();
      deactivateStomp();
      usePresenceStore.getState().reset();
      clearAuth();
      qc.removeQueries({ queryKey: qk.me() });
      navigate('/login', { replace: true });
    },
  });

  return (
    <header className="flex h-12 items-center border-b bg-card px-4">
      <Link to="/app" className="mr-6 text-lg font-semibold">Chatify</Link>
      <nav className="flex items-center gap-1">
        <NavLink to="/app/rooms/public" className={navClasses}>Public Rooms</NavLink>
        <NavLink to="/app/contacts" className={navClasses}>Contacts</NavLink>
        <NavLink to="/app/sessions" className={navClasses}>Sessions</NavLink>
      </nav>
      <div className="ml-auto flex items-center gap-2">
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <button className="flex items-center gap-2 rounded-md px-2 py-1 hover:bg-accent">
              <span className="relative inline-flex">
                <Avatar username={user?.username ?? '?'} size={28} />
                <PresenceDot
                  state={selfPresence?.state ?? 'OFFLINE'}
                  className="absolute -bottom-0.5 -right-0.5 rounded-full bg-card px-0 leading-none"
                />
              </span>
              <span className="text-sm font-medium">{user?.username}</span>
            </button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end">
            <DropdownMenuLabel>{user?.email}</DropdownMenuLabel>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={() => navigate('/app/profile')}>Profile</DropdownMenuItem>
            <DropdownMenuItem onClick={() => navigate('/app/sessions')}>Sessions</DropdownMenuItem>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={() => logout.mutate()}>
              <LogOut className="mr-2 h-4 w-4" /> Sign out
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
        <Button variant="ghost" size="icon" onClick={() => logout.mutate()} aria-label="Sign out">
          <LogOut className="h-4 w-4" />
        </Button>
      </div>
    </header>
  );
}
