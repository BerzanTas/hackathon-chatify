package com.chatify.presence;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.presence.dto.PresenceEvent;
import com.chatify.user.User;
import com.chatify.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * Snapshot of current presence state for a set of users. The WebSocket topic
 * only emits on state changes, so observers subscribing after a user is
 * already ONLINE would otherwise be stuck on the frontend's OFFLINE default
 * until the next transition. This endpoint lets the client seed its store
 * with the authoritative current state on mount.
 */
@RestController
@RequestMapping("/presence")
public class PresenceController {

    private static final Logger log = LoggerFactory.getLogger(PresenceController.class);

    private final PresenceAggregator aggregator;
    private final PresenceObservers observers;
    private final UserRepository userRepository;

    public PresenceController(PresenceAggregator aggregator,
                              PresenceObservers observers,
                              UserRepository userRepository) {
        this.aggregator = aggregator;
        this.observers = observers;
        this.userRepository = userRepository;
    }

    @GetMapping
    public ResponseEntity<List<PresenceEvent>> snapshot(@AuthenticationPrincipal AppUserPrincipal me,
                                                        @RequestParam("userIds") List<UUID> userIds) {
        if (me == null) throw AppException.unauthorized("UNAUTHORIZED", "Authentication required");
        if (userIds == null || userIds.isEmpty()) return ResponseEntity.ok(List.of());

        List<PresenceEvent> out = new ArrayList<>(userIds.size());
        Instant now = Instant.now();
        for (UUID subjectId : new LinkedHashSet<>(userIds)) {
            boolean canObserve = observers.isObserverOf(me.id(), subjectId);
            if (!canObserve) {
                log.info("Presence snapshot denied observer={} subject={} (no shared conv / friendship)", me.id(), subjectId);
                continue;
            }
            User user = userRepository.findById(subjectId).orElse(null);
            if (user == null || user.getDeletedAt() != null) {
                log.info("Presence snapshot skipped observer={} subject={} (user absent or deleted)", me.id(), subjectId);
                continue;
            }
            PresenceState state = aggregator.deriveState(subjectId);
            log.info("Presence snapshot observer={} subject={} → {}", me.id(), subjectId, state);
            out.add(new PresenceEvent(subjectId, user.getUsername(), state, now));
        }
        return ResponseEntity.ok(out);
    }
}
