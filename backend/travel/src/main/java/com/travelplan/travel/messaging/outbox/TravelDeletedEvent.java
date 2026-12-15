package com.travelplan.travel.messaging.outbox;

import java.time.Instant;
import java.util.UUID;

public record TravelDeletedEvent(UUID eventId, UUID travelId, UUID managerId, Instant occurredAt) {
}
