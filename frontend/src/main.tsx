import React from 'react';
import ReactDOM from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { QueryClientProvider } from '@tanstack/react-query';
import { Toaster } from 'sonner';
import App from '@/App';
import { bootstrapSession } from '@/api/http';
import { queryClient } from '@/api/queryClient';
import { useAuthStore } from '@/stores/authStore';
import '@/styles/index.css';

async function boot() {
  await bootstrapSession();
  useAuthStore.getState().setBootstrapped(true);
  const root = ReactDOM.createRoot(document.getElementById('root')!);
  root.render(
    <React.StrictMode>
      <QueryClientProvider client={queryClient}>
        <BrowserRouter>
          <App />
          <Toaster richColors position="top-right" closeButton />
        </BrowserRouter>
      </QueryClientProvider>
    </React.StrictMode>,
  );
}

void boot();
