package com.travelplan.booking.messaging.outbox;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxEventClaimRepository {

    List<UUID> claimPendingEventIds(String workerId, Instant now, Instant lockedUntil, int batchSize);
}
