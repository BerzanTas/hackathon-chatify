package com.chatify.friendship;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.friendship.dto.BlockResponse;
import com.chatify.friendship.dto.FriendRequestBody;
import com.chatify.friendship.dto.FriendshipResponse;
import com.chatify.friendship.entity.Friendship;
import com.chatify.friendship.entity.FriendshipId;
import com.chatify.friendship.entity.UserBlock;
import com.chatify.friendship.entity.UserBlockId;
import com.chatify.friendship.repository.FriendshipRepository;
import com.chatify.friendship.repository.UserBlockRepository;
import com.chatify.user.User;
import com.chatify.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FriendshipServiceTest {

    @Mock FriendshipRepository friendships;
    @Mock UserBlockRepository blocks;
    @Mock UserRepository users;

    @InjectMocks FriendshipService service;

    private AppUserPrincipal me;
    private UUID otherId;

    @BeforeEach
    void setUp() {
        me = new AppUserPrincipal(UUID.randomUUID(), "alice");
        otherId = UUID.randomUUID();
    }

    private User user(UUID id, String username) {
        return User.builder().id(id).username(username).email(username + "@x.com")
                .passwordHash("H").build();
    }

    private Friendship pending(UUID requester, UUID addressee, String msg) {
        return Friendship.builder()
                .id(new FriendshipId(requester, addressee))
                .status(FriendshipStatus.PENDING)
                .requestMessage(msg)
                .requestedAt(Instant.now())
                .build();
    }

    private Friendship accepted(UUID a, UUID b) {
        return Friendship.builder()
                .id(new FriendshipId(a, b))
                .status(FriendshipStatus.ACCEPTED)
                .requestedAt(Instant.now().minusSeconds(60))
                .respondedAt(Instant.now())
                .build();
    }

    // -------- sendRequest --------

    @Test
    void sendRequestHappyPathPersistsPendingAndReturnsOutgoing() {
        User other = user(otherId, "bob");
        when(users.findByUsername("bob")).thenReturn(Optional.of(other));
        when(blocks.existsBetween(me.id(), otherId)).thenReturn(false);
        when(friendships.findBetween(me.id(), otherId)).thenReturn(Optional.empty());
        when(friendships.save(any(Friendship.class))).thenAnswer(inv -> inv.getArgument(0));

        FriendshipResponse resp = service.sendRequest(me, new FriendRequestBody(" bob ", "hi"));

        assertThat(resp.otherUsername()).isEqualTo("bob");
        assertThat(resp.status()).isEqualTo(FriendshipStatus.PENDING);
        assertThat(resp.direction()).isEqualTo(FriendshipResponse.Direction.OUTGOING);
        assertThat(resp.requestMessage()).isEqualTo("hi");

        ArgumentCaptor<Friendship> cap = ArgumentCaptor.forClass(Friendship.class);
        verify(friendships).save(cap.capture());
        assertThat(cap.getValue().requesterId()).isEqualTo(me.id());
        assertThat(cap.getValue().addresseeId()).isEqualTo(otherId);
    }

    @Test
    void sendRequestUnknownUserThrows404() {
        when(users.findByUsername("ghost")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.sendRequest(me, new FriendRequestBody("ghost", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("USER_NOT_FOUND"));
    }

    @Test
    void sendRequestSoftDeletedUserThrows404() {
        User u = user(otherId, "bob");
        u.setDeletedAt(Instant.now());
        when(users.findByUsername("bob")).thenReturn(Optional.of(u));
        assertThatThrownBy(() -> service.sendRequest(me, new FriendRequestBody("bob", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("USER_NOT_FOUND"));
    }

    @Test
    void sendRequestToSelfRejected() {
        User self = user(me.id(), "alice");
        when(users.findByUsername("alice")).thenReturn(Optional.of(self));
        assertThatThrownBy(() -> service.sendRequest(me, new FriendRequestBody("alice", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CANNOT_FRIEND_SELF"));
    }

    @Test
    void sendRequestWhenBlockExistsThrows403() {
        User other = user(otherId, "bob");
        when(users.findByUsername("bob")).thenReturn(Optional.of(other));
        when(blocks.existsBetween(me.id(), otherId)).thenReturn(true);
        assertThatThrownBy(() -> service.sendRequest(me, new FriendRequestBody("bob", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("BLOCKED"));
    }

    @Test
    void sendRequestWhenAlreadyFriendsThrows409() {
        User other = user(otherId, "bob");
        when(users.findByUsername("bob")).thenReturn(Optional.of(other));
        when(friendships.findBetween(me.id(), otherId))
                .thenReturn(Optional.of(accepted(me.id(), otherId)));
        assertThatThrownBy(() -> service.sendRequest(me, new FriendRequestBody("bob", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("ALREADY_FRIENDS"));
    }

    @Test
    void sendRequestWhenPendingExistsThrows409() {
        User other = user(otherId, "bob");
        when(users.findByUsername("bob")).thenReturn(Optional.of(other));
        when(friendships.findBetween(me.id(), otherId))
                .thenReturn(Optional.of(pending(me.id(), otherId, null)));
        assertThatThrownBy(() -> service.sendRequest(me, new FriendRequestBody("bob", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("REQUEST_PENDING"));
    }

    // -------- accept --------

    @Test
    void acceptByAddresseeFlipsToAccepted() {
        // other is requester, me is addressee
        Friendship f = pending(otherId, me.id(), "hi");
        when(friendships.findBetween(me.id(), otherId)).thenReturn(Optional.of(f));
        when(users.findAllById(Set.of(otherId)))
                .thenReturn(List.of(user(otherId, "bob")));

        FriendshipResponse r = service.accept(me, otherId);

        assertThat(f.getStatus()).isEqualTo(FriendshipStatus.ACCEPTED);
        assertThat(f.getRespondedAt()).isNotNull();
        verify(friendships).save(f);
        assertThat(r.direction()).isEqualTo(FriendshipResponse.Direction.MUTUAL);
    }

    @Test
    void acceptWhenNotAddresseeThrows403() {
        // me is requester
        Friendship f = pending(me.id(), otherId, null);
        when(friendships.findBetween(me.id(), otherId)).thenReturn(Optional.of(f));
        assertThatThrownBy(() -> service.accept(me, otherId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_ADDRESSEE"));
    }

    @Test
    void acceptMissingRequestThrows404() {
        when(friendships.findBetween(me.id(), otherId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.accept(me, otherId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("REQUEST_NOT_FOUND"));
    }

    @Test
    void acceptAlreadyAcceptedIsIdempotent() {
        Friendship f = accepted(me.id(), otherId);
        when(friendships.findBetween(me.id(), otherId)).thenReturn(Optional.of(f));
        when(users.findAllById(Set.of(otherId))).thenReturn(List.of(user(otherId, "bob")));

        FriendshipResponse r = service.accept(me, otherId);

        verify(friendships, never()).save(any());
        assertThat(r.status()).isEqualTo(FriendshipStatus.ACCEPTED);
    }

    // -------- remove --------

    @Test
    void removeExistingFriendshipDeletes() {
        Friendship f = accepted(me.id(), otherId);
        when(friendships.findBetween(me.id(), otherId)).thenReturn(Optional.of(f));

        service.remove(me, otherId);

        verify(friendships).delete(f);
    }

    @Test
    void removeMissingThrows404() {
        when(friendships.findBetween(me.id(), otherId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.remove(me, otherId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("FRIENDSHIP_NOT_FOUND"));
    }

    // -------- block / unblock --------

    @Test
    void blockDeletesAnyFriendshipAndPersistsBlock() {
        User other = user(otherId, "bob");
        when(users.findById(otherId)).thenReturn(Optional.of(other));
        when(blocks.findById(new UserBlockId(me.id(), otherId))).thenReturn(Optional.empty());
        when(blocks.save(any(UserBlock.class))).thenAnswer(inv -> {
            UserBlock b = inv.getArgument(0);
            b.setCreatedAt(Instant.now());
            return b;
        });

        BlockResponse r = service.block(me, otherId);

        verify(friendships).deleteBetween(me.id(), otherId);
        verify(blocks).save(any(UserBlock.class));
        assertThat(r.blockedUserId()).isEqualTo(otherId);
        assertThat(r.blockedUsername()).isEqualTo("bob");
    }

    @Test
    void blockSelfRejected() {
        assertThatThrownBy(() -> service.block(me, me.id()))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CANNOT_BLOCK_SELF"));
    }

    @Test
    void blockUnknownUserThrows404() {
        when(users.findById(otherId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.block(me, otherId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("USER_NOT_FOUND"));
    }

    @Test
    void blockIdempotentReturnsExistingRow() {
        User other = user(otherId, "bob");
        UserBlock existing = UserBlock.builder()
                .id(new UserBlockId(me.id(), otherId))
                .createdAt(Instant.now().minusSeconds(10))
                .build();
        when(users.findById(otherId)).thenReturn(Optional.of(other));
        when(blocks.findById(new UserBlockId(me.id(), otherId))).thenReturn(Optional.of(existing));

        BlockResponse r = service.block(me, otherId);

        verify(friendships, never()).deleteBetween(any(), any());
        verify(blocks, never()).save(any());
        assertThat(r.blockedUserId()).isEqualTo(otherId);
    }

    @Test
    void unblockRemovesRow() {
        UserBlockId id = new UserBlockId(me.id(), otherId);
        when(blocks.existsById(id)).thenReturn(true);

        service.unblock(me, otherId);

        verify(blocks).deleteById(id);
    }

    @Test
    void unblockMissingThrows404() {
        when(blocks.existsById(new UserBlockId(me.id(), otherId))).thenReturn(false);
        assertThatThrownBy(() -> service.unblock(me, otherId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("BLOCK_NOT_FOUND"));
    }

    // -------- listings --------

    @Test
    void listAcceptedMapsAndSortsByRequestedAtDesc() {
        UUID bobId = UUID.randomUUID();
        UUID carolId = UUID.randomUUID();
        Friendship fBob = Friendship.builder()
                .id(new FriendshipId(bobId, me.id()))
                .status(FriendshipStatus.ACCEPTED)
                .requestedAt(Instant.now().minusSeconds(100))
                .build();
        Friendship fCarol = Friendship.builder()
                .id(new FriendshipId(me.id(), carolId))
                .status(FriendshipStatus.ACCEPTED)
                .requestedAt(Instant.now().minusSeconds(10)) // more recent
                .build();
        when(friendships.findByUserAndStatus(me.id(), FriendshipStatus.ACCEPTED))
                .thenReturn(List.of(fBob, fCarol));
        when(users.findAllById(any())).thenReturn(List.of(
                user(bobId, "bob"),
                user(carolId, "carol")));

        List<FriendshipResponse> out = service.listAccepted(me);

        assertThat(out).hasSize(2);
        assertThat(out.get(0).otherUsername()).isEqualTo("carol"); // most recent first
        assertThat(out.get(1).otherUsername()).isEqualTo("bob");
        assertThat(out).allMatch(r -> r.direction() == FriendshipResponse.Direction.MUTUAL);
    }

    @Test
    void listAcceptedEmptyShortcircuits() {
        when(friendships.findByUserAndStatus(me.id(), FriendshipStatus.ACCEPTED))
                .thenReturn(List.of());
        assertThat(service.listAccepted(me)).isEmpty();
    }

    @Test
    void listIncomingPending() {
        Friendship f = pending(otherId, me.id(), "hi");
        when(friendships.findIncoming(me.id(), FriendshipStatus.PENDING)).thenReturn(List.of(f));
        when(users.findAllById(any())).thenReturn(List.of(user(otherId, "bob")));
        List<FriendshipResponse> out = service.listIncomingPending(me);
        assertThat(out).hasSize(1);
        assertThat(out.get(0).direction()).isEqualTo(FriendshipResponse.Direction.INCOMING);
    }

    @Test
    void listOutgoingPending() {
        Friendship f = pending(me.id(), otherId, "hi");
        when(friendships.findOutgoing(me.id(), FriendshipStatus.PENDING)).thenReturn(List.of(f));
        when(users.findAllById(any())).thenReturn(List.of(user(otherId, "bob")));
        List<FriendshipResponse> out = service.listOutgoingPending(me);
        assertThat(out).hasSize(1);
        assertThat(out.get(0).direction()).isEqualTo(FriendshipResponse.Direction.OUTGOING);
    }

    @Test
    void listBlocksReturnsUsernamesAndHandlesDeletedUser() {
        UUID aId = UUID.randomUUID();
        UUID bId = UUID.randomUUID();
        UserBlock b1 = UserBlock.builder()
                .id(new UserBlockId(me.id(), aId))
                .createdAt(Instant.now().minusSeconds(30))
                .build();
        UserBlock b2 = UserBlock.builder()
                .id(new UserBlockId(me.id(), bId))
                .createdAt(Instant.now().minusSeconds(10))
                .build();
        User aliveUser = user(aId, "alive");
        User goneUser = user(bId, "gone");
        goneUser.setDeletedAt(Instant.now());

        when(blocks.findByIdBlockerId(me.id())).thenReturn(List.of(b1, b2));
        when(users.findAllById(any())).thenReturn(List.of(aliveUser, goneUser));

        List<BlockResponse> out = service.listBlocks(me);

        assertThat(out).hasSize(2);
        // Most recently blocked first
        assertThat(out.get(0).blockedUserId()).isEqualTo(bId);
        assertThat(out.get(0).blockedUsername()).isEqualTo("[deleted user]");
        assertThat(out.get(1).blockedUsername()).isEqualTo("alive");
    }

    @Test
    void listBlocksEmptyShortcircuits() {
        when(blocks.findByIdBlockerId(me.id())).thenReturn(List.of());
        assertThat(service.listBlocks(me)).isEmpty();
    }

    // -------- enforcement helpers --------

    @Test
    void areAcceptedFriendsTrueWhenStatusAccepted() {
        when(friendships.findBetween(me.id(), otherId))
                .thenReturn(Optional.of(accepted(me.id(), otherId)));
        assertThat(service.areAcceptedFriends(me.id(), otherId)).isTrue();
    }

    @Test
    void areAcceptedFriendsFalseWhenPending() {
        when(friendships.findBetween(me.id(), otherId))
                .thenReturn(Optional.of(pending(me.id(), otherId, null)));
        assertThat(service.areAcceptedFriends(me.id(), otherId)).isFalse();
    }

    @Test
    void areAcceptedFriendsFalseWhenNoRow() {
        when(friendships.findBetween(me.id(), otherId)).thenReturn(Optional.empty());
        assertThat(service.areAcceptedFriends(me.id(), otherId)).isFalse();
    }

    @Test
    void isBlockedBetweenDelegatesToBlocksRepo() {
        when(blocks.existsBetween(me.id(), otherId)).thenReturn(true);
        assertThat(service.isBlockedBetween(me.id(), otherId)).isTrue();
    }
}
