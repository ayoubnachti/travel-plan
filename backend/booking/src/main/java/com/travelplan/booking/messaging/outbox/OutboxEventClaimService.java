package com.travelplan.booking.messaging.outbox;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OutboxEventClaimService {

    private static final int BATCH_SIZE = 20;
    private static final long CLAIM_DURATION_SECONDS = 60;

    private final OutboxEventRepository outboxEventRepository;
    private final String workerId = UUID.randomUUID().toString();

    public OutboxEventClaimService(OutboxEventRepository outboxEventRepository) {
        this.outboxEventRepository = outboxEventRepository;
    }

    @Transactional
    public List<UUID> claimPendingEvents() {
        Instant now = Instant.now();
        Instant lockedUntil = now.plus(CLAIM_DURATION_SECONDS, ChronoUnit.SECONDS);

        return outboxEventRepository.claimPendingEventIds(workerId, now, lockedUntil, BATCH_SIZE);
    }

    public String getWorkerId() {
        return workerId;
    }
}
