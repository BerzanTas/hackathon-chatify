package com.chatify.presence;

import com.chatify.conversation.repository.ConversationParticipantRepository;
import com.chatify.friendship.repository.FriendshipRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The set of users who are allowed to observe a subject's presence. Per the
 * plan this is (a) anyone sharing a conversation with the subject, and (b)
 * anyone accepted as a friend of the subject. Used both by the STOMP auth
 * interceptor to gate SUBSCRIBE on /topic/presence.{id} and by the broadcaster
 * to decide whether to publish at all.
 */
@Component
public class PresenceObservers {

    private final ConversationParticipantRepository participants;
    private final FriendshipRepository friendships;

    public PresenceObservers(ConversationParticipantRepository participants,
                             FriendshipRepository friendships) {
        this.participants = participants;
        this.friendships = friendships;
    }

    @Transactional(readOnly = true)
    public Set<UUID> findObserversOf(UUID subjectId) {
        Set<UUID> observers = new HashSet<>(participants.findObserversOf(subjectId));
        observers.addAll(friendships.findAcceptedFriendIds(subjectId));
        observers.remove(subjectId); // defensive
        return observers;
    }

    @Transactional(readOnly = true)
    public boolean isObserverOf(UUID observerId, UUID subjectId) {
        if (observerId.equals(subjectId)) return true;
        List<UUID> sharedConvs = participants.findObserversOf(subjectId);
        if (sharedConvs.contains(observerId)) return true;
        return friendships.findAcceptedFriendIds(subjectId).contains(observerId);
    }
}
