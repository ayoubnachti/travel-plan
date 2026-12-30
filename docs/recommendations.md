# Recommendations (TP-107)

`GET /api/recommendations` (any role) returns at most 10 upcoming travels that the caller has not
booked. Each item has the same fields as a search result, plus `reasons`, for example
`["Destination: Merzouga", "Activity: Hiking: Dune walk"]`. When Neo4j is down, catalog answers 503
and `/browse` hides the "Recommended for you" block. Browsing and search still work.

## Explain it in the audit

1. **How does Neo4j personalize the suggestions?** Destination, activity and accommodation are
   shared nodes: two travels to Merzouga point to the same `Destination` node. One Cypher query
   walks from the user to the trips they booked, then to these shared nodes, then back to other
   travels that use the same nodes. The more a travel shares with the user's trips, the higher it
   ranks. The score is computed in Neo4j, not in Java.
2. **How do ratings count?** Each shared node adds the booked trip's rating divided by 5. A 5-star
   trip adds 1.0 per shared node, a 1-star trip only 0.2. A trip without a rating adds 3 / 5 = 0.6.
   The points add up over all booked trips. A trip booked twice counts once.
3. **What about a new user?** They have no booked trip, so every travel scores 0. They get the
   top-rated upcoming travels, with empty `reasons`. A user with a short history gets their scored
   travels first, then the list is filled up to 10 the same way.
4. **What is never suggested?** Travels that are deleted, have already started (start date before
   today), are already booked by the user, or are not filled yet (a booking or rating arrived
   before the travel itself: `version < 0`).
5. **How do the three databases stay in step?** PostgreSQL is the truth. Each service writes its
   events to an outbox table in the same transaction as the change. RabbitMQ carries them to
   catalog, which keeps two copies: Elasticsearch for search and Neo4j for recommendations, each
   with its own queues ("Events" below).
6. **How do you show it?** Run the demo data (`scripts/demo-data.sh`). It prints the first
   suggestion of two travelers with different histories, with its reason ("Demo data" below).

## The query

This is the query that runs (`GraphIndex.RECOMMENDATIONS_QUERY` in `backend/catalog`), with
`$userId` from the caller's token and `$today` as a date:

```cypher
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
```

How to read it:

- **First `MATCH`:** every travel the user could get: filled in, not deleted, not started, not
  booked by them.
- **`CALL` block:** for one candidate, the path
  `(me)-[:BOOKED]->(past)-[:GOES_TO|INCLUDES|STAYS_IN]->(shared)<-[:GOES_TO|INCLUDES|STAYS_IN]-(candidate)`.
  `DISTINCT past` counts a trip booked twice once. Each shared node gets the sum of the weights of
  the booked trips that lead to it. The candidate's score is the sum over its shared nodes, and the
  shared nodes become the reasons. Without a path, the score is 0 and the reasons are empty.
- **Then:** the candidate's average rating and number of ratings, from all users.
- **Order:** score, average rating, number of ratings, start date, id. Then the first 10.

### Example

Traveler four booked Coastal Escape (activity "Hiking: Dune walk") and did not rate it. Sahara
Adventure has the same `Activity` node. Sahara gets 3 / 5 = 0.6 and the reason
`Activity: Hiking: Dune walk`. A travel that also shared the destination would get 1.2 and come
first.

## Demo data

`scripts/demo-data.sh` gives travelers one and four different histories:

| Traveler | Booked (rating) | First suggestion | Reason |
|---|---|---|---|
| `demo.traveler.one` | Atlas Mountains (5), Fes Discovery (none), Sahara Adventure | Last Minute, 1.2 | `Activity: Cultural: Medina history walk`, `Accommodation: Riad: Old medina riad` (both shared with Fes) |
| `demo.traveler.four` | Fes Discovery (5), Chefchaouen Discovery (2), Coastal Escape, Last Minute | Sahara Adventure, 0.6 | `Activity: Hiking: Dune walk` (shared with Coastal Escape) |

Traveler one's second suggestion is Coastal Escape (0.6): it shares "Hiking: Dune walk" with Sahara
Adventure, which traveler one booked. A booked trip counts even before it starts.

At the end, the script calls both republish routes, then checks that the two first suggestions are
different travels and that each has at least one reason. It prints both.

## Events

- **booking:** `booking.confirmed`, `booking.cancelled` (only for a booking that was confirmed) and
  `feedback.saved` go to the outbox table `outbox_events` (V5), in the same transaction as the
  change. A relay sends them to `booking.events`. A row is marked sent only after RabbitMQ confirms
  it.
- **catalog:** its own graph queues, `catalog.graph-travel-saved`, `-travel-deleted`,
  `-user-deleted`, `-booking-confirmed`, `-booking-cancelled` and `-feedback-saved`. A message that
  fails 4 times (about 7 s) goes to its `.dlq` through `catalog.dlx`. The search queues are
  separate, so a Neo4j problem never holds a search message.
- **Order and duplicates:** each event and its `ProcessedEvent` marker are written in one Neo4j
  transaction, so an `eventId` is handled once. An older travel version changes nothing. Deleted
  wins for travels, cancelled wins for bookings. A booking or rating can arrive before its travel:
  the travel waits with `version = -1` and is never suggested until `travel.saved` fills it.
  `user.deleted` removes the user's node and links and keeps only a `DeletedUser` marker, so a late
  booking event can't bring the user back.

## When Neo4j is down

- catalog stays healthy: Neo4j is not part of its health check. Search works.
- `/api/recommendations` answers 503. Measured in dev with the Neo4j container stopped: the first
  call takes about 4 s (again after about 30 s without calls), the next ones under 50 ms. That is
  still under the gateway's 5 s, so the web app gets a 503, not a 504. `/browse` hides the block.
- Graph events that arrive during the outage fail their retries (about 7 s) and wait in the
  `catalog.graph-*.dlq` queues.

### Recovery after an outage

Once Neo4j is back (catalog needs no restart):

1. **Move the DLQ messages back.** In the RabbitMQ management UI (as `admin`), for each
   `catalog.graph-*.dlq` queue that has messages:
   1. Under "Get messages", choose "Nack message requeue true" and copy the payload.
   2. Open the matching queue (`catalog.graph-...` without `.dlq`). Under "Publish message",
      paste the payload and publish.
   3. Back on the `.dlq` queue, get the message again with "Automatic ack" to remove it.

   The UI has no "Move messages" button: that needs the shovel plugin, which is not enabled.
   Handling the same event twice is safe.
2. **Republish:** `POST /api/travels/republish`, then `POST /api/bookings/republish` (both
   ADMIN). The order does not matter.

### What republish does not do

- **It does not resend deletes.** Travel republish sends only the travels that still exist, and
  there is no republish for users. A lost `travel.deleted` leaves the travel suggested until it
  starts. A lost `user.deleted` leaves the user's data in the graph. Only step 1 repairs them.
- **It never removes anything from the graph.** It only adds or replaces.
- **Cancellations:** booking republish sends again the `booking.cancelled` rows it has in its
  outbox, with their old `eventId`. A cancellation from before V5 has no row, and a booking
  cancelled by `travel.deleted` or `user.deleted` never had one (catalog handles those events
  itself).
- **Bookings and feedback of deleted users** (`user_id` null) are not sent.

## On the server

Before phase 2 goes live, run the `app` Ansible role, so the RabbitMQ rights and the Neo4j
constraints exist before catalog's graph readers start.
