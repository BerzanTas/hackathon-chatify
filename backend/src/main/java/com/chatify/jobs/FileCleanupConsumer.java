package com.chatify.jobs;

import com.chatify.config.RabbitConfig;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

@Component
public class FileCleanupConsumer {

    private static final Logger log = LoggerFactory.getLogger(FileCleanupConsumer.class);

    private final Counter deletions;
    private final Counter failures;

    public FileCleanupConsumer(MeterRegistry meters) {
        this.deletions = Counter.builder("chatify.files.cleanup.deleted")
                .description("Orphan attachment blobs removed from the filesystem")
                .register(meters);
        this.failures = Counter.builder("chatify.files.cleanup.failed")
                .description("File cleanup attempts that raised an IOException")
                .register(meters);
    }

    @RabbitListener(queues = RabbitConfig.FILES_CLEANUP_QUEUE)
    public void onCleanup(FileCleanupEvent event) {
        if (event == null || event.storedPath() == null || event.storedPath().isBlank()) return;
        Path path = Path.of(event.storedPath());
        try {
            boolean existed = Files.deleteIfExists(path);
            if (existed) {
                deletions.increment();
                log.info("Cleaned orphan attachment file {}", path);
            }
        } catch (Exception ex) {
            failures.increment();
            log.warn("Failed to delete orphan file {}: {}", path, ex.getMessage());
            throw new RuntimeException(ex); // trigger DLQ after retries
        }
    }
}
