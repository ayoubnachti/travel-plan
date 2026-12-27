# Search and autocomplete

`catalog` keeps an Elasticsearch copy of travels for relevance-ranked search. The `travels` index
maps title, description, destinations, activities, accommodations and transports as text. The title
and destination name fields also have completion fields for autocomplete. Search filters on
`startDate >= today` at request time, so a travel ages out without needing an index update.

`travel` writes `travel.saved` and `travel.deleted` through its transactional outbox. Catalog reads
the durable `catalog.travel-saved` and `catalog.travel-deleted` queues. A saved copy uses the event's
version with Elasticsearch `external_gte`: a lower version is ignored and the same or a higher
version replaces the complete document. Deleted ids are kept in a separate tombstone index so a late
save cannot restore a deleted travel. `POST /api/travels/republish` (ADMIN) re-sends every travel;
it fills phase 1 data and repairs copies without changing their version.

Catalog retries index creation at startup and periodically, and it does not include Elasticsearch
in its health check. Search requests have a short client timeout and return 503 when Elasticsearch
cannot answer. On 503 or gateway 504, `/browse` clears suggestions, shows upcoming travels from
`GET /api/travels/upcoming`, and displays a short fallback message. The travel service does not
depend on catalog.
