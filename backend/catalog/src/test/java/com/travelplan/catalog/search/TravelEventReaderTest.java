package com.travelplan.catalog.search;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the raw JSON test in ElasticsearchIntegrationTest does not cover: the
 * parsed travel.deleted that reaches the index, and a broken body, which throws
 * (the listener retries it, then dead-letters it) and never touches the index.
 */
class TravelEventReaderTest {

    private final SearchIndex index = mock(SearchIndex.class);
    private final TravelEventReader reader = new TravelEventReader(JsonMapper.builder().build(), index);

    @Test
    void travelDeletedReachesTheIndexWithItsIds() {
        UUID eventId = UUID.randomUUID();
        UUID travelId = UUID.randomUUID();

        reader.deleted(bytes("""
                {"eventId":"%s","travelId":"%s","occurredAt":"2026-12-23T09:00:00Z"}
                """.formatted(eventId, travelId)));

        verify(index).deleted(new TravelDeletedEvent(eventId, travelId));
    }

    @Test
    void brokenTravelSavedThrowsAndNeverTouchesTheIndex() {
        assertThatThrownBy(() -> reader.saved(bytes("{\"eventId\":"))).isInstanceOf(JacksonException.class);
        verifyNoInteractions(index);
    }

    @Test
    void brokenTravelDeletedThrowsAndNeverTouchesTheIndex() {
        assertThatThrownBy(() -> reader.deleted(bytes("not json"))).isInstanceOf(JacksonException.class);
        verifyNoInteractions(index);
    }

    private static byte[] bytes(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }
}
