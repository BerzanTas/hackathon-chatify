package com.chatify.jobs;

/**
 * Payload on the {@code files.cleanup} queue — an absolute path to a blob that
 * should be unlinked from disk. Paths are opaque strings rather than UUIDs so
 * the consumer does not need to replay the storage-layout logic.
 */
public record FileCleanupEvent(String storedPath) {
}
