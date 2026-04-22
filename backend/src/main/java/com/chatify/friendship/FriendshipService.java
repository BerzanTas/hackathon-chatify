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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class FriendshipService {

    private final FriendshipRepository friendships;
    private final UserBlockRepository blocks;
    private final UserRepository users;

    public FriendshipService(FriendshipRepository friendships,
                             UserBlockRepository blocks,
                             UserRepository users) {
        this.friendships = friendships;
        this.blocks = blocks;
        this.users = users;
    }

    // -------- requests --------

    @Transactional
    public FriendshipResponse sendRequest(AppUserPrincipal me, FriendRequestBody body) {
        User other = users.findByUsername(body.username().trim())
                .filter(u -> u.getDeletedAt() == null)
                .orElseThrow(() -> AppException.notFound("USER_NOT_FOUND", "User not found"));
        if (other.getId().equals(me.id())) {
            throw AppException.badRequest("CANNOT_FRIEND_SELF", "Cannot send a friend request to yourself");
        }
        if (blocks.existsBetween(me.id(), other.getId())) {
            throw AppException.forbidden("BLOCKED", "Cannot send a friend request while a block is in place");
        }
        friendships.findBetween(me.id(), other.getId()).ifPresent(existing -> {
            if (existing.getStatus() == FriendshipStatus.ACCEPTED) {
                throw AppException.conflict("ALREADY_FRIENDS", "You are already friends");
            }
            throw AppException.conflict("REQUEST_PENDING", "A friend request already exists between you");
        });

        Friendship saved = friendships.save(Friendship.builder()
                .id(new FriendshipId(me.id(), other.getId()))
                .status(FriendshipStatus.PENDING)
                .requestMessage(body.message())
                .requestedAt(Instant.now())
                .build());
        return toResponse(saved, me.id(), Map.of(other.getId(), other));
    }

    @Transactional
    public FriendshipResponse accept(AppUserPrincipal me, UUID otherUserId) {
        Friendship f = friendships.findBetween(me.id(), otherUserId)
                .orElseThrow(() -> AppException.notFound("REQUEST_NOT_FOUND", "No friend request between you"));
        if (f.getStatus() == FriendshipStatus.ACCEPTED) {
            return toResponse(f, me.id(), loadUsers(Set.of(otherUserId)));
        }
        // Only the addressee can accept
        if (!f.addresseeId().equals(me.id())) {
            throw AppException.forbidden("NOT_ADDRESSEE", "Only the addressee can accept this request");
        }
        f.setStatus(FriendshipStatus.ACCEPTED);
        f.setRespondedAt(Instant.now());
        friendships.save(f);
        return toResponse(f, me.id(), loadUsers(Set.of(otherUserId)));
    }

    /**
     * Removes the relationship (rejects a pending request or unfriends an accepted one).
     * Either party may call this — the semantics are the same: drop the row.
     */
    @Transactional
    public void remove(AppUserPrincipal me, UUID otherUserId) {
        Friendship f = friendships.findBetween(me.id(), otherUserId)
                .orElseThrow(() -> AppException.notFound("FRIENDSHIP_NOT_FOUND", "No friendship or request between you"));
        friendships.delete(f);
    }

    // -------- listings --------

    @Transactional(readOnly = true)
    public List<FriendshipResponse> listAccepted(AppUserPrincipal me) {
        List<Friendship> rows = friendships.findByUserAndStatus(me.id(), FriendshipStatus.ACCEPTED);
        return decorate(rows, me.id());
    }

    @Transactional(readOnly = true)
    public List<FriendshipResponse> listIncomingPending(AppUserPrincipal me) {
        List<Friendship> rows = friendships.findIncoming(me.id(), FriendshipStatus.PENDING);
        return decorate(rows, me.id());
    }

    @Transactional(readOnly = true)
    public List<FriendshipResponse> listOutgoingPending(AppUserPrincipal me) {
        List<Friendship> rows = friendships.findOutgoing(me.id(), FriendshipStatus.PENDING);
        return decorate(rows, me.id());
    }

    // -------- blocks --------

    @Transactional
    public BlockResponse block(AppUserPrincipal me, UUID otherUserId) {
        if (otherUserId.equals(me.id())) {
            throw AppException.badRequest("CANNOT_BLOCK_SELF", "Cannot block yourself");
        }
        User other = users.findById(otherUserId)
                .filter(u -> u.getDeletedAt() == null)
                .orElseThrow(() -> AppException.notFound("USER_NOT_FOUND", "User not found"));

        UserBlockId id = new UserBlockId(me.id(), otherUserId);
        UserBlock existing = blocks.findById(id).orElse(null);
        if (existing != null) {
            return new BlockResponse(otherUserId, other.getUsername(), existing.getCreatedAt());
        }
        // Blocking terminates any friendship in either direction (§2.3.5).
        friendships.deleteBetween(me.id(), otherUserId);
        UserBlock saved = blocks.save(UserBlock.builder()
                .id(id)
                .createdAt(Instant.now())
                .build());
        return new BlockResponse(otherUserId, other.getUsername(), saved.getCreatedAt());
    }

    @Transactional
    public void unblock(AppUserPrincipal me, UUID otherUserId) {
        UserBlockId id = new UserBlockId(me.id(), otherUserId);
        if (!blocks.existsById(id)) {
            throw AppException.notFound("BLOCK_NOT_FOUND", "No block to remove");
        }
        blocks.deleteById(id);
        // Note: does NOT restore any friendship — the pair must re-request.
    }

    @Transactional(readOnly = true)
    public List<BlockResponse> listBlocks(AppUserPrincipal me) {
        List<UserBlock> rows = blocks.findByIdBlockerId(me.id());
        if (rows.isEmpty()) return List.of();
        Set<UUID> ids = rows.stream().map(UserBlock::blockedId).collect(Collectors.toSet());
        Map<UUID, User> usersById = loadUsers(ids);
        return rows.stream()
                .map(b -> {
                    User u = usersById.get(b.blockedId());
                    String name = (u == null || u.getDeletedAt() != null) ? "[deleted user]" : u.getUsername();
                    return new BlockResponse(b.blockedId(), name, b.getCreatedAt());
                })
                .sorted(Comparator.comparing(BlockResponse::createdAt).reversed())
                .toList();
    }

    // -------- enforcement helpers (used by messaging) --------

    @Transactional(readOnly = true)
    public boolean areAcceptedFriends(UUID a, UUID b) {
        return friendships.findBetween(a, b)
                .map(f -> f.getStatus() == FriendshipStatus.ACCEPTED)
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean isBlockedBetween(UUID a, UUID b) {
        return blocks.existsBetween(a, b);
    }

    // -------- shaping --------

    private List<FriendshipResponse> decorate(List<Friendship> rows, UUID meId) {
        if (rows.isEmpty()) return List.of();
        Set<UUID> otherIds = rows.stream()
                .map(f -> otherOf(f, meId))
                .collect(Collectors.toSet());
        Map<UUID, User> usersById = loadUsers(otherIds);
        return rows.stream()
                .map(f -> toResponse(f, meId, usersById))
                .sorted(Comparator.comparing(FriendshipResponse::requestedAt).reversed())
                .toList();
    }

    private FriendshipResponse toResponse(Friendship f, UUID meId, Map<UUID, User> usersById) {
        UUID otherId = otherOf(f, meId);
        User other = usersById.get(otherId);
        String name = (other == null || other.getDeletedAt() != null) ? "[deleted user]" : other.getUsername();
        FriendshipResponse.Direction direction = f.getStatus() == FriendshipStatus.ACCEPTED
                ? FriendshipResponse.Direction.MUTUAL
                : f.requesterId().equals(meId)
                    ? FriendshipResponse.Direction.OUTGOING
                    : FriendshipResponse.Direction.INCOMING;
        return new FriendshipResponse(
                otherId,
                name,
                f.getStatus(),
                direction,
                f.getRequestMessage(),
                f.getRequestedAt(),
                f.getRespondedAt());
    }

    private UUID otherOf(Friendship f, UUID meId) {
        return f.requesterId().equals(meId) ? f.addresseeId() : f.requesterId();
    }

    private Map<UUID, User> loadUsers(Set<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        return users.findAllById(ids).stream()
                .collect(Collectors.toMap(User::getId, u -> u));
    }
}
