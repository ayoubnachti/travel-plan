package com.travelplan.booking.messaging.outbox;

import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OutboxEventPublicationService {

    private final OutboxEventRepository outboxEventRepository;

    public OutboxEventPublicationService(OutboxEventRepository outboxEventRepository) {
        this.outboxEventRepository = outboxEventRepository;
    }

    @Transactional
    public boolean markPublished(UUID eventId, String workerId) {
        Instant now = Instant.now();

        int updated = outboxEventRepository.markPublishedIfClaimed(eventId, workerId, now, now);

        return updated == 1;
    }
}
