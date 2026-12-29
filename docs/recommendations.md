# Recommendations (TP-107)

`GET /api/recommendations` is available to every authenticated role. It returns up to ten future
travels that the caller has not currently booked. Each item uses the search travel fields and adds
`reasons`. The `/browse` page hides this block when catalog returns 503, so normal browsing remains
available while Neo4j is down.

## Ranking

For a traveler with confirmed booking history, catalog compares each upcoming candidate with every
booked travel across shared destinations, activities, and accommodations. Each matching shared field
adds the rating weight of its source travel: `rating / 5`; a booked travel without a rating uses the
neutral weight `3 / 5`. The sum ranks candidates, and matched fields become readable reasons such as
`Destination: Merzouga` or `Activity: Hiking: Dune walk`. Already-booked travels and travels whose
start date is before today are excluded. Ties use the candidate's average rating and then its start
date.

Travelers without booking history get upcoming travels ordered by average rating, then rating count
and start date. Their `reasons` arrays are empty because there is no personal history to explain.

## Event projection

PostgreSQL is authoritative. Booking writes `booking.confirmed`, `booking.cancelled`, and
`feedback.saved` records into its V4 transactional outbox alongside the booking or feedback change.
The relay sends them to durable `booking.events`; RabbitMQ confirmations control when an outbox row
is marked as published. `POST /api/bookings/republish` is ADMIN-only and writes fresh outbox events
from retained booking and feedback history so a new graph can be populated.

Catalog has separate graph queues for `travel.saved`, `travel.deleted`, `user.deleted`,
`booking.confirmed`, `booking.cancelled`, and `feedback.saved`. Failed graph messages dead-letter
through `catalog.dlx`. Search keeps its existing Elasticsearch queues; a graph retry cannot block or
dead-letter a search message. Each graph mutation and its `eventId` marker commit in one Neo4j
transaction.

Travel snapshots store all card fields on the `Travel` node. Their version guard prevents old
snapshots from replacing newer ones. Deletion leaves a tombstone. A cancellation leaves booking
state keyed by `bookingId` and removes its `BOOKED` relationship, so an out-of-order confirmation
cannot restore the booking. Deleting a user removes its graph node and leaves a tombstone that
prevents a later booking event from recreating it. Destination, activity, and accommodation nodes
are shared by normalized keys.

PostgreSQL outboxes are the change logs for the source services. Elasticsearch and Neo4j are separate
catalog projections of travel events; Neo4j also consumes user, booking, and feedback events. If
Neo4j is unavailable, graph queues retry and eventually dead-letter while catalog search continues.
The recommendations endpoint returns 503 during that outage. Before phase 2 goes live on the server,
run the app Ansible provisioning so RabbitMQ permissions and Neo4j constraints are installed.
