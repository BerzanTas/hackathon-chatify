package com.chatify.jobs;

import com.chatify.config.RabbitConfig;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

@Component
public class FileCleanupPublisher {

    private final RabbitTemplate rabbit;

    public FileCleanupPublisher(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    public void enqueue(String storedPath) {
        rabbit.convertAndSend(
                RabbitConfig.FILES_EXCHANGE,
                RabbitConfig.FILES_CLEANUP_ROUTING_KEY,
                new FileCleanupEvent(storedPath));
    }
}
