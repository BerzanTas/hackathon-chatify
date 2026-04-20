-- V3: Conversations, rooms, participants, room bans, room invitations.
-- Rooms are a specialization of conversations (PK = conversation_id). DMs will
-- slot into the same conversations table in a later milestone.

CREATE TABLE conversations (
    id         UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    type       TEXT        NOT NULL CHECK (type IN ('ROOM', 'PERSONAL')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE rooms (
    conversation_id UUID        PRIMARY KEY REFERENCES conversations(id) ON DELETE CASCADE,
    name            CITEXT      NOT NULL UNIQUE
                                CHECK (name ~ '^[A-Za-z0-9][A-Za-z0-9._-]{2,31}$'),
    description     TEXT,
    visibility      TEXT        NOT NULL CHECK (visibility IN ('PUBLIC', 'PRIVATE')),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE conversation_participants (
    conversation_id       UUID        NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    user_id               UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role                  TEXT        NOT NULL CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER')),
    joined_at             TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_read_message_id  UUID,
    PRIMARY KEY (conversation_id, user_id)
);

CREATE INDEX idx_conversation_participants_user ON conversation_participants(user_id);

-- Exactly one owner per room enforced at app layer; add a partial unique index as a safety net.
CREATE UNIQUE INDEX uq_conversation_single_owner
    ON conversation_participants(conversation_id)
    WHERE role = 'OWNER';

CREATE TABLE room_bans (
    room_id    UUID        NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    user_id    UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    banned_by  UUID                 REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (room_id, user_id)
);

CREATE INDEX idx_room_bans_user ON room_bans(user_id);

CREATE TABLE room_invitations (
    room_id    UUID        NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    user_id    UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    invited_by UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (room_id, user_id)
);

CREATE INDEX idx_room_invitations_user ON room_invitations(user_id);
