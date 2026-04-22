package com.chatify.realtime.dto;

import com.chatify.message.MessageSentEvent;
import com.chatify.message.dto.MessageResponse;

/**
 * Payload broadcast on /topic/conversation.{id}. Clients switch on `kind` to
 * insert / replace / mark-deleted the message in their local state.
 */
public record WsMessageEnvelope(MessageSentEvent.Kind kind, MessageResponse message) {}
