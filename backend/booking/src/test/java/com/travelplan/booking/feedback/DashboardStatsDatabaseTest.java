package com.travelplan.booking.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.booking.client.UserApi;
import com.travelplan.booking.feedback.DashboardModels.AdminDashboard;
import com.travelplan.booking.feedback.DashboardModels.ManagerDashboard;
import com.travelplan.booking.feedback.DashboardModels.ManagerRank;
import com.travelplan.booking.feedback.DashboardModels.ManagerTravel;
import com.travelplan.booking.feedback.DashboardModels.MonthIncome;
import com.travelplan.booking.feedback.DashboardModels.RecentTravel;
import com.travelplan.booking.feedback.DashboardModels.TopTravel;
import com.travelplan.booking.security.TestSecurity;
import java.math.BigDecimal;
import java.security.interfaces.RSAPublicKey;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Both dashboards (TP-108) on a real PostgreSQL, with known numbers. Today is
 * 2027-02-15 (UTC), so the 12 months are 2026-03 to 2027-02 and cross a year.
 */
@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "travelplan.outbox.relay.enabled=false", "spring.rabbitmq.listener.simple.auto-startup=false"})
@Testcontainers
@AutoConfigureMockMvc
class DashboardStatsDatabaseTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    static final Instant NOW = Instant.parse("2027-02-15T12:00:00Z");

    /** The subject of TestSecurity's tokens. */
    static final UUID M1 = UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11");
    static final UUID M2 = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    /** Only a deleted travel: not a manager on the admin dashboard. */
    static final UUID M3 = UUID.fromString("00000000-0000-0000-0000-0000000000b3");
    /** No travel at all. */
    static final UUID M4 = UUID.fromString("00000000-0000-0000-0000-0000000000b4");

    static final UUID T1 = travelId(1);
    static final UUID T2 = travelId(2);
    static final UUID T3 = travelId(3);
    static final UUID T4 = travelId(4);
    static final UUID T5 = travelId(5);
    static final UUID T6 = travelId(6);
    static final UUID T7 = travelId(7);

    static final UUID U1 = userId(1);
    static final UUID U2 = userId(2);
    static final UUID U3 = userId(3);
    static final UUID U4 = userId(4);
    static final UUID U5 = userId(5);

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    DashboardStatsService dashboards;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MockMvc mvc;
    @MockitoBean
    UserApi users;
    @MockitoBean
    JwtDecoder jwtDecoder;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE outbox_events, feedback, reports, bookings, travel_copies, travel_seats CASCADE");
        NimbusJwtDecoder testDecoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) TestSecurity.keys().getPublic())
                .build();
        given(jwtDecoder.decode(anyString())).willAnswer(call -> testDecoder.decode(call.getArgument(0)));
    }

    /**
     * M1: T1 (2026-12-20 to 2027-01-05, ended), T2 (starts 2027-03-10). M2: T3
     * (ended 2026-05-10), T4 (ended 2026-01-10, before the 12 months), T7 (only a
     * pending booking), T5 (deleted). M3: T6 (deleted).
     */
    void knownData() {
        travel(T1, M1, "2026-12-20", "2027-01-05", false);
        travel(T2, M1, "2027-03-10", "2027-03-20", false);
        travel(T3, M2, "2026-05-01", "2026-05-10", false);
        travel(T4, M2, "2026-01-01", "2026-01-10", false);
        travel(T5, M2, "2026-11-01", "2026-11-05", true);
        travel(T6, M3, "2026-11-01", "2026-11-05", true);
        travel(T7, M2, "2026-10-01", "2026-10-05", false);

        // Year change in UTC: 23:30 on Dec 31 is December, 00:30 on Jan 1 is January.
        booking(T1, U1, "CONFIRMED", "100.00", "2026-12-31T23:30:00Z");
        booking(T1, U2, "CONFIRMED", "50.00", "2027-01-01T00:30:00Z");
        booking(T1, U3, "PENDING", "0.00", "2027-01-02T10:00:00Z");
        booking(T1, U4, "CANCELLED", "80.00", "2027-01-10T10:00:00Z");
        booking(T2, U1, "CONFIRMED", "200.00", "2027-02-01T10:00:00Z");
        booking(T3, U2, "CONFIRMED", "300.00", "2026-04-15T10:00:00Z");
        // Older than the 12 months: no income, but still a traveler.
        booking(T3, U5, "CONFIRMED", "120.00", "2026-02-28T23:59:59Z");
        booking(T4, U3, "CONFIRMED", "40.00", "2025-12-01T10:00:00Z");
        booking(T5, U1, "CONFIRMED", "999.00", "2027-01-15T10:00:00Z");
        booking(T6, U1, "CONFIRMED", "500.00", "2027-01-20T10:00:00Z");
        booking(T7, U4, "PENDING", "0.00", "2026-09-20T10:00:00Z");

        rating(T1, U1, 5);
        rating(T1, U2, 4);
        rating(T3, U2, 3);
        rating(T5, U1, 1);

        report(U1, "MANAGER", M2);
        report(U2, "MANAGER", M2);
        report(U3, "MANAGER", M1);
        report(U4, "TRAVELER", M1);
        report(U5, "TRAVEL", T1);
    }

    @Test
    void managerDashboardHasKnownNumbers() {
        knownData();

        ManagerDashboard m1 = dashboards.manager(M1);

        assertThat(m1.totalIncome()).isEqualByComparingTo("350.00");
        assertThat(m1.monthlyIncome())
                .isEqualTo(months(Map.of("2026-12", "100.00", "2027-01", "50.00", "2027-02", "200.00")));
        assertThat(m1.travelCount()).isEqualTo(2);
        assertThat(m1.travelerCount()).isEqualTo(2);
        assertThat(m1.travels()).containsExactly(
                new ManagerTravel(T2, title(T2), LocalDate.parse("2027-03-10"), LocalDate.parse("2027-03-20"),
                        new BigDecimal("200.00"), null, 0),
                new ManagerTravel(T1, title(T1), LocalDate.parse("2026-12-20"), LocalDate.parse("2027-01-05"),
                        new BigDecimal("150.00"), 4.5, 2));

        ManagerDashboard m2 = dashboards.manager(M2);
        assertThat(m2.totalIncome()).isEqualByComparingTo("300.00");
        assertThat(m2.monthlyIncome()).isEqualTo(months(Map.of("2026-04", "300.00")));
        assertThat(m2.travelCount()).isEqualTo(3);
        assertThat(m2.travelerCount()).isEqualTo(3);
        assertThat(m2.travels()).extracting(ManagerTravel::travelId).containsExactly(T7, T3, T4);
        assertThat(m2.travels()).extracting(ManagerTravel::income).containsExactly(new BigDecimal("0.00"),
                new BigDecimal("300.00"), new BigDecimal("0.00"));
        assertThat(m2.travels()).extracting(ManagerTravel::averageRating).containsExactly(null, 3.0, null);
    }

    @Test
    void managerWithoutTravelsGetsZeros() {
        knownData();

        ManagerDashboard m4 = dashboards.manager(M4);

        assertThat(m4.totalIncome()).isEqualByComparingTo("0");
        assertThat(m4.monthlyIncome()).isEqualTo(months(Map.of()));
        assertThat(m4.travelCount()).isZero();
        assertThat(m4.travelerCount()).isZero();
        assertThat(m4.travels()).isEmpty();
    }

    @Test
    void adminDashboardHasKnownNumbers() {
        knownData();

        AdminDashboard admin = dashboards.admin();

        assertThat(admin.monthlyIncome()).isEqualTo(
                months(Map.of("2026-04", "300.00", "2026-12", "100.00", "2027-01", "50.00", "2027-02", "200.00")));
        assertThat(admin.travelCount()).isEqualTo(5);
        // M1: 50 x 0.9 + 30 x 1 + 20 x 1 - 10 = 85. M2: 50 x 0.6 + 30 x 300/350 + 20 x
        // 1 - 20 = 55.7.
        assertThat(admin.managers()).containsExactly(
                new ManagerRank(M1, 85.0, new BigDecimal("350.00"), 1, 4.5, 2, 1, 2),
                new ManagerRank(M2, 55.7, new BigDecimal("300.00"), 1, 3.0, 1, 2, 3));
        assertThat(admin.topTravels()).containsExactly(
                new TopTravel(T3, title(T3), M2, new BigDecimal("300.00"), 3.0, 1),
                new TopTravel(T2, title(T2), M1, new BigDecimal("200.00"), null, 0),
                new TopTravel(T1, title(T1), M1, new BigDecimal("150.00"), 4.5, 2));
        assertThat(admin.recentTravels()).extracting(RecentTravel::travelId).containsExactly(T2, T1, T7, T3, T4);
        assertThat(admin.recentTravels().get(0)).isEqualTo(
                new RecentTravel(T2, title(T2), M1, LocalDate.parse("2027-03-10"), LocalDate.parse("2027-03-20")));
    }

    @Test
    void adminDashboardKeepsTheTopFiveAndTenLatest() {
        for (int n = 1; n <= 12; n++) {
            UUID id = travelId(100 + n);
            travel(id, M1, LocalDate.parse("2026-06-01").plusDays(n).toString(),
                    LocalDate.parse("2026-06-10").plusDays(n).toString(), false);
            booking(id, U1, "CONFIRMED", n + ".00", "2026-06-01T10:00:00Z");
        }

        AdminDashboard admin = dashboards.admin();

        assertThat(admin.topTravels()).extracting(TopTravel::travelId).containsExactly(travelId(112), travelId(111),
                travelId(110), travelId(109), travelId(108));
        assertThat(admin.recentTravels()).hasSize(10).first().extracting(RecentTravel::travelId)
                .isEqualTo(travelId(112));
        assertThat(admin.managers()).singleElement().satisfies(m -> {
            assertThat(m.completedTrips()).isEqualTo(12);
            assertThat(m.income()).isEqualByComparingTo("78.00");
        });
    }

    @Test
    void emptyDatabaseGivesTwelveZeroMonthsAndNoManagers() {
        AdminDashboard admin = dashboards.admin();

        assertThat(admin.monthlyIncome()).isEqualTo(months(Map.of()));
        assertThat(admin.travelCount()).isZero();
        assertThat(admin.managers()).isEmpty();
        assertThat(admin.topTravels()).isEmpty();
        assertThat(admin.recentTravels()).isEmpty();
    }

    @Test
    void routesAnswerJsonWithTheSameNumbers() throws Exception {
        knownData();

        mvc.perform(
                get("/api/stats/managers/me").header("Authorization", "Bearer " + TestSecurity.token("TRAVEL_MANAGER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalIncome").value(350.0))
                .andExpect(jsonPath("$.monthlyIncome.length()").value(12))
                .andExpect(jsonPath("$.monthlyIncome[0].month").value("2026-03"))
                .andExpect(jsonPath("$.monthlyIncome[11].month").value("2027-02"))
                .andExpect(jsonPath("$.travels[0].startDate").value("2027-03-10"))
                .andExpect(jsonPath("$.travels[0].averageRating").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(get("/api/stats/admin").header("Authorization", "Bearer " + TestSecurity.token("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.managers[0].managerId").value(M1.toString()))
                .andExpect(jsonPath("$.managers[0].score").value(85.0))
                .andExpect(jsonPath("$.managers[1].score").value(55.7)).andExpect(jsonPath("$.travelCount").value(5));
    }

    /** 2026-03 to 2027-02 with the given incomes, 0.00 elsewhere. */
    private static List<MonthIncome> months(Map<String, String> incomes) {
        List<MonthIncome> months = new ArrayList<>();
        for (int n = 0; n < 12; n++) {
            String month = java.time.YearMonth.of(2026, 3).plusMonths(n).toString();
            months.add(new MonthIncome(month, new BigDecimal(incomes.getOrDefault(month, "0.00"))));
        }
        return months;
    }

    private void travel(UUID id, UUID manager, String start, String end, boolean deleted) {
        jdbc.update(
                """
                        insert into travel_copies(travel_id,version,title,start_date,end_date,price,capacity,manager_id,deleted_at)
                        values(?,1,?,?,?,0,10,?,?)
                        """,
                id, title(id), LocalDate.parse(start), LocalDate.parse(end), manager,
                deleted ? Timestamp.from(NOW) : null);
        jdbc.update("insert into travel_seats(travel_id,booked) values(?,0)", id);
    }

    private void booking(UUID travel, UUID user, String status, String amount, String createdAt) {
        Instant created = Instant.parse(createdAt);
        jdbc.update("""
                insert into bookings(id,travel_id,user_id,created_at,status,amount_paid,cancelled_at)
                values(?,?,?,?,?,?,?)
                """, UUID.randomUUID(), travel, user, Timestamp.from(created), status, new BigDecimal(amount),
                "CANCELLED".equals(status) ? Timestamp.from(created.plusSeconds(60)) : null);
    }

    private void rating(UUID travel, UUID user, int stars) {
        jdbc.update("insert into feedback(id,travel_id,user_id,rating,created_at) values(?,?,?,?,?)", UUID.randomUUID(),
                travel, user, stars, Timestamp.from(NOW));
    }

    private void report(UUID reporter, String type, UUID target) {
        jdbc.update("insert into reports(id,reporter_id,target_type,target_id,reason,created_at) values(?,?,?,?,?,?)",
                UUID.randomUUID(), reporter, type, target, "Reason", Timestamp.from(NOW));
    }

    private static String title(UUID travel) {
        return "Travel " + travel.toString().substring(32);
    }

    private static UUID travelId(int n) {
        return UUID.fromString(String.format("00000000-0000-0000-0000-%012d", n));
    }

    private static UUID userId(int n) {
        return UUID.fromString(String.format("00000000-0000-0000-0001-%012d", n));
    }
}
