package com.travelplan.booking.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;

class ReportsStatsControllerTest {

    private static final UUID USER = UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11");
    private static final UUID OTHER_USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID MANAGER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private JdbcTemplate jdbc;
    private ReportsStatsController controller;

    @BeforeEach
    void setUp() {
        jdbc = org.mockito.Mockito.mock(JdbcTemplate.class);
        controller = new ReportsStatsController(jdbc);
    }

    @Test
    void createsReportForEverySupportedTargetType() {
        given(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).willReturn(false);

        for (ReportsStatsController.TargetType type : ReportsStatsController.TargetType.values()) {
            var report = controller.report(jwt("TRAVELER"),
                    new ReportsStatsController.CreateReport(type, OTHER_USER, "Please review this."));
            assertThat(report.reporterId()).isEqualTo(USER);
            assertThat(report.targetType()).isEqualTo(type);
            assertThat(report.targetId()).isEqualTo(OTHER_USER);
            assertThat(report.reason()).isEqualTo("Please review this.");
        }
        org.mockito.Mockito.verify(jdbc, org.mockito.Mockito.times(3)).update(anyString(), any(), eq(USER), any(),
                eq(OTHER_USER), eq("Please review this."), any());
    }

    @Test
    void refusesSelfAndDuplicateReports() {
        Jwt traveler = jwt("TRAVELER");
        ReportsStatsController.CreateReport selfReport = new ReportsStatsController.CreateReport(
                ReportsStatsController.TargetType.TRAVELER, USER, "Reason");
        assertThatThrownBy(() -> controller.report(traveler, selfReport)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cannot report yourself");

        given(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).willReturn(true);
        ReportsStatsController.CreateReport duplicateReport = new ReportsStatsController.CreateReport(
                ReportsStatsController.TargetType.MANAGER, MANAGER, "Reason");
        assertThatThrownBy(() -> controller.report(traveler, duplicateReport))
                .isInstanceOf(com.travelplan.booking.booking.BookingConflictException.class)
                .hasMessageContaining("already reported");
    }

    @Test
    void listsReportsNewestPageWithCorrectMetadata() {
        given(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).willReturn(22L);
        given(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class), eq(10), eq(10)))
                .willReturn(List.of());

        var result = controller.reports(1, 10);

        assertThat(result.page()).isEqualTo(1);
        assertThat(result.size()).isEqualTo(10);
        assertThat(result.totalElements()).isEqualTo(22);
        assertThat(result.totalPages()).isEqualTo(3);
    }

    @Test
    void rejectsInvalidReportPaginationIncludingOverflowingOffset() {
        assertThatThrownBy(() -> controller.reports(-1, 20)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.reports(0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.reports(Integer.MAX_VALUE, 100))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void returnsManagerStatisticsIncludingEmptyAndRatedResults() {
        given(jdbc.queryForObject(anyString(), eq(Long.class), eq(MANAGER))).willReturn(4L, 7L, 2L);
        given(jdbc.queryForMap(anyString(), eq(MANAGER))).willReturn(Map.of("average", 4.5, "amount", 2L));

        var stats = controller.manager(MANAGER);

        assertThat(stats.travelCount()).isEqualTo(4);
        assertThat(stats.travelerCount()).isEqualTo(7);
        assertThat(stats.averageRating()).isEqualTo(4.5);
        assertThat(stats.ratingCount()).isEqualTo(2);
        assertThat(stats.reportCount()).isEqualTo(2);
    }

    @Test
    void managerStatisticsRejectUnexpectedNullableDatabaseValues() {
        given(jdbc.queryForObject(anyString(), eq(Long.class), eq(MANAGER))).willReturn(null);

        assertThatThrownBy(() -> controller.manager(MANAGER)).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("non-null database result");

        given(jdbc.queryForObject(anyString(), eq(Long.class), eq(MANAGER))).willReturn(0L);
        given(jdbc.queryForMap(anyString(), eq(MANAGER))).willReturn(Map.of("average", 0, "amount", 0));
        assertThat(controller.manager(MANAGER).averageRating()).isZero();
    }

    @Test
    void travelerCanReadTheirOwnProfileAndAdminCanReadAnyProfile() {
        given(jdbc.queryForObject(anyString(), eq(Long.class), eq(USER))).willReturn(2L);
        var own = controller.traveler(jwt("TRAVELER"), USER);
        assertThat(own.cancellations()).isEqualTo(2);
        assertThat(own.preferredPaymentMethod()).isNull();

        given(jdbc.queryForObject(anyString(), eq(Long.class), eq(OTHER_USER))).willReturn(0L);
        var admin = controller.traveler(jwt("ADMIN"), OTHER_USER);
        assertThat(admin.cancellations()).isZero();
    }

    @Test
    void managerCanReadTravelerWhoBookedTheirTravel() {
        given(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(OTHER_USER), eq(MANAGER))).willReturn(true);
        given(jdbc.queryForObject(anyString(), eq(Long.class), eq(OTHER_USER))).willReturn(1L);

        var profile = controller.traveler(jwt("TRAVEL_MANAGER", MANAGER), OTHER_USER);

        assertThat(profile.cancellations()).isEqualTo(1);
    }

    @Test
    void deniesUnrelatedManagerAndOtherTraveler() {
        Jwt manager = jwt("TRAVEL_MANAGER", MANAGER);
        Jwt traveler = jwt("TRAVELER");
        given(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(OTHER_USER), eq(MANAGER))).willReturn(false);
        assertThatThrownBy(() -> controller.traveler(manager, OTHER_USER))
                .isInstanceOf(com.travelplan.booking.booking.BookingForbiddenException.class);
        assertThatThrownBy(() -> controller.traveler(traveler, OTHER_USER))
                .isInstanceOf(com.travelplan.booking.booking.BookingForbiddenException.class);
    }

    private static Jwt jwt(String role) {
        return jwt(role, USER);
    }

    private static Jwt jwt(String role, UUID id) {
        return Jwt.withTokenValue("test-token").header("alg", "none").subject(id.toString()).claim("role", role)
                .build();
    }
}
