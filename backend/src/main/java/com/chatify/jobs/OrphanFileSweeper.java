package com.chatify.jobs;

import com.chatify.attachment.AttachmentProperties;
import com.chatify.attachment.repository.AttachmentRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Nightly walk of the attachment storage tree. Any file whose name is a UUID
 * that no longer has a matching {@code attachments} row is enqueued to the
 * {@code files.cleanup} RabbitMQ queue; the consumer performs the actual
 * unlink so the sweeper stays stateless and the deletion survives crashes.
 *
 * <p>Invocations are serialized by the schedule itself (a second tick cannot
 * start until the previous one returns), which is plenty given the expected
 * size of the storage tree for this workload.
 */
@Component
@EnableConfigurationProperties(OrphanSweeperProperties.class)
public class OrphanFileSweeper {

    private static final Logger log = LoggerFactory.getLogger(OrphanFileSweeper.class);
    private static final int DB_LOOKUP_CHUNK = 500;

    private final AttachmentRepository attachments;
    private final AttachmentProperties storage;
    private final FileCleanupPublisher publisher;
    private final OrphanSweeperProperties props;
    private final Counter scheduled;

    public OrphanFileSweeper(AttachmentRepository attachments,
                             AttachmentProperties storage,
                             FileCleanupPublisher publisher,
                             OrphanSweeperProperties props,
                             MeterRegistry meters) {
        this.attachments = attachments;
        this.storage = storage;
        this.publisher = publisher;
        this.props = props;
        this.scheduled = Counter.builder("chatify.files.cleanup.scheduled")
                .description("Orphan attachment files enqueued for deletion by the nightly sweeper")
                .register(meters);
    }

    @Scheduled(cron = "${app.orphan-sweeper.cron:0 0 3 * * *}")
    public void runNightly() {
        if (!props.enabled()) return;
        try {
            sweep();
        } catch (Exception ex) {
            log.warn("Orphan sweeper tick failed: {}", ex.getMessage(), ex);
        }
    }

    /**
     * Walks the storage root, collects {@link UUID}-named files, and enqueues a
     * cleanup event for every file whose id no longer exists in the database.
     * Returns the number of orphans discovered, for smoke tests.
     */
    public int sweep() throws IOException {
        Path root = storage.storagePath();
        if (root == null || !Files.exists(root)) return 0;
        List<FoundFile> found = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .forEach(p -> tryParse(p).ifPresent(id -> found.add(new FoundFile(id, p))));
        }
        if (found.isEmpty()) return 0;

        Set<UUID> unknown = collectUnknownIds(found);
        int orphans = 0;
        for (FoundFile file : found) {
            if (unknown.contains(file.id())) {
                publisher.enqueue(file.path().toString());
                scheduled.increment();
                orphans++;
            }
        }
        if (orphans > 0) log.info("Orphan sweeper enqueued {} file(s) for deletion", orphans);
        return orphans;
    }

    private Set<UUID> collectUnknownIds(List<FoundFile> found) {
        Set<UUID> all = new HashSet<>();
        for (FoundFile f : found) all.add(f.id());
        Set<UUID> unknown = new HashSet<>(all);
        List<UUID> batch = new ArrayList<>(DB_LOOKUP_CHUNK);
        for (UUID id : all) {
            batch.add(id);
            if (batch.size() == DB_LOOKUP_CHUNK) {
                attachments.findExistingIds(batch).forEach(unknown::remove);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            attachments.findExistingIds(batch).forEach(unknown::remove);
        }
        return unknown;
    }

    private static java.util.Optional<UUID> tryParse(Path path) {
        try {
            return java.util.Optional.of(UUID.fromString(path.getFileName().toString()));
        } catch (IllegalArgumentException ignored) {
            return java.util.Optional.empty();
        }
    }

    private record FoundFile(UUID id, Path path) {}
}
