import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuthStore } from '@/stores/authStore';

export function RequireAuth() {
  const { accessToken, bootstrapped } = useAuthStore();
  const location = useLocation();
  if (!bootstrapped) return null;
  if (!accessToken) {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  }
  return <Outlet />;
}

export function RedirectIfAuthed() {
  const { accessToken, bootstrapped } = useAuthStore();
  if (!bootstrapped) return null;
  if (accessToken) return <Navigate to="/app" replace />;
  return <Outlet />;
}
