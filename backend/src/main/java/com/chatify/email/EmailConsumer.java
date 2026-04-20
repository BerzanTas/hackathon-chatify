package com.chatify.email;

import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import static com.chatify.config.RabbitConfig.EMAIL_QUEUE;

@Component
public class EmailConsumer {

    private static final Logger log = LoggerFactory.getLogger(EmailConsumer.class);

    private final JavaMailSender mailSender;
    private final String fromAddress;

    public EmailConsumer(JavaMailSender mailSender,
                         @Value("${app.mail.from}") String fromAddress) {
        this.mailSender = mailSender;
        this.fromAddress = fromAddress;
    }

    @RabbitListener(queues = EMAIL_QUEUE)
    public void handle(EmailEvent event) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(fromAddress);
            helper.setTo(event.to());
            helper.setSubject(event.subject());
            helper.setText(render(event));
            mailSender.send(message);
            log.info("Email sent to={} template={}", event.to(), event.template());
        } catch (Exception ex) {
            log.error("Failed to send email to={} template={}", event.to(), event.template(), ex);
            throw new RuntimeException(ex);
        }
    }

    private String render(EmailEvent event) {
        return switch (event.template()) {
            case "password-reset" -> """
                    Hi %s,

                    We received a request to reset your Chatify password.
                    Use the link below within %s minutes to set a new password:

                    %s

                    If you did not request this, you can ignore this email.

                    — The Chatify team
                    """.formatted(
                    event.variables().getOrDefault("username", ""),
                    event.variables().getOrDefault("ttlMinutes", "60"),
                    event.variables().getOrDefault("link", "")
            );
            default -> "Unknown template: " + event.template();
        };
    }
}
