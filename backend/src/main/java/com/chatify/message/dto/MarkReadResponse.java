package com.chatify.message.dto;

import java.util.UUID;

public record MarkReadResponse(UUID lastReadMessageId, long unreadCount) {}
