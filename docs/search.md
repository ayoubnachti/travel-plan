# Search and autocomplete

## Explain it in the audit

- `catalog` keeps a copy of the travels in Elasticsearch. PostgreSQL in `travel` stays the truth.
- **Search** asks Elasticsearch for the best matches in the title, the description and the four
  lists. An unfinished last word also matches titles and destinations ("sah" finds "Sahara"). The
  best match comes first, and full words beat a prefix. Only upcoming travels are shown.
- **Autocomplete** is a prefix search on the travel titles and destination names. "sah" finds
  "Sahara".
- **The copy stays in step through events.** `travel` writes `travel.saved` and `travel.deleted`
  through its outbox. `catalog` reads them. Each event has a version, so an old event never
  replaces a newer copy. A deleted travel never comes back.
- **Phase 1 travels:** `POST /api/travels/republish` (ADMIN) sends every travel again. That fills the
  index, and it repairs a wrong copy.
- **Elasticsearch down:** search answers 503 in about 1 s. `/browse` then shows the upcoming
  travels from `travel`, with a short message. `catalog` stays healthy.

## The index

One index, `travels`, one document per travel. Its id is the travel id. The mapping is explicit:

| Field | Type |
|---|---|
| `title`, `description` | text |
| `destinations.name` | text |
| `activities`, `accommodations`, `transports`: `type` and `name` | text |
| `startDate` | date (`yyyy-MM-dd`) |

The document also holds the other fields (price, capacity, dates...), which come back with each hit
to show the card. They use the same names as a travel, so one card component shows both.

`catalog` creates the index when it is missing:

- at startup, then every 10 s, until it exists (Elasticsearch may start later than `catalog`);
- before every write of a `travel.saved`. So an event that comes first never lets Elasticsearch
  guess the mapping.

Two more small indices: `travel-tombstones` (the ids of deleted travels) and
`catalog-handled-events` (the event ids already handled).

## Search: `GET /api/search/travels?q=&page=&size=`

A travel matches if one of two queries matches:

1. **Full words:** a `multi_match` query on `title` (weight 4), `destinations.name` (weight 3),
   `description`, and the type and name of activities, accommodations and transports.
2. **Unfinished last word:** a `multi_match` query of type `bool_prefix` on `title` (weight 4) and
   `destinations.name` (weight 3), at half weight. The last word of `q` counts as a prefix, so
   "sah" finds "Sahara".

- Results are sorted by score, best first. A full-word match also matches the prefix query, so its
  scores add up: "sahara" puts "Sahara sunrise" above "Saharan nights".
- A filter keeps `startDate >= today` (UTC). It runs at query time, so a travel leaves the
  results the day it starts. No update of the index is needed.
- `page` starts at 0, `size` is 20 by default.

## Autocomplete: `GET /api/search/suggest?q=`

- A `multi_match` query of type `bool_prefix` on `title` and `destinations.name`. The last word
  of `q` counts as a prefix, the other words must match whole.
- The same filter keeps upcoming travels only.
- From the best hits, `catalog` builds at most 8 suggestions, best first:
  - `TRAVEL`: the travel's title, with its id. The web app opens its detail page.
  - `DESTINATION`: a destination name that starts with `q`, once per name. The web app runs a
    search with it.
- The web app waits for a pause of 300 ms in typing before it calls. It does not call for less
  than 2 characters.
- Keyboard: in the box, ArrowDown goes to the first suggestion and ArrowUp to the last. Enter
  searches, Escape closes the list. On a suggestion, the arrows move up and down and wrap around,
  Enter chooses it, and Escape closes the list and goes back to the box.

## Bad input: 400

Every error is a ProblemDetail (`application/problem+json`). `catalog` answers 400, without calling
Elasticsearch, when:

- `q` is missing, blank, or longer than 100 characters;
- `q` is shorter than 2 characters for autocomplete;
- `page` is below 0, or `size` is below 1 or above 100;
- the page is past the first 10000 results: `(page + 1) * size` must be at most 10000. This is
  Elasticsearch's limit (`index.max_result_window`). The calculation can't overflow.

## How the copy stays in step

`catalog` reads two queues on `travel.events`: `catalog.travel-saved` and `catalog.travel-deleted`.

- **`travel.saved`:** the document is written with the event's `version` as an external version
  (`version_type=external_gte`). A lower version is ignored. The same or a higher version replaces
  the whole document. "Same" matters: republish sends the same version to repair a copy.
- **`travel.deleted`:** the travel id goes into `travel-tombstones`, then the document is deleted.
  A `travel.saved` for a tombstoned travel is ignored, even a late one with a higher version.
- **Each event once:** an event id already in `catalog-handled-events` is skipped. Handling an
  event twice is safe anyway: the same version changes nothing, and a delete stays a delete.
- **Republish:** `POST /api/travels/republish` sends a `travel.saved` for every travel, with its
  current version. Run it once after the first deploy, for the phase 1 travels.

Each message gets 1 try and 3 retries (after 1 s, 2 s and 4 s). Then it goes to its dead-letter
queue, through `catalog.dlx`: `catalog.travel-saved.dlq` or `catalog.travel-deleted.dlq`.

## When Elasticsearch is down

- Search and autocomplete answer **503** "Search is temporarily unavailable." The client timeouts
  are 1 s to connect and 2 s to read, well under the gateway's 5 s. Measured on the dev stack
  with the container stopped: 503 in about 1.0 s at first, about 0.1 s after 30 s.
- Elasticsearch is not part of `catalog`'s health. Both replicas stay healthy, and nothing else
  stops working. `travel` does not depend on `catalog`.
- On a 503 or 504 from search or autocomplete, `/browse` shows page 0 of
  `GET /api/travels/upcoming`, with the message "Search is temporarily unavailable. Showing
  upcoming travels." It shows no suggestions.
- When Elasticsearch is back and ready, search works again. `catalog` needs no restart.

### An outage longer than the retries

Events that arrive during the outage fail their retries (about 7 s) and wait in the DLQs.

- **Lost `travel.saved`:** run `POST /api/travels/republish` once Elasticsearch is back. Every travel
  is sent again, and the copies are repaired.
- **Known limit, lost `travel.deleted`:** republish does not repair it. It only sends the travels
  that still exist, so the deleted travel stays in search until its start date. Put the message
  back in its queue by hand, in the RabbitMQ management UI (as `admin`):
  1. Open the queue `catalog.travel-deleted.dlq`. Under "Get messages", choose
     "Nack message requeue true" and copy the payload.
  2. Open the queue `catalog.travel-deleted`. Under "Publish message", paste the payload and
     publish.
  3. Back on `catalog.travel-deleted.dlq`, get the message again with "Automatic ack" to remove it.

  The UI has no "Move messages" button: that needs the shovel plugin, which is not enabled.
  Handling the same event twice is safe.
