package com.travelplan.booking.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class OutboxEventPublicationServiceTest {

    private final OutboxEventRepository repository = org.mockito.Mockito.mock(OutboxEventRepository.class);

    private final OutboxEventPublicationService service = new OutboxEventPublicationService(repository);

    @Test
    void returnsTrueWhenClaimedEventIsMarkedPublished() {
        UUID eventId = UUID.randomUUID();
        String workerId = "test-worker";
        given(repository.markPublishedIfClaimed(eq(eventId), eq(workerId), any(), any())).willReturn(1);

        boolean result = service.markPublished(eventId, workerId);

        assertThat(result).isTrue();
        verifyRepositoryCall(eventId, workerId);
    }

    @Test
    void returnsFalseWhenEventIsNoLongerClaimedByWorker() {
        UUID eventId = UUID.randomUUID();
        String workerId = "test-worker";
        given(repository.markPublishedIfClaimed(eq(eventId), eq(workerId), any(), any())).willReturn(0);

        boolean result = service.markPublished(eventId, workerId);

        assertThat(result).isFalse();
        verifyRepositoryCall(eventId, workerId);
    }

    private void verifyRepositoryCall(UUID eventId, String workerId) {
        ArgumentCaptor<Instant> publishedAtCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> updatedAtCaptor = ArgumentCaptor.forClass(Instant.class);

        verify(repository).markPublishedIfClaimed(eq(eventId), eq(workerId), publishedAtCaptor.capture(),
                updatedAtCaptor.capture());

        assertThat(publishedAtCaptor.getValue()).isNotNull();
        assertThat(updatedAtCaptor.getValue()).isEqualTo(publishedAtCaptor.getValue());
    }
}
