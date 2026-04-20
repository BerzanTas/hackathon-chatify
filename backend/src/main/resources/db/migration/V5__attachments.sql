-- V5: Attachments.
--
-- Each attachment belongs to exactly one message and cascades with it.
-- stored_path is the canonical location on the local FS (inside the
-- chatify-files volume); original_filename is kept only for Content-Disposition.
-- is_image gates the 3 MB image ceiling (general file limit stays 20 MB, which
-- Spring's multipart resolver enforces first). Uploader identity is derivable
-- from messages.sender_id so we don't duplicate it here.

CREATE TABLE attachments (
    id                UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    message_id        UUID        NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    original_filename TEXT        NOT NULL,
    stored_path       TEXT        NOT NULL UNIQUE,
    mime_type         TEXT        NOT NULL,
    size_bytes        BIGINT      NOT NULL CHECK (size_bytes >= 0 AND size_bytes <= 20971520),
    is_image          BOOLEAN     NOT NULL DEFAULT FALSE,
    comment           TEXT,
    uploaded_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_attachments_message ON attachments(message_id);
