package com.travelplan.booking.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;

class FeedbackControllerTest {

    private static final UUID USER = UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11");
    private static final UUID TRAVEL = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID MANAGER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private JdbcTemplate jdbc;
    private FeedbackController controller;

    @BeforeEach
    void setUp() {
        jdbc = org.mockito.Mockito.mock(JdbcTemplate.class);
        controller = new FeedbackController(jdbc);
    }

    @Test
    void createsFeedbackForCompletedConfirmedTripAtLowerRatingWithNoComment() {
        given(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).willReturn(true, false);
        var response = controller.create(jwt("TRAVELER"), new FeedbackController.CreateFeedback(TRAVEL, 1, null));

        assertThat(response.travelId()).isEqualTo(TRAVEL);
        assertThat(response.userId()).isEqualTo(USER);
        assertThat(response.rating()).isEqualTo(1);
        assertThat(response.comment()).isNull();
        assertThat(response.createdAt()).isBeforeOrEqualTo(Instant.now());
        verify(jdbc).update(anyString(), any(), eq(TRAVEL), eq(USER), eq(1), eq(null), any());
    }

    @Test
    void acceptsUpperRatingAndComment() {
        given(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).willReturn(true, false);
        var response = controller.create(jwt("ADMIN"), new FeedbackController.CreateFeedback(TRAVEL, 5, "Great trip"));

        assertThat(response.rating()).isEqualTo(5);
        assertThat(response.comment()).isEqualTo("Great trip");
    }

    @Test
    void refusesFeedbackBeforeAConfirmedTripHasEnded() {
        given(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).willReturn(false);

        assertThatThrownBy(
                () -> controller.create(jwt("TRAVELER"), new FeedbackController.CreateFeedback(TRAVEL, 4, null)))
                .isInstanceOf(com.travelplan.booking.booking.BookingConflictException.class)
                .hasMessageContaining("after a confirmed trip has ended");
    }

    @Test
    void refusesDuplicateRating() {
        given(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).willReturn(true, true);

        assertThatThrownBy(
                () -> controller.create(jwt("TRAVELER"), new FeedbackController.CreateFeedback(TRAVEL, 4, null)))
                .isInstanceOf(com.travelplan.booking.booking.BookingConflictException.class)
                .hasMessageContaining("already rated");
    }

    @Test
    void listsFeedbackByTravelUsingOnlyTheTravelFilterAndPagination() {
        given(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).willReturn(21L);
        given(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class), any(Object[].class)))
                .willReturn(List.of());

        var result = controller.list(jwt("TRAVELER"), TRAVEL, null, 1, 10);

        assertThat(result.totalElements()).isEqualTo(21);
        assertThat(result.totalPages()).isEqualTo(3);
        assertThat(result.page()).isEqualTo(1);
        verify(jdbc).queryForObject(eq("select count(*) from feedback f where f.travel_id=?"), eq(Long.class),
                eq(TRAVEL));
    }

    @Test
    void listsFeedbackByManager() {
        given(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).willReturn(0L);
        given(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class), any(Object[].class)))
                .willReturn(List.of());

        var result = controller.list(jwt("TRAVEL_MANAGER"), null, MANAGER, 0, 20);

        assertThat(result.totalPages()).isZero();
        verify(jdbc).queryForObject(eq(
                "select count(*) from feedback f join travel_copies c on c.travel_id=f.travel_id where c.manager_id=?"),
                eq(Long.class), eq(MANAGER));
    }

    @Test
    void onlyAdminCanListUnfilteredFeedback() {
        assertThatThrownBy(() -> controller.list(jwt("TRAVELER"), null, null, 0, 20))
                .isInstanceOf(com.travelplan.booking.booking.BookingForbiddenException.class);

        given(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).willReturn(1L);
        given(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class), any(Object[].class)))
                .willReturn(List.of());
        assertThat(controller.list(jwt("ADMIN"), null, null, 0, 20).totalElements()).isEqualTo(1);
    }

    @Test
    void rejectsInvalidPaginationAndConflictingFilters() {
        assertThatThrownBy(() -> controller.list(jwt("ADMIN"), TRAVEL, null, -1, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.list(jwt("ADMIN"), TRAVEL, MANAGER, 0, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.list(jwt("ADMIN"), null, null, 0, 101))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Jwt jwt(String role) {
        return Jwt.withTokenValue("test-token").header("alg", "none").subject(USER.toString()).claim("role", role)
                .build();
    }
}
