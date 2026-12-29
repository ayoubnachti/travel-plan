// Travel-Plan graph schema (ADR-008, model in docs/schema.md).
// Phase 1: schema only, no data. Phase 2: the recommendation service is the only owner.
// Applied by scripts/neo4j-schema-dev.sh (dev) and Ansible (server) on every deploy:
// every statement uses IF NOT EXISTS, so re-running changes nothing.
//
// Community Edition only has uniqueness constraints (existence and key constraints are
// Enterprise only). Each uniqueness constraint also creates the index behind it.

// Ids come from PostgreSQL (user and travel services): one node per row, never two.
CREATE CONSTRAINT user_id IF NOT EXISTS
FOR (u:User) REQUIRE u.id IS UNIQUE;

CREATE CONSTRAINT travel_id IF NOT EXISTS
FOR (t:Travel) REQUIRE t.id IS UNIQUE;

// The 3 travel fields used for recommendations are shared nodes: two travels to the same
// destination point to ONE Destination node. "key" is the normalized value (lowercase).
CREATE CONSTRAINT destination_key IF NOT EXISTS
FOR (d:Destination) REQUIRE d.key IS UNIQUE;

CREATE CONSTRAINT activity_key IF NOT EXISTS
FOR (a:Activity) REQUIRE a.key IS UNIQUE;

CREATE CONSTRAINT accommodation_key IF NOT EXISTS
FOR (a:Accommodation) REQUIRE a.key IS UNIQUE;

// Event ids guard each graph transaction against duplicate RabbitMQ deliveries.
CREATE CONSTRAINT processed_event_id IF NOT EXISTS
FOR (e:ProcessedEvent) REQUIRE e.id IS UNIQUE;

// Booking nodes retain cancellation state even after the BOOKED edge is removed.
CREATE CONSTRAINT booking_id IF NOT EXISTS
FOR (b:Booking) REQUIRE b.id IS UNIQUE;

// Deletion tombstones prevent a delayed booking event from recreating a deleted user.
CREATE CONSTRAINT deleted_user_id IF NOT EXISTS
FOR (u:DeletedUser) REQUIRE u.id IS UNIQUE;

// Recommendations only suggest travels that have not started yet.
CREATE INDEX travel_start_date IF NOT EXISTS
FOR (t:Travel) ON (t.startDate);
