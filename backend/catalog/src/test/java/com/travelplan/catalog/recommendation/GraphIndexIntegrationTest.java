package com.travelplan.catalog.recommendation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.testcontainers.containers.Neo4jContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class GraphIndexIntegrationTest {
    @Container
    static final Neo4jContainer<?> NEO4J = new Neo4jContainer<>("neo4j:2026.10.2-community");

    private static final UUID MANAGER = UUID.randomUUID();
    private static Driver driver;
    private GraphIndex graph;

    @BeforeEach
    void resetGraph() {
        if (driver == null) {
            driver = GraphDatabase.driver(NEO4J.getBoltUrl(), AuthTokens.basic("neo4j", NEO4J.getAdminPassword()));
        }
        try (var session = driver.session()) {
            session.run("MATCH (n) DETACH DELETE n").consume();
        }
        graph = new GraphIndex(driver);
    }

    @AfterAll
    static void closeDriver() {
        if (driver != null)
            driver.close();
    }

    @Test
    void versionGuardAndEventIdempotencyReplaceTravelFieldsAndRelationships() {
        UUID travel = UUID.randomUUID();
        UUID firstEventId = UUID.randomUUID();
        graph.saved(travel(firstEventId, travel, 2, "Atlas", "Imlil", "Trek"));
        graph.saved(travel(firstEventId, travel, 2, "Atlas", "Imlil", "Trek"));
        graph.saved(travel(UUID.randomUUID(), travel, 1, "Stale", "Ouarzazate", "Drive"));
        graph.saved(travel(UUID.randomUUID(), travel, 3, "New Atlas", "Toubkal", "Climb"));

        try (var session = driver.session()) {
            var row = session.run(
                    "MATCH (t:Travel {id:$id}) RETURN t.title AS title, t.version AS version, "
                            + "t.destinationNames AS destinations, t.activityNames AS activities",
                    java.util.Map.of("id", travel.toString())).single();
            assertThat(row.get("title").asString()).isEqualTo("New Atlas");
            assertThat(row.get("version").asLong()).isEqualTo(3);
            assertThat(row.get("destinations").asList(org.neo4j.driver.Value::asString)).containsExactly("Toubkal");
            assertThat(row.get("activities").asList(org.neo4j.driver.Value::asString)).containsExactly("Hiking: Climb");
            assertThat(session.run("MATCH (t:Travel {id:$id})-[:GOES_TO]->(d:Destination) RETURN count(d) AS n",
                    java.util.Map.of("id", travel.toString())).single().get("n").asLong()).isEqualTo(1);
        }
    }

    @Test
    void deletionAndCancellationWinAgainstLateEventsAndUserDeletionRemovesNode() {
        UUID travelId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        graph.deleted(new GraphDeletedEvent(UUID.randomUUID(), travelId));
        graph.saved(travel(UUID.randomUUID(), travelId, 1, "Late", "Sahara", "Walk"));
        graph.userDeleted(new GraphUserDeletedEvent(UUID.randomUUID(), userId));
        graph.confirmed(new GraphBookingEvent(UUID.randomUUID(), bookingId, travelId, userId));
        graph.cancelled(new GraphBookingEvent(UUID.randomUUID(), bookingId, travelId, userId));
        graph.confirmed(new GraphBookingEvent(UUID.randomUUID(), bookingId, travelId, userId));

        try (var session = driver.session()) {
            assertThat(session.run("MATCH (t:Travel {id:$id}) RETURN t.deleted AS deleted",
                    java.util.Map.of("id", travelId.toString())).single().get("deleted").asBoolean()).isTrue();
            assertThat(session
                    .run("MATCH (u:User {id:$id}) RETURN count(u) AS n", java.util.Map.of("id", userId.toString()))
                    .single().get("n").asLong()).isZero();
            assertThat(session.run("MATCH ()-[r:BOOKED {bookingId:$id}]->() RETURN count(r) AS n",
                    java.util.Map.of("id", bookingId.toString())).single().get("n").asLong()).isZero();
            assertThat(session.run("MATCH (b:Booking {id:$id}) RETURN b.status AS status",
                    java.util.Map.of("id", bookingId.toString())).single().get("status").asString())
                    .isEqualTo("CANCELLED");
        }
    }

    @Test
    void bookingBeforeTravelSavedPreservesBookingAndDoesNotLeaveIncompleteTravel() {
        UUID userId = UUID.randomUUID();
        UUID travelId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        graph.confirmed(new GraphBookingEvent(UUID.randomUUID(), bookingId, travelId, userId));
        graph.saved(travel(UUID.randomUUID(), travelId, 1, "Booked later", "Sahara", "Trek"));

        try (var session = driver.session()) {
            var row = session.run("""
                    MATCH (t:Travel {id:$travelId})
                    OPTIONAL MATCH (u:User {id:$userId})-[r:BOOKED]->(t)
                    RETURN t.version AS version, t.title AS title, count(r) AS bookings
                    """, java.util.Map.of("travelId", travelId.toString(), "userId", userId.toString())).single();

            assertThat(row.get("version").asLong()).isEqualTo(1);
            assertThat(row.get("title").asString()).isEqualTo("Booked later");
            assertThat(row.get("bookings").asLong()).isEqualTo(1);
        }

        assertThat(graph.recommendations(userId, LocalDate.now())).extracting(Recommendation::id)
                .doesNotContain(travelId);
    }

    @Test
    void ratingBeforeTravelSavedPreservesRatingAndDoesNotLeaveIncompleteTravel() {
        UUID userId = UUID.randomUUID();
        UUID travelId = UUID.randomUUID();
        UUID feedbackId = UUID.randomUUID();

        graph.feedback(new GraphFeedbackEvent(UUID.randomUUID(), feedbackId, travelId, userId, 5));
        graph.saved(travel(UUID.randomUUID(), travelId, 1, "Rated later", "Sahara", "Trek"));

        try (var session = driver.session()) {
            var row = session.run("""
                    MATCH (u:User {id:$userId})-[r:RATED]->(t:Travel {id:$travelId})
                    RETURN t.version AS version, t.title AS title, r.score AS score,
                           r.feedbackId AS feedbackId
                    """, java.util.Map.of("travelId", travelId.toString(), "userId", userId.toString())).single();

            assertThat(row.get("version").asLong()).isEqualTo(1);
            assertThat(row.get("title").asString()).isEqualTo("Rated later");
            assertThat(row.get("score").asInt()).isEqualTo(5);
            assertThat(row.get("feedbackId").asString()).isEqualTo(feedbackId.toString());
        }
    }

    @Test
    void personalizedScoringExcludesBookedAndPastTravelsAndFallbackIsTopRated() {
        UUID userId = UUID.randomUUID();
        UUID lovedTrip = UUID.randomUUID();
        UUID lowTrip = UUID.randomUUID();
        UUID highMatch = UUID.randomUUID();
        UUID lowMatch = UUID.randomUUID();
        UUID booked = UUID.randomUUID();
        UUID past = UUID.randomUUID();
        LocalDate today = LocalDate.now();
        graph.saved(travel(UUID.randomUUID(), lovedTrip, 1, "Loved", "Sahara", "Dune walk", today.minusDays(20)));
        graph.saved(travel(UUID.randomUUID(), lowTrip, 1, "Low", "City", "Museum", today.minusDays(12)));
        graph.saved(travel(UUID.randomUUID(), highMatch, 1, "High match", "Sahara", "Kayak", today.plusDays(30)));
        graph.saved(travel(UUID.randomUUID(), lowMatch, 1, "Low match", "City", "Hike", today.plusDays(20)));
        graph.saved(travel(UUID.randomUUID(), booked, 1, "Booked", "Sahara", "Dune walk", today.plusDays(10)));
        graph.saved(travel(UUID.randomUUID(), past, 1, "Past", "Sahara", "Dune walk", today.minusDays(1)));
        graph.confirmed(new GraphBookingEvent(UUID.randomUUID(), UUID.randomUUID(), lovedTrip, userId));
        graph.confirmed(new GraphBookingEvent(UUID.randomUUID(), UUID.randomUUID(), lowTrip, userId));
        graph.confirmed(new GraphBookingEvent(UUID.randomUUID(), UUID.randomUUID(), booked, userId));
        graph.feedback(new GraphFeedbackEvent(UUID.randomUUID(), UUID.randomUUID(), lovedTrip, userId, 5));
        graph.feedback(new GraphFeedbackEvent(UUID.randomUUID(), UUID.randomUUID(), lowTrip, userId, 1));

        List<Recommendation> personalized = graph.recommendations(userId, today);
        assertThat(personalized).extracting(Recommendation::id).contains(highMatch, lowMatch).doesNotContain(booked,
                past);
        assertThat(personalized.getFirst().id()).isEqualTo(highMatch);
        assertThat(personalized.getFirst().reasons()).contains("Destination: Sahara");

        UUID noHistory = UUID.randomUUID();
        graph.feedback(new GraphFeedbackEvent(UUID.randomUUID(), UUID.randomUUID(), highMatch, UUID.randomUUID(), 5));
        graph.feedback(new GraphFeedbackEvent(UUID.randomUUID(), UUID.randomUUID(), lowMatch, UUID.randomUUID(), 2));
        List<Recommendation> fallback = graph.recommendations(noHistory, today);
        assertThat(fallback.getFirst().id()).isEqualTo(highMatch);
        assertThat(fallback).allSatisfy(item -> assertThat(item.reasons()).isEmpty());
    }

    @Test
    void userDeletionLeavesNoUserIdOutsideDeletedUserMarker() {
        UUID userId = UUID.randomUUID();
        UUID travelId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        graph.confirmed(new GraphBookingEvent(UUID.randomUUID(), bookingId, travelId, userId));
        graph.cancelled(new GraphBookingEvent(UUID.randomUUID(), bookingId, travelId, userId));
        graph.userDeleted(new GraphUserDeletedEvent(UUID.randomUUID(), userId));

        try (var session = driver.session()) {
            var remaining = session.run("""
                    MATCH (n)
                    WHERE any(key IN keys(n) WHERE n[key] = $userId)
                      AND NOT n:DeletedUser
                    RETURN count(n) AS count
                    """, java.util.Map.of("userId", userId.toString())).single();

            var marker = session.run("""
                    MATCH (u:DeletedUser {id:$userId})
                    RETURN count(u) AS count
                    """, java.util.Map.of("userId", userId.toString())).single();

            assertThat(remaining.get("count").asLong()).isZero();
            assertThat(marker.get("count").asLong()).isEqualTo(1);
        }
    }

    @Test
    void twoSharedThingsBeatOneEvenAgainstABetterRatedTravel() {
        LocalDate today = LocalDate.now();
        UUID userId = UUID.randomUUID();
        UUID trip = save(1, today.minusDays(20), "Merzouga", "Dune walk", "Trip camp");
        UUID two = save(1, today.plusDays(30), "Merzouga", "Dune walk", "Other camp");
        UUID one = save(1, today.plusDays(10), "Merzouga", "Kayak", "Third camp");
        book(userId, trip);
        rateByOthers(one, 5);

        List<Recommendation> result = graph.recommendations(userId, today);

        assertThat(result).extracting(Recommendation::id).startsWith(two, one);
        assertThat(result.get(0).reasons()).containsExactly("Destination: Merzouga", "Activity: Hiking: Dune walk");
        assertThat(result.get(1).reasons()).containsExactly("Destination: Merzouga");
    }

    @Test
    void aLowRatingCountsLessThanAHighOne() {
        LocalDate today = LocalDate.now();
        UUID userId = UUID.randomUUID();
        UUID disliked = save(1, today.minusDays(20), "Merzouga", "Dune walk", "Desert camp");
        UUID liked = save(1, today.minusDays(15), "Fes", "Medina walk", "Old riad");
        UUID likeDisliked = save(1, today.plusDays(10), "Merzouga", "Dune walk", "Desert camp");
        UUID likeLiked = save(1, today.plusDays(20), "Fes", "Kayak", "Beach house");
        book(userId, disliked);
        book(userId, liked);
        rate(userId, disliked, 1);
        rate(userId, liked, 5);

        // 3 shared things x 1/5 = 0.6 is less than 1 shared thing x 5/5 = 1.0.
        assertThat(graph.recommendations(userId, today)).extracting(Recommendation::id).containsExactly(likeLiked,
                likeDisliked);
    }

    @Test
    void scoresAddUpOverBookedTripsButATripBookedTwiceCountsOnce() {
        LocalDate today = LocalDate.now();
        UUID userId = UUID.randomUUID();
        UUID bookedTwice = save(1, today.minusDays(30), "Merzouga", "Dune walk", "Desert camp");
        UUID firstFes = save(1, today.minusDays(20), "Fes", "Medina walk", "Old riad");
        UUID secondFes = save(1, today.minusDays(10), "Fes", "Food tour", "New riad");
        UUID desert = save(1, today.plusDays(10), "Merzouga", "Kayak", "Beach house");
        UUID city = save(1, today.plusDays(20), "Fes", "Surf", "Surf camp");
        UUID other = save(1, today.plusDays(30), "Rabat", "Surf", "Surf camp");
        book(userId, bookedTwice);
        book(userId, bookedTwice);
        book(userId, firstFes);
        book(userId, secondFes);
        rateByOthers(desert, 5);

        // Fes is shared with two booked trips: 0.6 + 0.6. Merzouga with one trip booked
        // twice: 0.6.
        assertThat(graph.recommendations(userId, today)).extracting(Recommendation::id).containsExactly(city, desert,
                other);
    }

    @Test
    void theListIsFilledUpToTenWithTopRatedTravelsWithoutReasons() {
        LocalDate today = LocalDate.now();
        UUID userId = UUID.randomUUID();
        UUID trip = save(1, today.minusDays(20), "Merzouga", "Dune walk", "Desert camp");
        UUID match = save(1, today.plusDays(40), "Merzouga", "Kayak", "Beach house");
        book(userId, trip);
        List<UUID> others = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) {
            UUID id = save(1, today.plusDays(5 + i), "Town " + i, "Walk " + i, "Hotel " + i);
            others.add(id);
            rateByOthers(id, 1 + i % 5);
        }

        List<Recommendation> result = graph.recommendations(userId, today);

        assertThat(result).hasSize(10);
        assertThat(result.getFirst().id()).isEqualTo(match);
        assertThat(result.getFirst().reasons()).containsExactly("Destination: Merzouga");
        assertThat(result.subList(1, 10)).allSatisfy(item -> assertThat(item.reasons()).isEmpty());
        assertThat(result.subList(1, 10)).extracting(Recommendation::id).isSubsetOf(others);
        // Ratings 5, 5, 4, 4, ...: the fill is ordered by average rating, best first.
        assertThat(result.get(1).id()).isIn(others.get(4), others.get(9));
    }

    @Test
    void removingTheLinksOfATravelRemovesItsScore() {
        LocalDate today = LocalDate.now();
        UUID userId = UUID.randomUUID();
        UUID trip = save(1, today.minusDays(20), "Merzouga", "Dune walk", "Desert camp");
        UUID candidate = save(1, today.plusDays(10), "Merzouga", "Dune walk", "Desert camp");
        book(userId, trip);
        assertThat(graph.recommendations(userId, today).getFirst().reasons()).hasSize(3);

        graph.saved(new GraphTravelEvent(UUID.randomUUID(), candidate, 2, "Changed", null, today.plusDays(10),
                today.plusDays(15), 6, 10, new BigDecimal("100.00"), MANAGER, List.of(), List.of(), List.of(),
                List.of()));

        List<Recommendation> result = graph.recommendations(userId, today);
        assertThat(result).extracting(Recommendation::id).containsExactly(candidate);
        assertThat(result.getFirst().reasons()).isEmpty();
    }

    private UUID save(long version, LocalDate startDate, String destination, String activity, String accommodation) {
        UUID id = UUID.randomUUID();
        graph.saved(new GraphTravelEvent(UUID.randomUUID(), id, version, destination + " trip", null, startDate,
                startDate.plusDays(5), 6, 10, new BigDecimal("100.00"), MANAGER,
                List.of(new GraphNamedItem(destination)), List.of(new GraphTypedItem("Hiking", activity)),
                List.of(new GraphTypedItem("Camp", accommodation)), List.of()));
        return id;
    }

    private void book(UUID userId, UUID travelId) {
        graph.confirmed(new GraphBookingEvent(UUID.randomUUID(), UUID.randomUUID(), travelId, userId));
    }

    private void rate(UUID userId, UUID travelId, int score) {
        graph.feedback(new GraphFeedbackEvent(UUID.randomUUID(), UUID.randomUUID(), travelId, userId, score));
    }

    private void rateByOthers(UUID travelId, int score) {
        rate(UUID.randomUUID(), travelId, score);
    }

    private static GraphTravelEvent travel(UUID eventId, UUID id, long version, String title, String destination,
            String activity) {
        return travel(eventId, id, version, title, destination, activity, LocalDate.now().plusDays(30));
    }

    private static GraphTravelEvent travel(UUID eventId, UUID id, long version, String title, String destination,
            String activity, LocalDate startDate) {
        return new GraphTravelEvent(eventId, id, version, title, null, startDate, startDate.plusDays(5), 6, 10,
                new BigDecimal("100.00"), MANAGER, List.of(new GraphNamedItem(destination)),
                List.of(new GraphTypedItem("Hiking", activity)), List.of(new GraphTypedItem("Camp", "Local camp")),
                List.of(new GraphTypedItem("Bus", "Coach")));
    }
}
