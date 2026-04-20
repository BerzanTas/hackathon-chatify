-- V4: Messages, DM conversation lookup, last-read FK.
--
-- Design notes:
-- - Messages are soft-deleted (deleted_at) so reply-to chains stay intact.
-- - sender_id is ON DELETE SET NULL: if a user is ever hard-deleted, their
--   messages survive but render as "[deleted user]".
-- - reply_to_id is ON DELETE SET NULL as a safety net; in practice targets
--   are soft-deleted so the FK stays valid.
-- - 3 KB UTF-8 ceiling enforced via octet_length CHECK (bytes, not chars).
-- - (conversation_id, created_at DESC, id DESC) index powers infinite scroll.
-- - personal_dm_pairs canonicalizes the two-user lookup: store the sorted
--   (low, high) pair with a CHECK preventing reversed rows, and a unique
--   conversation_id so each pair maps to exactly one conversation.

CREATE TABLE messages (
    id              UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    conversation_id UUID        NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    sender_id       UUID                 REFERENCES users(id) ON DELETE SET NULL,
    content         TEXT        NOT NULL CHECK (octet_length(content) <= 3072),
    reply_to_id     UUID                 REFERENCES messages(id) ON DELETE SET NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    edited_at       TIMESTAMPTZ,
    deleted_at      TIMESTAMPTZ
);

CREATE INDEX idx_messages_conversation_paging
    ON messages (conversation_id, created_at DESC, id DESC);

CREATE INDEX idx_messages_sender
    ON messages (sender_id)
    WHERE sender_id IS NOT NULL;

CREATE TABLE personal_dm_pairs (
    user_low_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    user_high_id    UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    conversation_id UUID NOT NULL UNIQUE REFERENCES conversations(id) ON DELETE CASCADE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (user_low_id, user_high_id),
    CHECK (user_low_id < user_high_id)
);

-- Retrofit the FK on conversation_participants now that messages exists.
ALTER TABLE conversation_participants
    ADD CONSTRAINT fk_conversation_participants_last_read
    FOREIGN KEY (last_read_message_id)
    REFERENCES messages(id)
    ON DELETE SET NULL;
