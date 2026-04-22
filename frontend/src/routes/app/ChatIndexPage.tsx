import { EmptyState } from '@/components/common/EmptyState';

export default function ChatIndexPage() {
  return (
    <div className="flex flex-1 items-center justify-center">
      <EmptyState
        title="Welcome to Chatify"
        description="Pick a conversation on the left, or create a new room to get started."
      />
    </div>
  );
}
