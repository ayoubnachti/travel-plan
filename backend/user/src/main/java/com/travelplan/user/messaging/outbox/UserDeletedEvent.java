package com.travelplan.user.messaging.outbox;

import java.time.Instant;
import java.util.UUID;

/**
 * Body of {@code user.deleted} (contract with booking, docs/user-events.md).
 * Add fields only; never rename or remove one.
 */
public record UserDeletedEvent(UUID eventId, UUID userId, Instant occurredAt) {
}
