package com.travelplan.booking.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import com.travelplan.booking.booking.BookingBadRequestException;
import com.travelplan.booking.booking.BookingConflictException;
import com.travelplan.booking.booking.BookingForbiddenException;
import com.travelplan.booking.booking.Caller;
import com.travelplan.booking.client.RemoteNotFoundException;
import com.travelplan.booking.client.UserApi;
import com.travelplan.booking.client.UserApi.UserName;
import com.travelplan.booking.security.TestSecurity;
import com.travelplan.booking.messaging.outbox.BookingEventRepublisher;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import java.security.interfaces.RSAPublicKey;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "travelplan.outbox.relay.enabled=false", "spring.rabbitmq.listener.simple.auto-startup=false"})
@Testcontainers
@AutoConfigureMockMvc
class FeedbackReportsDatabaseTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    @Autowired
    FeedbackService feedback;
    @Autowired
    ReportsStatsService reports;
    @Autowired
    FeedbackDataRetentionService retention;
    @Autowired
    BookingEventRepublisher republisher;
    @Autowired
    PlatformTransactionManager transactionManager;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MockMvc mvc;
    @MockitoBean
    UserApi users;
    @MockitoBean
    JwtDecoder jwtDecoder;

    @BeforeEach
    void names() {
        jdbc.execute("TRUNCATE outbox_events, feedback, reports, bookings, travel_copies, travel_seats CASCADE");
        NimbusJwtDecoder testDecoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) TestSecurity.keys().getPublic())
                .build();
        given(jwtDecoder.decode(anyString())).willAnswer(call -> testDecoder.decode(call.getArgument(0)));
        given(users.names(anyList())).willAnswer(call -> {
            List<UUID> ids = call.getArgument(0);
            return ids.stream()
                    .map(id -> new UserName(id, "Person " + id, id.equals(MANAGER) ? "TRAVEL_MANAGER" : "TRAVELER"))
                    .toList();
        });
    }

    private static final UUID MANAGER = UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11");

    @Test
    void createsListsAndRejectsDuplicateRatingsAndReports() {
        UUID travel = travel(MANAGER, LocalDate.now().minusDays(14));
        UUID traveler = UUID.randomUUID();
        booking(travel, traveler, "CONFIRMED");

        var rating = feedback.create(traveler, new FeedbackModels.CreateFeedback(travel, 5, "Great"));
        assertThat(jdbc.queryForList("select event_type from outbox_events", String.class))
                .containsExactly("feedback.saved");
        String feedbackPayload = jdbc.queryForObject("select payload::text from outbox_events", String.class);
        assertThat(feedbackPayload).contains("\"eventId\"", "\"feedbackId\"", "\"travelId\"", "userId\"",
                "\"rating\": 5", "\"occurredAt\"");
        var ratingPage = feedback.list("ADMIN", travel, null, 0, 20);
        assertThat(ratingPage.content()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(rating.id());
            assertThat(row.travelTitle()).isEqualTo("Travel " + travel);
            assertThat(row.userName()).isEqualTo("Person " + traveler);
        });
        var duplicateRating = new FeedbackModels.CreateFeedback(travel, 4, "Again");
        assertThatThrownBy(() -> feedback.create(traveler, duplicateRating))
                .isInstanceOf(BookingConflictException.class);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Integer.class)).isEqualTo(1);

        var report = reports.report(traveler,
                new FeedbackModels.CreateReport(FeedbackModels.TargetType.MANAGER, MANAGER, "Bad service"));
        assertThat(reports.reports(0, 20).content()).filteredOn(row -> row.id().equals(report.id())).singleElement()
                .satisfies(row -> {
                    assertThat(row.id()).isEqualTo(report.id());
                    assertThat(row.reporterName()).isEqualTo("Person " + traveler);
                    assertThat(row.targetName()).isEqualTo("Person " + MANAGER);
                });
        var duplicateReport = new FeedbackModels.CreateReport(FeedbackModels.TargetType.MANAGER, MANAGER, "Again");
        assertThatThrownBy(() -> reports.report(traveler, duplicateReport))
                .isInstanceOf(BookingConflictException.class);
    }

    @Test
    void feedbackAndOutboxRollBackTogetherAndRepublishRequeuesCurrentData() {
        UUID travel = travel(MANAGER, LocalDate.now().minusDays(10));
        UUID traveler = UUID.randomUUID();
        booking(travel, traveler, "CONFIRMED");
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            feedback.create(traveler, new FeedbackModels.CreateFeedback(travel, 4, "rolled back"));
            throw new IllegalStateException("rollback transaction");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select count(*) from feedback", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Integer.class)).isZero();

        var saved = feedback.create(traveler, new FeedbackModels.CreateFeedback(travel, 4, "keep"));
        UUID cancelledBooking = UUID.randomUUID();
        UUID cancellationEvent = UUID.randomUUID();
        String body = "{\"eventId\":\"" + cancellationEvent + "\",\"occurredAt\":\"2026-12-29T10:00:00Z\","
                + "\"bookingId\":\"" + cancelledBooking + "\",\"travelId\":\"" + travel + "\",\"userId\":\"" + traveler
                + "\"}";
        jdbc.update(
                "insert into outbox_events(id,aggregate_id,event_type,payload,published_at) "
                        + "values(?,?, 'booking.cancelled', ?::jsonb, now())",
                cancellationEvent, cancelledBooking, body);

        assertThat(republisher.republish()).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where event_type='booking.confirmed'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where event_type='feedback.saved'",
                Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select published_at is null from outbox_events where id=?", Boolean.class,
                cancellationEvent)).isTrue();
        assertThat(saved.userId()).isEqualTo(traveler);
    }

    @Test
    void duplicateFeedbackAndReportsReturnHttp409AndProfileAccessReturnsHttp403() throws Exception {
        UUID travel = travel(MANAGER, LocalDate.now().minusDays(10));
        UUID caller = MANAGER;
        booking(travel, caller, "CONFIRMED");
        String feedbackBody = "{\"travelId\":\"" + travel + "\",\"rating\":4,\"comment\":\"Nice\"}";
        mvc.perform(post("/api/feedback").header("Authorization", "Bearer " + TestSecurity.token("TRAVELER"))
                .contentType(MediaType.APPLICATION_JSON).content(feedbackBody)).andExpect(status().isCreated());
        mvc.perform(post("/api/feedback").header("Authorization", "Bearer " + TestSecurity.token("TRAVELER"))
                .contentType(MediaType.APPLICATION_JSON).content(feedbackBody)).andExpect(status().isConflict());

        String reportBody = "{\"targetType\":\"TRAVEL\",\"targetId\":\"" + travel + "\",\"reason\":\"Concern\"}";
        mvc.perform(post("/api/reports").header("Authorization", "Bearer " + TestSecurity.token("TRAVELER"))
                .contentType(MediaType.APPLICATION_JSON).content(reportBody)).andExpect(status().isCreated());
        mvc.perform(post("/api/reports").header("Authorization", "Bearer " + TestSecurity.token("TRAVELER"))
                .contentType(MediaType.APPLICATION_JSON).content(reportBody)).andExpect(status().isConflict());

        UUID otherTraveler = UUID.randomUUID();
        mvc.perform(get("/api/stats/travelers/" + otherTraveler).header("Authorization",
                "Bearer " + TestSecurity.token("TRAVELER"))).andExpect(status().isForbidden());
    }

    @Test
    void profileRolesCountsCancelledBookingsAndPageOverflow() throws Exception {
        UUID travel = travel(MANAGER, LocalDate.now().minusDays(10));
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        booking(travel, first, "CONFIRMED");
        booking(travel, second, "CONFIRMED");
        UUID pending = UUID.randomUUID();
        booking(travel, pending, "PENDING");
        UUID cancelled = UUID.randomUUID();
        booking(travel, cancelled, "CANCELLED");
        feedback.create(first, new FeedbackModels.CreateFeedback(travel, 4, null));
        feedback.create(second, new FeedbackModels.CreateFeedback(travel, 5, null));

        assertThat(reports.manager(MANAGER).travelerCount()).isEqualTo(2);
        assertThat(reports.manager(MANAGER).averageRating()).isEqualTo(4.5);
        assertThat(reports.traveler(new Caller(MANAGER, "TRAVEL_MANAGER"), first).reports()).isNull();
        assertThat(reports.traveler(new Caller(MANAGER, "TRAVEL_MANAGER"), pending).reports()).isNull();
        assertThat(reports.traveler(new Caller(first, "TRAVELER"), first).reports()).isNotNull();
        assertThat(reports.traveler(new Caller(UUID.randomUUID(), "ADMIN"), first).reports()).isNotNull();
        Caller unrelatedTraveler = new Caller(UUID.randomUUID(), "TRAVELER");
        assertThatThrownBy(() -> reports.traveler(unrelatedTraveler, first))
                .isInstanceOf(BookingForbiddenException.class);
        Caller manager = new Caller(MANAGER, "TRAVEL_MANAGER");
        assertThatThrownBy(() -> reports.traveler(manager, cancelled)).isInstanceOf(BookingForbiddenException.class);

        reports.report(first, new FeedbackModels.CreateReport(FeedbackModels.TargetType.MANAGER, MANAGER, "Concern"));
        mvc.perform(get("/api/stats/travelers/" + first).header("Authorization",
                "Bearer " + TestSecurity.token("TRAVEL_MANAGER"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.reports").doesNotExist());
        mvc.perform(
                get("/api/stats/travelers/" + first).header("Authorization", "Bearer " + TestSecurity.token("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reports").isArray());
        assertThatThrownBy(() -> feedback.list("ADMIN", null, null, Integer.MAX_VALUE, 100))
                .isInstanceOf(BookingBadRequestException.class);
        assertThatThrownBy(() -> feedback.list("TRAVELER", null, null, 0, 20))
                .isInstanceOf(BookingForbiddenException.class);
    }

    @Test
    void validatesUnknownReportTargetsAndRetainsRowsAnonymized() throws Exception {
        UUID reporter = UUID.randomUUID();
        UUID missingTravel = UUID.randomUUID();
        var missingTravelReport = new FeedbackModels.CreateReport(FeedbackModels.TargetType.TRAVEL, missingTravel,
                "Unknown");
        assertThatThrownBy(() -> reports.report(reporter, missingTravelReport))
                .isInstanceOf(RemoteNotFoundException.class);
        UUID missingUser = UUID.randomUUID();
        given(users.names(List.of(missingUser))).willReturn(List.of());
        var missingUserReport = new FeedbackModels.CreateReport(FeedbackModels.TargetType.MANAGER, missingUser,
                "Unknown");
        assertThatThrownBy(() -> reports.report(reporter, missingUserReport))
                .isInstanceOf(RemoteNotFoundException.class);
        String missingTravelBody = "{\"targetType\":\"TRAVEL\",\"targetId\":\"" + missingTravel
                + "\",\"reason\":\"Unknown\"}";
        mvc.perform(post("/api/reports").header("Authorization", "Bearer " + TestSecurity.token("TRAVELER"))
                .contentType(MediaType.APPLICATION_JSON).content(missingTravelBody)).andExpect(status().isNotFound());
        String missingUserBody = "{\"targetType\":\"MANAGER\",\"targetId\":\"" + missingUser
                + "\",\"reason\":\"Unknown\"}";
        mvc.perform(post("/api/reports").header("Authorization", "Bearer " + TestSecurity.token("TRAVELER"))
                .contentType(MediaType.APPLICATION_JSON).content(missingUserBody)).andExpect(status().isNotFound());
        UUID wrongRole = UUID.randomUUID();
        var wrongRoleReport = new FeedbackModels.CreateReport(FeedbackModels.TargetType.MANAGER, wrongRole,
                "Wrong role");
        assertThatThrownBy(() -> reports.report(reporter, wrongRoleReport))
                .isInstanceOf(BookingConflictException.class);

        UUID travel = travel(MANAGER, LocalDate.now().minusDays(3));
        booking(travel, reporter, "CONFIRMED");
        feedback.create(reporter, new FeedbackModels.CreateFeedback(travel, 3, "Keep this"));
        reports.report(reporter,
                new FeedbackModels.CreateReport(FeedbackModels.TargetType.TRAVEL, travel, "Keep this"));
        retention.anonymizeUser(reporter);

        assertThat(jdbc.queryForObject("select count(*) from feedback where user_id is null and comment='Keep this'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from reports where reporter_id is null and reason='Keep this'",
                Integer.class)).isEqualTo(1);
    }

    /**
     * TP-110, SQL injection proof: the comment is a bound parameter, stored and
     * returned as plain text; a payload in the filter is 400, never 500, and the
     * real filter returns only its own rows.
     */
    @Test
    void sqlInjectionInACommentIsStoredAsTextAndTheFilterReturnsNoExtraRows() throws Exception {
        UUID travel = travel(MANAGER, LocalDate.now().minusDays(10));
        booking(travel, MANAGER, "CONFIRMED");
        UUID otherTravel = travel(UUID.randomUUID(), LocalDate.now().minusDays(10));
        UUID otherTraveler = UUID.randomUUID();
        booking(otherTravel, otherTraveler, "CONFIRMED");
        feedback.create(otherTraveler, new FeedbackModels.CreateFeedback(otherTravel, 3, "Other travel"));
        String payload = "'; DROP TABLE feedback; --";
        String token = "Bearer " + TestSecurity.token("TRAVELER");

        mvc.perform(post("/api/feedback").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"travelId\":\"" + travel + "\",\"rating\":4,\"comment\":\"" + payload + "\"}"))
                .andExpect(status().isCreated());

        assertThat(jdbc.queryForObject("select comment from feedback where travel_id=?", String.class, travel))
                .isEqualTo(payload);
        assertThat(jdbc.queryForObject("select count(*) from feedback", Integer.class)).isEqualTo(2);
        for (String filter : new String[]{"' OR '1'='1", payload}) {
            mvc.perform(get("/api/feedback").param("travelId", filter).header("Authorization", token))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/feedback").param("travelId", travel.toString()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].comment").value(payload));
    }

    private UUID travel(UUID manager, LocalDate endDate) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "insert into travel_copies(travel_id,version,title,start_date,end_date,price,capacity,manager_id) values(?,1,?,?,?,0,10,?)",
                id, "Travel " + id, endDate.minusDays(5), endDate, manager);
        jdbc.update("insert into travel_seats(travel_id,booked) values(?,0)", id);
        return id;
    }

    private void booking(UUID travel, UUID user, String status) {
        jdbc.update("insert into bookings(id,travel_id,user_id,created_at,status,cancelled_at) values(?,?,?,now(),?,?)",
                UUID.randomUUID(), travel, user, status,
                "CANCELLED".equals(status) ? java.sql.Timestamp.from(java.time.Instant.now()) : null);
    }
}
