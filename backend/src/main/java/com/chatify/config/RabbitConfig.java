package com.chatify.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String EMAIL_EXCHANGE = "chatify.email";
    public static final String EMAIL_QUEUE = "email.outbound";
    public static final String EMAIL_DLQ = "email.outbound.dlq";
    public static final String EMAIL_ROUTING_KEY = "email.send";

    public static final String FILES_EXCHANGE = "chatify.files";
    public static final String FILES_CLEANUP_QUEUE = "files.cleanup";
    public static final String FILES_CLEANUP_DLQ = "files.cleanup.dlq";
    public static final String FILES_CLEANUP_ROUTING_KEY = "files.delete";
    public static final String FILES_DEAD_ROUTING_KEY = "files.dead";

    @Bean
    public DirectExchange emailExchange() {
        return new DirectExchange(EMAIL_EXCHANGE, true, false);
    }

    @Bean
    public Queue emailQueue() {
        return QueueBuilder.durable(EMAIL_QUEUE)
                .withArgument("x-dead-letter-exchange", EMAIL_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", "email.dead")
                .build();
    }

    @Bean
    public Queue emailDeadLetterQueue() {
        return QueueBuilder.durable(EMAIL_DLQ).build();
    }

    @Bean
    public Binding emailBinding(Queue emailQueue, DirectExchange emailExchange) {
        return BindingBuilder.bind(emailQueue).to(emailExchange).with(EMAIL_ROUTING_KEY);
    }

    @Bean
    public Binding emailDeadLetterBinding(Queue emailDeadLetterQueue, DirectExchange emailExchange) {
        return BindingBuilder.bind(emailDeadLetterQueue).to(emailExchange).with("email.dead");
    }

    @Bean
    public DirectExchange filesExchange() {
        return new DirectExchange(FILES_EXCHANGE, true, false);
    }

    @Bean
    public Queue filesCleanupQueue() {
        return QueueBuilder.durable(FILES_CLEANUP_QUEUE)
                .withArgument("x-dead-letter-exchange", FILES_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", FILES_DEAD_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue filesCleanupDeadLetterQueue() {
        return QueueBuilder.durable(FILES_CLEANUP_DLQ).build();
    }

    @Bean
    public Binding filesCleanupBinding(Queue filesCleanupQueue, DirectExchange filesExchange) {
        return BindingBuilder.bind(filesCleanupQueue).to(filesExchange).with(FILES_CLEANUP_ROUTING_KEY);
    }

    @Bean
    public Binding filesCleanupDeadLetterBinding(Queue filesCleanupDeadLetterQueue, DirectExchange filesExchange) {
        return BindingBuilder.bind(filesCleanupDeadLetterQueue).to(filesExchange).with(FILES_DEAD_ROUTING_KEY);
    }

    @Bean
    public MessageConverter messageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory cf, MessageConverter converter) {
        RabbitTemplate template = new RabbitTemplate(cf);
        template.setMessageConverter(converter);
        return template;
    }
}
