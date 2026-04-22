import { useInfiniteQuery } from '@tanstack/react-query';
import { messagesApi } from '@/api/endpoints/messages';
import { qk } from '@/api/queryKeys';
import type { MessageResponse, UUID } from '@/types/api';

const PAGE_SIZE = 50;

export function useMessageHistory(conversationId: UUID | undefined) {
  return useInfiniteQuery<MessageResponse[], Error, { pages: MessageResponse[][]; pageParams: (UUID | undefined)[] }, ReturnType<typeof qk.conversationMessages>, UUID | undefined>({
    queryKey: conversationId ? qk.conversationMessages(conversationId) : qk.conversationMessages('__none__'),
    enabled: !!conversationId,
    queryFn: ({ pageParam }) =>
      messagesApi.history(conversationId!, { before: pageParam, size: PAGE_SIZE }),
    initialPageParam: undefined,
    getNextPageParam: (lastPage) => {
      if (!lastPage || lastPage.length < PAGE_SIZE) return undefined;
      return lastPage[lastPage.length - 1]?.id;
    },
  });
}
