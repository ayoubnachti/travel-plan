package com.travelplan.travel.messaging.outbox;

import java.time.Instant;
import java.util.UUID;

/**
 * Body of {@code travel.deleted} (contract with booking,
 * docs/travel-events.md). Add fields only; never rename or remove one.
 */
public record TravelDeletedEvent(UUID eventId, UUID travelId, Instant occurredAt) {
}
