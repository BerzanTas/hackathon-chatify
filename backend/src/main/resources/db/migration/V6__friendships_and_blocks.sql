-- V6: friendships and user blocks.
--
-- friendships is an ordered pair (requester, addressee) with status progressing
-- pending → accepted. A block creates a user_blocks row AND deletes any
-- friendship row in either direction in a single transaction.

CREATE TABLE friendships (
    requester_id     UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    addressee_id     UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status           TEXT        NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED')),
    request_message  TEXT,
    requested_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    responded_at     TIMESTAMPTZ,
    PRIMARY KEY (requester_id, addressee_id),
    CONSTRAINT friendship_no_self CHECK (requester_id <> addressee_id)
);

CREATE INDEX idx_friendships_addressee ON friendships(addressee_id);
CREATE INDEX idx_friendships_status    ON friendships(status);

CREATE TABLE user_blocks (
    blocker_id  UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    blocked_id  UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (blocker_id, blocked_id),
    CONSTRAINT block_no_self CHECK (blocker_id <> blocked_id)
);

CREATE INDEX idx_user_blocks_blocked ON user_blocks(blocked_id);
