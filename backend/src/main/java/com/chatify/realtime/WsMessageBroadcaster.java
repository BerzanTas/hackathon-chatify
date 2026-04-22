package com.chatify.realtime;

import com.chatify.message.MessageSentEvent;
import com.chatify.message.MessageService;
import com.chatify.message.dto.MessageResponse;
import com.chatify.message.entity.Message;
import com.chatify.message.repository.MessageRepository;
import com.chatify.realtime.dto.WsMessageEnvelope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Optional;

/**
 * Broadcasts message events onto the STOMP broker only after the producing
 * transaction commits — keeps rolled-back messages off the wire.
 */
@Component
public class WsMessageBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(WsMessageBroadcaster.class);
    private static final String TOPIC_PREFIX = "/topic/conversation.";

    private final SimpMessagingTemplate template;
    private final MessageRepository messageRepository;
    private final MessageService messageService;

    public WsMessageBroadcaster(SimpMessagingTemplate template,
                                MessageRepository messageRepository,
                                MessageService messageService) {
        this.template = template;
        this.messageRepository = messageRepository;
        this.messageService = messageService;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public void onMessageSent(MessageSentEvent event) {
        Optional<Message> loaded = messageRepository.findById(event.messageId());
        if (loaded.isEmpty()) {
            log.warn("Broadcast skipped: message {} not found (deleted before commit?)", event.messageId());
            return;
        }
        List<MessageResponse> enriched = messageService.enrich(List.of(loaded.get()));
        if (enriched.isEmpty()) return;
        MessageResponse payload = enriched.get(0);
        WsMessageEnvelope envelope = new WsMessageEnvelope(event.kind(), payload);
        template.convertAndSend(TOPIC_PREFIX + event.conversationId(), envelope);
    }
}
