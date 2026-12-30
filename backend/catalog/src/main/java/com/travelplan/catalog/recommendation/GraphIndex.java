package com.travelplan.catalog.recommendation;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Session;
import org.neo4j.driver.TransactionContext;
import org.neo4j.driver.Value;
import org.springframework.stereotype.Service;

/**
 * Neo4j graph writes and recommendation reads. Each event marker shares its
 * transaction with its graph changes.
 */
@Service
class GraphIndex {
    private final Driver driver;

    GraphIndex(Driver driver) {
        this.driver = driver;
    }

    void saved(GraphTravelEvent event) {
        write(event.eventId(), tx -> saveTravel(tx, event));
    }

    void deleted(GraphDeletedEvent event) {
        write(event.eventId(),
                tx -> tx.run("MERGE (t:Travel {id:$id}) ON CREATE SET t.version=-1, t.deleted=false SET t.deleted=true",
                        Map.of("id", event.travelId().toString())).consume());
    }

    void userDeleted(GraphUserDeletedEvent event) {
        write(event.eventId(), tx -> {
            tx.run("MERGE (:DeletedUser {id:$id})", Map.of("id", event.userId().toString())).consume();
            tx.run("MATCH (u:User {id:$id}) DETACH DELETE u", Map.of("id", event.userId().toString())).consume();
        });
    }

    void confirmed(GraphBookingEvent event) {
        write(event.eventId(), tx -> {
            tx.run("MERGE (b:Booking {id:$id}) ON CREATE SET b.status='CONFIRMED'",
                    Map.of("id", event.bookingId().toString())).consume();
            tx.run("MATCH (b:Booking {id:$bookingId}) WHERE b.status <> 'CANCELLED' "
                    + "AND NOT EXISTS { MATCH (:DeletedUser {id:$userId}) } "
                    + "SET b.status='CONFIRMED', b.travelId=$travelId "
                    + "MERGE (u:User {id:$userId}) MERGE (t:Travel {id:$travelId}) "
                    + "ON CREATE SET t.version=-1, t.deleted=false "
                    + "MERGE (u)-[r:BOOKED {bookingId:$bookingId}]->(t)", bookingParams(event)).consume();
        });
    }

    void cancelled(GraphBookingEvent event) {
        write(event.eventId(), tx -> {
            tx.run("MERGE (b:Booking {id:$id}) SET b.status='CANCELLED', b.travelId=$travelId",
                    Map.of("id", event.bookingId().toString(), "travelId", event.travelId().toString())).consume();
            tx.run("MATCH ()-[r:BOOKED {bookingId:$id}]->() DELETE r", Map.of("id", event.bookingId().toString()))
                    .consume();
        });
    }

    void feedback(GraphFeedbackEvent event) {
        write(event.eventId(),
                tx -> tx.run(
                        "MERGE (t:Travel {id:$travelId}) ON CREATE SET t.version=-1, t.deleted=false "
                                + "WITH t WHERE NOT EXISTS { MATCH (:DeletedUser {id:$userId}) } "
                                + "MERGE (u:User {id:$userId}) MERGE (u)-[r:RATED]->(t) "
                                + "SET r.feedbackId=$feedbackId, r.score=$rating",
                        Map.of("travelId", event.travelId().toString(), "userId", event.userId().toString(),
                                "feedbackId", event.feedbackId().toString(), "rating", event.rating()))
                        .consume());
    }

    /**
     * The recommendation query (docs/recommendations.md). One read, all in Cypher:
     * for each upcoming travel, find the destination, activity and accommodation
     * nodes it shares with the trips the user booked. Each shared node adds the
     * booked trip's rating / 5 (3 / 5 without a rating), summed over all booked
     * trips. Travels with no shared node score 0 and come after, by rating: that
     * fills the list up to 10, and is the whole list for a user without history.
     */
    static final String RECOMMENDATIONS_QUERY = """
            MATCH (candidate:Travel)
            WHERE candidate.version >= 0 AND candidate.deleted = false
              AND candidate.startDate >= date($today)
              AND NOT EXISTS { MATCH (:User {id: $userId})-[:BOOKED]->(candidate) }
            CALL (candidate) {
              MATCH (me:User {id: $userId})-[:BOOKED]->(past:Travel)
              WITH DISTINCT me, past
              OPTIONAL MATCH (me)-[rating:RATED]->(past)
              WITH past, coalesce(rating.score, 3) / 5.0 AS weight
              MATCH (past)-[:GOES_TO|INCLUDES|STAYS_IN]->(shared)<-[:GOES_TO|INCLUDES|STAYS_IN]-(candidate)
              WITH shared, sum(weight) AS points
              ORDER BY CASE WHEN shared:Destination THEN 0 WHEN shared:Activity THEN 1 ELSE 2 END,
                       shared.key
              RETURN sum(points) AS score,
                     collect(CASE WHEN shared:Destination THEN 'Destination: ' + shared.name
                                  WHEN shared:Activity THEN 'Activity: ' + shared.type + ': ' + shared.name
                                  ELSE 'Accommodation: ' + shared.type + ': ' + shared.name END) AS reasons
            }
            OPTIONAL MATCH (:User)-[given:RATED]->(candidate)
            WITH candidate, score, reasons,
                 coalesce(avg(given.score), 0.0) AS averageRating, count(given) AS ratingCount
            RETURN candidate, reasons
            ORDER BY score DESC, averageRating DESC, ratingCount DESC, candidate.startDate ASC, candidate.id ASC
            LIMIT 10
            """;

    List<Recommendation> recommendations(UUID userId, LocalDate today) {
        try (Session session = driver.session()) {
            return session.run(RECOMMENDATIONS_QUERY, Map.of("today", today.toString(), "userId", userId.toString()))
                    .list(GraphIndex::recommendation);
        }
    }

    private static Recommendation recommendation(Record row) {
        var node = row.get("candidate").asNode();
        return new Recommendation(UUID.fromString(node.get("id").asString()), node.get("title").asString(),
                node.get("description").isNull() ? null : node.get("description").asString(),
                node.get("startDate").asLocalDate(), node.get("endDate").asLocalDate(),
                node.get("durationDays").asInt(), node.get("capacity").asInt(),
                new java.math.BigDecimal(node.get("price").asString()),
                UUID.fromString(node.get("managerId").asString()),
                strings(node.get("destinationNames")).stream().map(RecommendationDestination::new).toList(),
                recommendationItems(strings(node.get("activityNames"))),
                recommendationItems(strings(node.get("accommodationNames"))),
                recommendationItems(strings(node.get("transports"))), strings(row.get("reasons")));
    }

    private static List<String> strings(Value value) {
        return value.isNull() ? List.of() : value.asList(Value::asString);
    }

    private static List<RecommendationItem> recommendationItems(List<String> values) {
        return values.stream().map(value -> {
            int separator = value.indexOf(": ");
            if (separator < 0)
                return new RecommendationItem("", value);
            return new RecommendationItem(value.substring(0, separator), value.substring(separator + 2));
        }).toList();
    }

    private static String key(String name) {
        return name.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s*:\\s*", ":");
    }

    private static Map<String, Object> bookingParams(GraphBookingEvent event) {
        return Map.of("bookingId", event.bookingId().toString(), "travelId", event.travelId().toString(), "userId",
                event.userId().toString());
    }

    private static void saveTravel(TransactionContext tx, GraphTravelEvent event) {
        Map<String, Object> params = travelParams(event);
        boolean applied = tx.run("MERGE (t:Travel {id:$id}) ON CREATE SET t.version=-1, t.deleted=false "
                + "WITH t WHERE t.deleted=false AND $version >= t.version "
                + "SET t.version=$version, t.title=$title, t.description=$description, t.startDate=date($startDate), "
                + "t.endDate=date($endDate), t.durationDays=$durationDays, t.capacity=$capacity, t.price=$price, "
                + "t.managerId=$managerId, t.destinationNames=$destinationNames, t.activityNames=$activityNames, "
                + "t.accommodationNames=$accommodationNames, " + "t.transports=$transports RETURN true AS applied",
                params).hasNext();
        if (!applied)
            return;
        tx.run("MATCH (t:Travel {id:$id}) OPTIONAL MATCH (t)-[r:GOES_TO|INCLUDES|STAYS_IN]->() DELETE r",
                Map.of("id", event.travelId().toString())).consume();
        for (GraphNamedItem item : event.destinations()) {
            String key = key(item.name());
            tx.run("MATCH (t:Travel {id:$id}) MERGE (d:Destination {key:$key}) SET d.name=$name "
                    + "MERGE (t)-[:GOES_TO]->(d)",
                    Map.of("id", event.travelId().toString(), "key", key, "name", item.name())).consume();
        }
        for (GraphTypedItem item : event.activities()) {
            String key = key(item.type() + ":" + item.name());
            tx.run("MATCH (t:Travel {id:$id}) MERGE (a:Activity {key:$key}) SET a.type=$type, a.name=$name "
                    + "MERGE (t)-[:INCLUDES]->(a)",
                    Map.of("id", event.travelId().toString(), "key", key, "type", item.type(), "name", item.name()))
                    .consume();
        }
        for (GraphTypedItem item : event.accommodations()) {
            String key = key(item.type() + ":" + item.name());
            tx.run("MATCH (t:Travel {id:$id}) MERGE (a:Accommodation {key:$key}) SET a.type=$type, a.name=$name "
                    + "MERGE (t)-[:STAYS_IN]->(a)",
                    Map.of("id", event.travelId().toString(), "key", key, "type", item.type(), "name", item.name()))
                    .consume();
        }
    }

    private static Map<String, Object> travelParams(GraphTravelEvent event) {
        List<String> destinations = event.destinations().stream().map(GraphNamedItem::name).toList();
        List<String> activities = event.activities().stream().map(item -> item.type() + ": " + item.name()).toList();
        List<String> accommodations = event.accommodations().stream().map(item -> item.type() + ": " + item.name())
                .toList();
        List<String> transports = event.transports().stream().map(item -> item.type() + ": " + item.name()).toList();
        return Map.ofEntries(Map.entry("id", event.travelId().toString()), Map.entry("version", event.version()),
                Map.entry("title", event.title()),
                Map.entry("description", event.description() == null ? "" : event.description()),
                Map.entry("startDate", event.startDate().toString()), Map.entry("endDate", event.endDate().toString()),
                Map.entry("durationDays", event.durationDays()), Map.entry("capacity", event.capacity()),
                Map.entry("price", event.price().toPlainString()), Map.entry("managerId", event.managerId().toString()),
                Map.entry("destinationNames", destinations), Map.entry("activityNames", activities),
                Map.entry("accommodationNames", accommodations), Map.entry("transports", transports));
    }

    private void write(UUID eventId, java.util.function.Consumer<TransactionContext> operation) {
        try (Session session = driver.session()) {
            session.executeWrite(tx -> {
                Record marker = tx
                        .run("MERGE (e:ProcessedEvent {id:$id}) ON CREATE SET e.done=false " + "RETURN e.done AS done",
                                Map.of("id", eventId.toString()))
                        .single();
                if (marker.get("done").asBoolean())
                    return null;
                operation.accept(tx);
                tx.run("MATCH (e:ProcessedEvent {id:$id}) SET e.done=true", Map.of("id", eventId.toString())).consume();
                return null;
            });
        }
    }

}
