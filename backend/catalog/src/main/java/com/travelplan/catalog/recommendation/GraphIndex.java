package com.travelplan.catalog.recommendation;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Session;
import org.neo4j.driver.TransactionContext;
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
                    + "SET b.status='CONFIRMED', b.travelId=$travelId, b.userId=$userId "
                    + "MERGE (u:User {id:$userId}) MERGE (t:Travel {id:$travelId}) "
                    + "ON CREATE SET t.version=-1, t.deleted=false "
                    + "MERGE (u)-[r:BOOKED {bookingId:$bookingId}]->(t)", bookingParams(event)).consume();
        });
    }

    void cancelled(GraphBookingEvent event) {
        write(event.eventId(), tx -> {
            tx.run("MERGE (b:Booking {id:$id}) SET b.status='CANCELLED', b.travelId=$travelId, b.userId=$userId",
                    Map.of("id", event.bookingId().toString(), "travelId", event.travelId().toString(), "userId",
                            event.userId().toString()))
                    .consume();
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

    List<Recommendation> recommendations(UUID userId, LocalDate today) {
        try (Session session = driver.session()) {
            List<Record> candidateRows = session.run(
                    "MATCH (t:Travel) WHERE t.version >= 0 AND t.deleted=false AND t.startDate >= date($today) "
                            + "AND NOT EXISTS { MATCH (:User {id:$userId})-[:BOOKED]->(t) } "
                            + "OPTIONAL MATCH (rater:User)-[rating:RATED]->(t) "
                            + "RETURN t, coalesce(avg(rating.score),0.0) AS averageRating, count(rating) AS ratingCount "
                            + "ORDER BY averageRating DESC, ratingCount DESC, t.startDate ASC, t.id ASC",
                    Map.of("today", today.toString(), "userId", userId.toString())).list();
            Map<String, Double> preferences = preferences(session, userId);
            List<RecommendationScore> scored = new ArrayList<>();
            for (Record row : candidateRows) {
                var node = row.get("t").asNode();
                List<String> destinations = node.get("destinationNames").asList(org.neo4j.driver.Value::asString);
                List<String> activities = node.get("activityNames").asList(org.neo4j.driver.Value::asString);
                List<String> accommodations = node.get("accommodationNames").asList(org.neo4j.driver.Value::asString);
                List<String> reasons = reasons(preferences, destinations, activities, accommodations);
                double score = reasons.stream().mapToDouble(reason -> preferences.getOrDefault(reasonKey(reason), 0.0))
                        .sum();
                List<String> transportNames = node.get("transports").asList(org.neo4j.driver.Value::asString);
                Recommendation recommendation = new Recommendation(UUID.fromString(node.get("id").asString()),
                        node.get("title").asString(),
                        node.get("description").isNull() ? null : node.get("description").asString(),
                        node.get("startDate").asLocalDate(), node.get("endDate").asLocalDate(),
                        node.get("durationDays").asInt(), node.get("capacity").asInt(),
                        new java.math.BigDecimal(node.get("price").asString()),
                        UUID.fromString(node.get("managerId").asString()),
                        destinations.stream().map(RecommendationDestination::new).toList(),
                        recommendationItems(activities), recommendationItems(accommodations),
                        recommendationItems(transportNames), reasons);
                scored.add(new RecommendationScore(recommendation, score, row.get("averageRating").asDouble(),
                        row.get("ratingCount").asLong()));
            }
            boolean hasHistory = !preferences.isEmpty();
            return scored.stream().sorted((left, right) -> {
                int score = hasHistory
                        ? Double.compare(right.score(), left.score())
                        : Double.compare(right.averageRating(), left.averageRating());
                if (score != 0)
                    return score;
                int ratings = Double.compare(right.averageRating(), left.averageRating());
                if (ratings == 0)
                    ratings = Long.compare(right.ratingCount(), left.ratingCount());
                if (ratings != 0)
                    return ratings;
                return left.recommendation().startDate().compareTo(right.recommendation().startDate());
            }).limit(10)
                    .map(item -> hasHistory
                            ? item.recommendation()
                            : new Recommendation(item.recommendation().id(), item.recommendation().title(),
                                    item.recommendation().description(), item.recommendation().startDate(),
                                    item.recommendation().endDate(), item.recommendation().durationDays(),
                                    item.recommendation().capacity(), item.recommendation().price(),
                                    item.recommendation().managerId(), item.recommendation().destinations(),
                                    item.recommendation().activities(), item.recommendation().accommodations(),
                                    item.recommendation().transports(), List.of()))
                    .toList();
        }
    }

    private Map<String, Double> preferences(Session session, UUID userId) {
        Map<String, Double> result = new HashMap<>();
        for (Record row : session.run(
                "MATCH (u:User {id:$userId})-[:BOOKED]->(source:Travel) WHERE source.version >= 0 "
                        + "OPTIONAL MATCH (u)-[rating:RATED]->(source) "
                        + "RETURN source.destinationKeys AS destinations, source.activityKeys AS activities, "
                        + "source.accommodationKeys AS accommodations, coalesce(rating.score,3) AS score",
                Map.of("userId", userId.toString())).list()) {
            double weight = row.get("score").asNumber().doubleValue() / 5.0;
            addPreferences(result, "Destination", row.get("destinations").asList(org.neo4j.driver.Value::asString),
                    weight);
            addPreferences(result, "Activity", row.get("activities").asList(org.neo4j.driver.Value::asString), weight);
            addPreferences(result, "Accommodation", row.get("accommodations").asList(org.neo4j.driver.Value::asString),
                    weight);
        }
        return result;
    }

    private static void addPreferences(Map<String, Double> preferences, String category, List<String> keys,
            double weight) {
        keys.forEach(key -> preferences.merge(category + ":" + key, weight, Double::sum));
    }

    private static List<String> reasons(Map<String, Double> preferences, List<String> destinations,
            List<String> activities, List<String> accommodations) {
        List<String> result = new ArrayList<>();
        destinations.forEach(name -> addReason(result, preferences, "Destination", name));
        activities.forEach(name -> addReason(result, preferences, "Activity", name));
        accommodations.forEach(name -> addReason(result, preferences, "Accommodation", name));
        return List.copyOf(result);
    }

    private static void addReason(List<String> reasons, Map<String, Double> preferences, String category, String name) {
        if (preferences.containsKey(category + ":" + key(name))) {
            reasons.add(category + ": " + name);
        }
    }

    private static String reasonKey(String reason) {
        int colon = reason.indexOf(':');
        return reason.substring(0, colon) + ":" + key(reason.substring(colon + 2));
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
                + "t.managerId=$managerId, t.destinationNames=$destinationNames, t.destinationKeys=$destinationKeys, "
                + "t.activityNames=$activityNames, t.activityKeys=$activityKeys, "
                + "t.accommodationNames=$accommodationNames, t.accommodationKeys=$accommodationKeys, "
                + "t.transports=$transports RETURN true AS applied", params).hasNext();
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
        List<String> activityKeys = event.activities().stream().map(item -> key(item.type() + ":" + item.name()))
                .toList();
        List<String> accommodationKeys = event.accommodations().stream()
                .map(item -> key(item.type() + ":" + item.name())).toList();
        return Map.ofEntries(Map.entry("id", event.travelId().toString()), Map.entry("version", event.version()),
                Map.entry("title", event.title()),
                Map.entry("description", event.description() == null ? "" : event.description()),
                Map.entry("startDate", event.startDate().toString()), Map.entry("endDate", event.endDate().toString()),
                Map.entry("durationDays", event.durationDays()), Map.entry("capacity", event.capacity()),
                Map.entry("price", event.price().toPlainString()), Map.entry("managerId", event.managerId().toString()),
                Map.entry("destinationNames", destinations),
                Map.entry("destinationKeys", destinations.stream().map(GraphIndex::key).toList()),
                Map.entry("activityNames", activities), Map.entry("activityKeys", activityKeys),
                Map.entry("accommodationNames", accommodations), Map.entry("accommodationKeys", accommodationKeys),
                Map.entry("transports", transports));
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

    private record RecommendationScore(Recommendation recommendation, double score, double averageRating,
            long ratingCount) {
    }
}
