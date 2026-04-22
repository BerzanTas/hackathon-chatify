import { Navigate, Route, Routes } from 'react-router-dom';
import AuthLayout from '@/routes/AuthLayout';
import LoginPage from '@/routes/auth/LoginPage';
import RegisterPage from '@/routes/auth/RegisterPage';
import ResetRequestPage from '@/routes/auth/ResetRequestPage';
import ResetConfirmPage from '@/routes/auth/ResetConfirmPage';
import AppShell from '@/routes/app/AppShell';
import ChatIndexPage from '@/routes/app/ChatIndexPage';
import ConversationPage from '@/routes/app/ConversationPage';
import PublicRoomsPage from '@/routes/app/PublicRoomsPage';
import ContactsPage from '@/routes/app/ContactsPage';
import SessionsPage from '@/routes/app/SessionsPage';
import ProfilePage from '@/routes/app/ProfilePage';
import { RedirectIfAuthed, RequireAuth } from '@/routes/guards';

export default function App() {
  return (
    <Routes>
      <Route element={<RedirectIfAuthed />}>
        <Route element={<AuthLayout />}>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
          <Route path="/password/reset" element={<ResetRequestPage />} />
          <Route path="/password/reset/confirm" element={<ResetConfirmPage />} />
        </Route>
      </Route>

      <Route element={<RequireAuth />}>
        <Route path="/app" element={<AppShell />}>
          <Route index element={<ChatIndexPage />} />
          <Route path="c/:conversationId" element={<ConversationPage />} />
          <Route path="rooms/public" element={<PublicRoomsPage />} />
          <Route path="contacts" element={<ContactsPage />} />
          <Route path="sessions" element={<SessionsPage />} />
          <Route path="profile" element={<ProfilePage />} />
        </Route>
      </Route>

      <Route path="*" element={<Navigate to="/app" replace />} />
    </Routes>
  );
}
