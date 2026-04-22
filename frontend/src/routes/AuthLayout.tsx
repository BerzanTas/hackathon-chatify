import { Outlet } from 'react-router-dom';

export default function AuthLayout() {
  return (
    <div className="flex min-h-screen flex-col">
      <header className="flex items-center border-b bg-card px-4 py-3 text-lg font-semibold">Chatify</header>
      <main className="flex flex-1 items-center justify-center bg-muted/30 p-4">
        <Outlet />
      </main>
    </div>
  );
}
