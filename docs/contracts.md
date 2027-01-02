# Let's Travel contracts

What the services and the web app promise each other in phase 2. If the ticket you need is not
merged, code against this page with mocks.

- **L2 to L7 are exact:** paths, fields and status codes as written here.
- **L8 to L12 are a first shape.** The owner makes them exact in this file, in a small PR, before
  coding.
- **To change a contract:** edit this file and every open issue it touches first, then the code.
- Anything not listed here stays as in phase 1: [auth.md](auth.md), [users-api.md](users-api.md),
  [booking-api.md](booking-api.md), [payment-api.md](payment-api.md).
- The ticket on each title says when it exists. Until then, the phase 1 behaviour stays.
- Quick view: [who can call what](#9-who-can-call-what) and [the web pages of each role](#10-web-pages).

Tickets: L1 = TP-99, L2 = TP-100, L3 = TP-101, L4 = TP-102, L5 = TP-103, L6 = TP-104, L7 = TP-105,
L8 = TP-106, L9 = TP-107, L10 = TP-108, L11 = TP-109, L12 = TP-110.

## 1. Common rules

### Who can call

- `ADMIN` includes `TRAVEL_MANAGER`, which includes `TRAVELER`.
- "Any role" means logged in, whatever the role. "Manager" means `TRAVEL_MANAGER` or `ADMIN`.
- The token still holds one role, for example `"role": "TRAVEL_MANAGER"`. Each service, and the web
  app, works out what it includes.
- The gateway checks that the token is valid. Each service checks the role and the ownership.
- Open without a token: login, refresh, logout and sign-up. Nothing else.
- A manager acts on their own travels only. Another manager's travel is 403. An `ADMIN` can act on
  all of them.
- Every route that this page doesn't open stays `ADMIN` only, the `ping` routes included.

### Data

- Ids are UUIDs. Dates are `"2027-01-10"`. Times are UTC: `"2026-12-24T10:15:30Z"`.
- "Today" is today's date in UTC.
- Money is in EUR, as a JSON number with at most 2 decimals. `499.00` can arrive as `499` or
  `499.0`: the web app formats it. Java uses a decimal type, never a floating point one.
- A page is the phase 1 users page:
  `{"content": [], "page": 0, "size": 20, "totalElements": 0, "totalPages": 0}`.
  `page` starts at 0. `size` is 1 to 100, default 20.
- Unknown fields in a request or an event are ignored. Fields can be added later. Never rename or
  remove one.

### The 3-day rule

Days left = `startDate` minus today. A traveler can subscribe or cancel when **days left is 3 or
more**. For a travel that starts on January 10, the last day is January 7.

### Errors

Every error is `application/problem+json` (ADR-020). The web app shows `detail`. The status is the
contract, the text is not.

```json
{ "type": "about:blank", "title": "Conflict", "status": 409, "detail": "This travel is full (capacity 10)." }
```

- **400** invalid body, id or parameter
- **401** no token, or an invalid or expired one
- **402** the payment was refused (new in L7, used only for that)
- **403** wrong role, or not the owner
- **404** not found
- **409** a rule says no
- **503** another service, or PayPal, did not answer. The endpoint says what changed, if anything
- **504** the gateway waited 5 seconds. It can come from any route

401, 503 and 504 are possible everywhere, so the endpoints below list 503 only when it has a special
meaning. 403 is listed when it depends on more than the role.

### Internal routes

`/internal/**` is for calls between services. The gateway never routes it. The caller forwards the
user's token, and the service still refuses a call without a valid one.

### Gateway routes (all added in L3)

- `booking`: `/api/bookings/**` (exists), `/api/feedback/**`, `/api/reports/**`, `/api/stats/**`
- `catalog`: `/api/search/**`, `/api/recommendations/**`
- `payment`: `/api/payments/**` (exists), `/api/payment-methods/**` (exists)
- `user` and `travel`: no change

## 2. Accounts (`user`)

### POST /api/auth/register (L1)

Sign up. Open, no token. The new account is always a `TRAVELER`: a `role` in the body is ignored.

```json
{ "username": "salma", "email": "salma@example.com", "fullName": "Salma Idrissi", "password": "at least 12 characters" }
```

Same field rules as the admin's create ([users-api.md](users-api.md#fields)).

**201**: the user is logged in. Same body and same refresh cookie as login:

```json
{ "accessToken": "eyJ...", "tokenType": "Bearer", "expiresIn": 900 }
```

Errors: **400** invalid field. **409** username or email already used.

### GET /api/users/me (L1)

Who am I. Any role. Same body as phase 1.

```json
{ "id": "7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e", "username": "salma", "role": "TRAVELER" }
```

### GET /api/users/names?ids=id1,id2 (L1)

Names to show next to ids: a travel's manager, a subscriber. Any role. 1 to 50 ids. For more, send
several calls.

**200**: a list, in no fixed order. An unknown or deleted id is left out, so it is never a 404. No
email and no username.

```json
[
  { "id": "7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e", "fullName": "Salma Idrissi", "role": "TRAVELER" }
]
```

Errors: **400** no id, more than 50 ids, or an id that is not a UUID.

### Unchanged

List, create, read, update and delete under `/api/users` stay `ADMIN` only.

## 3. Travels (`travel`)

### A travel

`price` is new in L4. Everything else is phase 1.

```json
{
  "id": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10",
  "title": "Desert week",
  "description": "Seven days around Merzouga.",
  "startDate": "2027-01-10",
  "endDate": "2027-01-16",
  "durationDays": 7,
  "capacity": 12,
  "price": 499.00,
  "managerId": "c1a5d7f0-2b3c-4d5e-8f90-a1b2c3d4e5f6",
  "version": 3,
  "destinations": [{ "id": "0a1b2c3d-0000-4000-8000-000000000001", "name": "Merzouga" }],
  "activities": [{ "id": "0a1b2c3d-0000-4000-8000-000000000002", "type": "Hiking", "name": "Dune walk" }],
  "accommodations": [{ "id": "0a1b2c3d-0000-4000-8000-000000000003", "type": "Camp", "name": "Erg Chebbi camp" }],
  "transports": [{ "id": "0a1b2c3d-0000-4000-8000-000000000004", "type": "Bus", "name": "Coach from Fes" }]
}
```

- `price` is 0 to 100000. **0 means free**, and no payment is asked. Travels created in phase 1 get 0.
- `version` goes up on **every** saved change, also when only the destinations, activities,
  accommodations or transports change. Events depend on it (section 7), so L4 tests this case.

### GET /api/travels and GET /api/travels/{id} (L1)

Any role. Same answers as phase 1: the list is not paged and also holds past travels.
`?managerId=` filters on one manager: this is the manager's own list.

Errors: **400** bad id. **404** unknown travel (by id only).

### GET /api/travels/upcoming?page=&size= (L4)

The browse page, and the fallback when search is down. Any role.

**200**: a page of travels that start today or later, soonest first. Travels inside the 3 days are
in the list: the web app shows that subscribing is closed.

Errors: **400** bad `page` or `size`.

### POST /api/travels (L4)

Manager. Same body as phase 1 plus `price` (required).

```json
{
  "title": "Desert week",
  "description": "Seven days around Merzouga.",
  "startDate": "2027-01-10",
  "endDate": "2027-01-16",
  "capacity": 12,
  "price": 499.00,
  "managerId": "c1a5d7f0-2b3c-4d5e-8f90-a1b2c3d4e5f6",
  "destinations": [{ "name": "Merzouga" }],
  "activities": [{ "type": "Hiking", "name": "Dune walk" }],
  "accommodations": [{ "type": "Camp", "name": "Erg Chebbi camp" }],
  "transports": [{ "type": "Bus", "name": "Coach from Fes" }]
}
```

- A `TRAVEL_MANAGER` can leave `managerId` out: the travel is theirs. Another id is 403.
- An `ADMIN` must send `managerId`, the id of a `TRAVEL_MANAGER`.

**201**: the travel.

Errors: **400** invalid field, or an `ADMIN` without `managerId`. **403** `managerId` is someone
else. **404** unknown manager. **409** that user is not a `TRAVEL_MANAGER`.

### PUT /api/travels/{id} (L4)

The travel's manager, or `ADMIN`. Same body as create, plus `version` (required).

- A `TRAVEL_MANAGER` can leave `managerId` out. Giving the travel to someone else is 403.
- A new price changes nothing for people who already paid.

**200**: the travel, with its new `version`.

Errors: **400**. **403** not your travel. **404**. **409** someone else changed it first: reload. Also
409 when the new manager is not a `TRAVEL_MANAGER`.

### DELETE /api/travels/{id} (L4, the booking rule in L5)

The travel's manager, or `ADMIN`. **204**.

Errors: **403** not your travel. **404**. **409** (L5) the travel has a `CONFIRMED` or `PENDING`
booking, past or upcoming. **503** (L5) `booking` did not answer: nothing is deleted.

`PENDING` counts too, because money may have moved. Removing that booking first unblocks the delete.

### POST /api/travels/republish (L4)

`ADMIN`. Sends `travel.saved` again for every travel. It repairs the copies in `booking` and
`catalog`, and fills them for travels created in phase 1.

**202**: `{ "published": 42 }`

### POST /api/travels/reassign

Still `ADMIN` only, same body and answer. New in L4: one `travel.saved` for each travel moved.

## 4. Subscriptions (`booking`)

### A booking

The four phase 1 fields stay. The others are new in L5.

```json
{
  "id": "9d2f6c1a-5b7e-4c3d-9e8f-102938475665",
  "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10",
  "userId": "7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e",
  "createdAt": "2026-12-24T10:15:30Z",
  "status": "CONFIRMED",
  "amountPaid": 499.00,
  "paidWith": "PAYPAL",
  "paymentId": "5e4d3c2b-1a09-4876-9543-210fedcba987",
  "cancelledAt": null
}
```

- `status`: `PENDING` (the payment's result is not known yet), `CONFIRMED` or `CANCELLED`.
- `amountPaid`: 0 when the travel is free, when an admin added the traveler, and while `PENDING`.
  It stays after a cancel.
- `paidWith`: `PAYPAL`, `CARD`, or `null` when nothing was paid.
- `paymentId`: `null` without a payment. My trips needs it to finish a `PENDING` booking after the
  page was closed.
- `userId` is `null` when the user was deleted. The web app shows "Deleted user".
- `PENDING` and `CONFIRMED` are **active**: they take a place. A user has at most one active booking
  per travel, and can subscribe again after cancelling.

### POST /api/bookings (L5, payment in L7)

**Subscribe myself.** Any role.

```json
{ "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10", "paymentId": "5e4d3c2b-1a09-4876-9543-210fedcba987" }
```

- `paymentId` comes from `POST /api/payments` (section 5), after the traveler approved it. Leave it
  out when the travel is free.
- In L5 there is no `paymentId` yet: every subscription is confirmed at once.

**Add a traveler.** `ADMIN` only, as in phase 1. No payment, and the 3-day rule does not apply.

```json
{ "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10", "userId": "7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e" }
```

Answers, each with the booking:

- **201** `CONFIRMED`, with a `Location` header.
- **202** `PENDING`: the payment service or PayPal did not answer. The place is kept. The web app
  sends **the same request again** to finish.
- **200** the same `paymentId` was sent again and the booking is now `CONFIRMED`. Nobody pays twice.

When a `PENDING` booking already has this `paymentId`, the call only finishes the payment. It does not
check the price, the date or the places again, because the money may already be taken.

Errors, in the order they are checked:

- **400** invalid body, or `userId` and `paymentId` together.
- **403** `userId` sent by someone who is not `ADMIN`.
- **404** unknown travel or user, or a `paymentId` that does not exist or is not yours.
- **409** one of these:
  - you manage this travel (subscribe myself only);
  - fewer than 3 days left (subscribe myself only);
  - the travel has started;
  - the added user is not a `TRAVELER`;
  - already subscribed;
  - the travel is full;
  - the travel is not free and `paymentId` is missing;
  - the payment is for another travel, was already used, was not approved, or its amount is not the
    current price.
- **402** the payment was refused. The place is free again and no booking is left. Start again with a
  new payment.
- **503** `travel` or `user` did not answer. No booking was made.

A 409 or a 402 never takes money.

### GET /api/bookings/places?travelId= (L5)

Places left, for the detail page. Any role. `PENDING` bookings count as taken.

**200**: `{ "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10", "capacity": 12, "placesLeft": 4 }`

`placesLeft` is never below 0. It is a hint: the real check is in `POST /api/bookings`.

Errors: **400**. **404** unknown travel.

### GET /api/bookings/me (L5)

My trips. Any role. All my bookings, whatever the status, latest departure first. Not paged.

**200**: a list of bookings with two more fields.

```json
[
  {
    "id": "9d2f6c1a-5b7e-4c3d-9e8f-102938475665",
    "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10",
    "userId": "7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e",
    "createdAt": "2026-12-24T10:15:30Z",
    "status": "CONFIRMED",
    "amountPaid": 499.00,
    "paidWith": "PAYPAL",
    "paymentId": "5e4d3c2b-1a09-4876-9543-210fedcba987",
    "cancelledAt": null,
    "canCancel": true,
    "travel": {
      "title": "Desert week",
      "startDate": "2027-01-10",
      "endDate": "2027-01-16",
      "managerId": "c1a5d7f0-2b3c-4d5e-8f90-a1b2c3d4e5f6"
    }
  }
]
```

`canCancel` already applies the 3-day rule. The web app does not compute it again.

`travel` is `null` and `canCancel` is `false` when booking has no copy of the travel yet. A republish
fills it.

### GET /api/bookings?travelId= (L5)

The subscriber list. The travel's manager, or `ADMIN`.

**200**: a list of active bookings, oldest first. Names come from `GET /api/users/names`.

Errors: **400**. **403** not your travel. **404** unknown travel, for a `TRAVEL_MANAGER`. An `ADMIN`
gets an empty list, as in phase 1.

### GET /api/bookings/{id} (L5)

The subscriber, the travel's manager, or `ADMIN`. **200**: the booking.

Errors: **400**. **403**. **404**.

### DELETE /api/bookings/{id} (L5, refund in L7)

Unsubscribe. The booking becomes `CANCELLED` and the place is free. The row stays.

- **The subscriber:** 3 or more days left.
- **The travel's manager, or `ADMIN`:** until the travel has started (a travel that starts today has
  not started yet, as in phase 1).
- **A paid booking is always refunded in full**, whoever cancels it.

**204**. Sending it again is also 204, and refunds once.

Errors: **400**. **403** not yours. **404**. **409** too late. **503** (L7) the refund did not go
through: the booking has not changed. Send the same request again.

### GET /internal/bookings/active?travelId= (L5)

`travel` asks before a delete. **200**: `{ "active": 3 }`. 0 for an unknown travel.

## 5. Payments (`payment`, L7)

### The flow

1. The web app calls `POST /api/payments`. `payment` reads the price from `travel` and creates the
   PayPal order.
2. The traveler approves in PayPal's window or types a card in PayPal's form. No money has moved, and
   card numbers never reach our servers.
3. The web app calls `POST /api/bookings` with the `paymentId`. `booking` takes the place, then asks
   `payment` to capture the money.

PayPal processes both `PAYPAL` and `CARD`, with one account and the same keys.

### GET /api/payments/config

What the pay screen needs. Any role.

```json
{ "clientId": "PayPal's public client id", "currency": "EUR", "methods": ["PAYPAL", "CARD"] }
```

`methods` lists what the admin has switched on. Empty means paying is off.

### POST /api/payments

Any role.

```json
{ "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10", "method": "CARD" }
```

**201**:

```json
{
  "id": "5e4d3c2b-1a09-4876-9543-210fedcba987",
  "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10",
  "method": "CARD",
  "amount": 499.00,
  "currency": "EUR",
  "paypalOrderId": "5O190127TN364715T"
}
```

The amount never comes from the browser. Places are not checked here.

Errors: **400** `method` is not `PAYPAL` or `CARD`. **404** unknown travel. **409** the travel is
free, the method is off, or fewer than 3 days are left. **503** `travel` or PayPal did not answer.

### Payment methods (phase 1 API)

Still `ADMIN` only. `provider` accepts one more value, `CARD`: `available` is `true`, and its
`enabled` switch is separate from PayPal's. Deleting a method that has payments is 409.

### POST /internal/payments/{id}/capture

`booking` only. `amount` is the travel's price when the place was taken.

```json
{
  "bookingId": "9d2f6c1a-5b7e-4c3d-9e8f-102938475665",
  "userId": "7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e",
  "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10",
  "amount": 499.00
}
```

**200**: `{ "status": "CAPTURED", "amount": 499.00, "paidWith": "CARD" }`. `paidWith` is what PayPal
says was used.

- Sent again for the same booking: same 200, and the money is taken once.
- **402** PayPal refused. This payment can't be used again.
- **404** unknown payment, or not this user's.
- **409** another travel, another amount, already used by another booking, or not approved.
- **503** PayPal did not answer: the result is not known. `booking` stays `PENDING`.

`booking` treats its own timeout like a 503. It must answer the web app before the gateway's
5 seconds.

PayPal remembers a request id for 6 hours
([capture reference](https://docs.paypal.ai/reference/api/rest/orders/capture-payment-for-order.md)).
A `PENDING` booking can be older, so a repeated capture first reads the order's state at PayPal.

### POST /internal/payments/{id}/refund

`booking` only. `booking` has already checked who can cancel.

```json
{ "bookingId": "9d2f6c1a-5b7e-4c3d-9e8f-102938475665" }
```

**200**: `{ "status": "REFUNDED", "amount": 499.00 }`, or `{ "status": "CLOSED", "amount": 0 }` when
the money was never captured (a `PENDING` booking). A closed payment can't be captured later.

Sent again: same 200, and the money goes back once. Errors: **404**. **409** used by another booking.
**503** PayPal did not answer: send it again.

## 6. Search (`catalog`, L6)

### GET /api/search/travels?q=&page=&size=

Any role. `q` is 1 to 100 characters. Searches the title, description, destinations, activities,
accommodations and transports.

**200**: a page, best match first, upcoming travels only. Field names are the same as in a travel, so
one card component shows both.

```json
{
  "content": [
    {
      "id": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10",
      "title": "Desert week",
      "description": "Seven days around Merzouga.",
      "startDate": "2027-01-10",
      "endDate": "2027-01-16",
      "durationDays": 7,
      "capacity": 12,
      "price": 499.00,
      "managerId": "c1a5d7f0-2b3c-4d5e-8f90-a1b2c3d4e5f6",
      "destinations": [{ "name": "Merzouga" }],
      "activities": [{ "type": "Hiking", "name": "Dune walk" }],
      "accommodations": [{ "type": "Camp", "name": "Erg Chebbi camp" }],
      "transports": [{ "type": "Bus", "name": "Coach from Fes" }]
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

Errors: **400** `q` is missing, blank or too long, or a bad `page` or `size`. Also 400 for a page
past the first 10000 results: `(page + 1) * size` must be at most 10000 (Elasticsearch's limit).
**503** search is down.

### GET /api/search/suggest?q=

Autocomplete. Any role. `q` is 2 to 100 characters. The web app waits for a short pause in typing
before it calls.

**200**: at most 8 suggestions, best first.

```json
[
  { "type": "TRAVEL", "text": "Desert week", "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10" },
  { "type": "DESTINATION", "text": "Merzouga", "travelId": null }
]
```

A `TRAVEL` opens its detail page. A `DESTINATION` runs a search with its text.

Errors: **400**. **503** search is down.

### When search is down

On 503 or 504 from `/api/search/**`, the web app shows `GET /api/travels/upcoming` with a short
message, and no suggestions. `travel` does not depend on `catalog`.

## 7. Events

### Rules for every event

- **Exchanges:** `travel.events`, `user.events` and `booking.events` (new). Topic, durable. The
  routing key is the event's name.
- **Queues:** `<reader>.<event>`, with a dash for the dot: `booking.travel-saved`,
  `catalog.travel-saved`. Failed messages go to `<queue>.dlq` through `<reader>.dlx`.
- **Sending:** through the outbox, in the same transaction as the change. Properties as in phase 1
  ([travel-events.md](travel-events.md#traveldeleted-contract)).
- **Reading:** a message can come twice, late, or in the wrong order. Handle each `eventId` once.

### travel.saved (from `travel`, L4)

Read by `booking` (L5) and `catalog` (L6, L9). Sent on create, update, reassign and republish. It
holds the full travel.

```json
{
  "eventId": "b7a1c2d3-4e5f-4a6b-8c7d-9e0f1a2b3c4d",
  "occurredAt": "2026-12-23T09:00:00Z",
  "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10",
  "version": 3,
  "title": "Desert week",
  "description": "Seven days around Merzouga.",
  "startDate": "2027-01-10",
  "endDate": "2027-01-16",
  "durationDays": 7,
  "capacity": 12,
  "price": 499.00,
  "managerId": "c1a5d7f0-2b3c-4d5e-8f90-a1b2c3d4e5f6",
  "destinations": [{ "name": "Merzouga" }],
  "activities": [{ "type": "Hiking", "name": "Dune walk" }],
  "accommodations": [{ "type": "Camp", "name": "Erg Chebbi camp" }],
  "transports": [{ "type": "Bus", "name": "Coach from Fes" }]
}
```

- **L4 also creates the queue `booking.travel-saved`**, in `booking`, with no reader yet. Without a
  queue, RabbitMQ returns the message and the outbox sends it again every minute. The messages wait in
  the queue until L5 reads them.
- `description` can be `null`. The four lists can be empty, never `null`.
- **Lower version** than the copy: ignore it. **Same or higher:** replace the whole copy. "Same"
  matters: a republish sends the same version to repair a wrong copy.
- **Deleted wins:** after `travel.deleted`, ignore any `travel.saved` for that travel. The reader has
  to remember the deleted id.

### travel.deleted (exists)

Read by `booking` and, from L6, `catalog`. No change in the body.

```json
{ "eventId": "c8b2d3e4-5f60-4b7c-9d8e-0f1a2b3c4d5e", "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10", "occurredAt": "2026-12-23T09:00:00Z" }
```

From L5, only `CANCELLED` bookings can be left for a deleted travel. `booking` keeps them for My trips.

### user.deleted (exists)

Read by `booking` and, from L9, `catalog`. No change in the body.

```json
{ "eventId": "d9c3e4f5-6071-4c8d-8e9f-1a2b3c4d5e6f", "userId": "7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e", "occurredAt": "2026-12-23T09:00:00Z" }
```

From L5, `booking` cancels the user's upcoming bookings **without a refund** and frees the places.
It keeps all the user's bookings with `userId` set to `null`. `catalog` removes the user.

### booking.confirmed and booking.cancelled (from `booking`, L9)

Read by `catalog`. Same body for both. `booking.cancelled` is sent only for a booking that was
confirmed.

```json
{
  "eventId": "ead4f506-7182-4d9e-9fa0-2b3c4d5e6f70",
  "occurredAt": "2026-12-24T10:15:31Z",
  "bookingId": "9d2f6c1a-5b7e-4c3d-9e8f-102938475665",
  "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10",
  "userId": "7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e"
}
```

**Cancelled wins** for the same `bookingId`. Subscribing again makes a new `bookingId`.

### feedback.saved (from `booking`, L9)

Read by `catalog`. A feedback never changes, so there is no version.

```json
{
  "eventId": "fbe50617-8293-4eaf-80b1-3c4d5e6f7081",
  "occurredAt": "2027-01-18T08:00:00Z",
  "feedbackId": "a1b2c3d4-e5f6-4789-8abc-def012345678",
  "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10",
  "userId": "7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e",
  "rating": 5
}
```

## 8. First shape of L8 to L12

Paths and access are set, because the gateway routes are made in L3. Fields can still change.

### Feedback and reports (`booking`, L8)

- `POST /api/feedback`: any role. `{ "travelId": UUID, "rating": 1 to 5, "comment": string or null }`.
  Comment is optional and at most 2000 characters. **201** returns `{ "id", "travelId", "userId",
  "rating", "comment", "createdAt" }`. The caller needs a confirmed booking for this travel and
  the travel must have ended. **409** when either condition fails, or the caller has already rated it.
- `GET /api/feedback?travelId=` or `?managerId=`: any role. Exactly one filter at a time. A page of
  `{ "id", "travelId", "userId", "rating", "comment", "createdAt", "travelTitle", "userName" }`,
  newest first. A deleted user's `userName` is null. Without a filter, `ADMIN` only; other roles get
  **403**. `page` and `size`
  follow the common page rules.
- `POST /api/reports`: any role. `{ "targetType": "TRAVEL" | "MANAGER" | "TRAVELER", "targetId": UUID,
  "reason": string }`. Reason is required, 1 to 2000 characters. **201** returns `{ "id", "reporterId",
  "targetType", "targetId", "reason", "createdAt" }`. **409** when the same person already reported
  the same target or the target has the wrong role. A person cannot report themself (**400**). An unknown
  target returns **404**. Travel targets must exist as a non-deleted travel copy; manager and traveler
  targets are looked up through `GET /api/users/names?ids=` and must have the matching role.
- `GET /api/reports`: `ADMIN`. A page of `{ "id", "reporterId", "targetType", "targetId", "reason",
  "createdAt", "travelTitle", "reporterName", "targetName" }`, newest first. `page` and `size` follow
  the common page rules. For a travel target, `travelTitle` and `targetName` contain its title. For
  MANAGER or TRAVELER targets, `targetName` is the user's name. Deleted users have null `reporterName`
  and a `targetName` fallback of `Deleted user`.

### Statistics (`booking`)

- `GET /api/stats/managers/{id}` (L8): the manager page. Any role. `{ "travelCount", "travelerCount",
  "averageRating", "ratingCount", "reportCount" }`. `travelerCount` counts distinct users with
  CONFIRMED bookings only. Counts use the booking service's travel and feedback copies. No income.
- `GET /api/stats/travelers/{id}` (L8): the traveler profile. That traveler, a manager who has them on
  a travel, or `ADMIN`. `{ "pastTrips": [{ "travelId", "title", "startDate", "endDate" }],
  "cancellations", "feedback": [{ "id", "travelId", "rating", "comment", "createdAt" }],
  "reports": [{ "id", "reporterId", "targetType", "targetId", "reason", "createdAt",
  "travelTitle", "reporterName", "targetName" }], "preferredPaymentMethod" }`. The `reports` field is
  returned only to `ADMIN` and to the traveler themself; it is omitted for managers. Managers can view
  profiles only when the traveler has a pending or confirmed booking on one of their travels. Past trips
  are confirmed bookings whose copied end date is before today;
  the preferred method is the most used non-null payment method, or null when there is none.
- `GET /api/stats/managers/me` (L10): the caller's own dashboard. `TRAVEL_MANAGER` or `ADMIN` (an
  admin gets their own numbers, usually zeros); `TRAVELER` **403**. Fields (TP-108,
  `DashboardModels.ManagerDashboard`):
  - `totalIncome`: the sum of the 12 `monthlyIncome` values.
  - `monthlyIncome`: always 12 `{ "month": "YYYY-MM", "income" }`, oldest first, the current UTC month
    last, `0.00` for a month without income.
  - `travelCount`: the caller's travels that are not deleted (the length of `travels`).
  - `travelerCount`: distinct users with a `CONFIRMED` booking on those travels (deleted users left out).
  - `travels`: `[{ "travelId", "title", "startDate", "endDate", "income", "averageRating",
    "ratingCount" }]`, latest start first. `income` covers the same 12 months; `averageRating` has 2
    decimals, or is `null` without ratings.

  ```json
  {
    "totalIncome": 350.00,
    "monthlyIncome": [
      { "month": "2026-02", "income": 0.00 },
      { "month": "2026-12", "income": 100.00 },
      { "month": "2027-01", "income": 250.00 }
    ],
    "travelCount": 2,
    "travelerCount": 2,
    "travels": [
      { "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10", "title": "Desert week",
        "startDate": "2027-03-10", "endDate": "2027-03-16", "income": 200.00,
        "averageRating": null, "ratingCount": 0 },
      { "travelId": "8a4e2b90-7c1d-4e3f-9a5b-6c7d8e9f0a1b", "title": "Atlas Mountains",
        "startDate": "2026-12-20", "endDate": "2027-01-05", "income": 150.00,
        "averageRating": 4.5, "ratingCount": 2 }
    ]
  }
  ```

  (`monthlyIncome` is shortened here: the answer always has 12 entries.)
- `GET /api/stats/admin` (L10): the admin's dashboard. `ADMIN`; others **403**. Fields
  (`DashboardModels.AdminDashboard`):
  - `monthlyIncome`: 12 months of every manager's income, as above.
  - `travelCount`: all travels that are not deleted.
  - `managers`: `[{ "managerId", "score", "income", "completedTrips", "averageRating", "ratingCount",
    "reportCount", "travelCount" }]`, one per manager with at least one travel that is not deleted,
    best `score` first (same score: higher `income`, then `managerId`). The score rule:
    [booking-api.md](booking-api.md#manager-score).
  - `topTravels`: at most 5 `[{ "travelId", "title", "managerId", "income", "averageRating",
    "ratingCount" }]`, highest 12-month income first; travels without income are left out.
  - `recentTravels`: at most 10 `[{ "travelId", "title", "managerId", "startDate", "endDate" }]`,
    latest start first.

  ```json
  {
    "monthlyIncome": [
      { "month": "2026-02", "income": 0.00 },
      { "month": "2027-01", "income": 650.00 }
    ],
    "travelCount": 5,
    "managers": [
      { "managerId": "c1a5d7f0-2b3c-4d5e-8f90-a1b2c3d4e5f6", "score": 85.0, "income": 350.00,
        "completedTrips": 1, "averageRating": 4.5, "ratingCount": 2, "reportCount": 1, "travelCount": 2 }
    ],
    "topTravels": [
      { "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10", "title": "Desert week",
        "managerId": "c1a5d7f0-2b3c-4d5e-8f90-a1b2c3d4e5f6", "income": 200.00,
        "averageRating": null, "ratingCount": 0 }
    ],
    "recentTravels": [
      { "travelId": "3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10", "title": "Desert week",
        "managerId": "c1a5d7f0-2b3c-4d5e-8f90-a1b2c3d4e5f6", "startDate": "2027-03-10",
        "endDate": "2027-03-16" }
    ]
  }
  ```

  Income in both: `amount_paid` of `CONFIRMED` bookings created in the 12 months, on travels that are
  not deleted. A cancelled booking does not count ([booking-api.md](booking-api.md#statistics-tp-108)).

### Recommendations (`catalog`, L9)

- `GET /api/recommendations`: any role. A list of at most 10 travels, with the same fields as a search
  result, plus `reasons`, for example `["Destination: Merzouga", "Activity: Hiking"]`. A new user gets
  the top-rated travels with empty `reasons`. 503 when Neo4j is down: the web app hides the block.
- `POST /api/bookings/republish` (`booking`): `ADMIN`. Sends the booking and feedback events again.
  202 `{ "published": 120 }`.

### Privacy (`user`, L12)

- `DELETE /api/users/me`: any role. 204, and the refresh cookie is cleared. 409 for the last `ADMIN`,
  or for a manager who still has travels. The phase 1 rule stays: an admin can't delete their own
  account with `DELETE /api/users/{id}`.
- `GET /api/users/me/export`: any role. The account's own data as JSON. First to be cut if we slip.

L11 adds no endpoint and no event.

## 9. Who can call what

The whole API on one page. The sections above have the details. If they disagree, fix both.

- **yes:** allowed. **no:** 403. **own:** only on their own data, and 403 on someone else's.
- "Own" for a manager means their own travels, and the bookings on them. A manager is also a traveler,
  so their own bookings count too.
- "Open" in the Traveler, Manager and Admin columns means that no token is needed.
- Ticket: when the route exists or opens to that role. "Phase 1" means nothing changes.

### Accounts (`user`)

| Endpoint | Traveler | Manager | Admin | Ticket |
|---|---|---|---|---|
| `POST /api/auth/register` | open | open | open | L1 |
| `POST /api/auth/login` | open | open | open | Phase 1 |
| `POST /api/auth/refresh` | open | open | open | Phase 1 |
| `POST /api/auth/logout` | open | open | open | Phase 1 |
| `GET /api/users/me` | yes | yes | yes | L1 |
| `GET /api/users/names` | yes | yes | yes | L1 |
| `GET /api/users` | no | no | yes | Phase 1 |
| `POST /api/users` | no | no | yes | Phase 1 |
| `GET /api/users/{id}` | no | no | yes | Phase 1 |
| `PUT /api/users/{id}` | no | no | yes | Phase 1 |
| `DELETE /api/users/{id}` | no | no | yes | Phase 1 |
| `DELETE /api/users/me` | yes | yes | yes | L12 |
| `GET /api/users/me/export` | yes | yes | yes | L12 |

### Travels (`travel`)

| Endpoint | Traveler | Manager | Admin | Ticket |
|---|---|---|---|---|
| `GET /api/travels` | yes | yes | yes | L1 |
| `GET /api/travels/{id}` | yes | yes | yes | L1 |
| `GET /api/travels/upcoming` | yes | yes | yes | L4 |
| `POST /api/travels` | no | own | yes | L4 |
| `PUT /api/travels/{id}` | no | own | yes | L4 |
| `DELETE /api/travels/{id}` | no | own | yes | L4 |
| `POST /api/travels/reassign` | no | no | yes | Phase 1 |
| `POST /api/travels/republish` | no | no | yes | L4 |

### Subscriptions, feedback, reports, statistics (`booking`)

| Endpoint | Traveler | Manager | Admin | Ticket |
|---|---|---|---|---|
| `POST /api/bookings` (subscribe myself) | yes | yes, not on their own travel | yes | L5 |
| `POST /api/bookings` (add a traveler, with `userId`) | no | no | yes | Phase 1 |
| `GET /api/bookings/me` | yes | yes | yes | L5 |
| `GET /api/bookings/places` | yes | yes | yes | L5 |
| `GET /api/bookings` (subscriber list) | no | own | yes | L5 |
| `GET /api/bookings/{id}` | own | own | yes | L5 |
| `DELETE /api/bookings/{id}` | own, 3 or more days left | own | yes | L5 |
| `POST /api/bookings/republish` | no | no | yes | L9 |
| `POST /api/feedback` | own trips | own trips | own trips | L8 |
| `GET /api/feedback` (with a filter) | yes | yes | yes | L8 |
| `GET /api/feedback` (everything) | no | no | yes | L8 |
| `POST /api/reports` | yes | yes | yes | L8 |
| `GET /api/reports` | no | no | yes | L8 |
| `GET /api/stats/managers/{id}` | yes | yes | yes | L8 |
| `GET /api/stats/travelers/{id}` | own | own, and their subscribers | yes | L8 |
| `GET /api/stats/managers/me` | no | yes | yes | L10 |
| `GET /api/stats/admin` | no | no | yes | L10 |

### Payments (`payment`)

| Endpoint | Traveler | Manager | Admin | Ticket |
|---|---|---|---|---|
| `GET /api/payments/config` | yes | yes | yes | L7 |
| `POST /api/payments` | yes | yes | yes | L7 |
| `GET /api/payment-methods` | no | no | yes | Phase 1 |
| `POST /api/payment-methods` | no | no | yes | Phase 1 |
| `GET /api/payment-methods/{id}` | no | no | yes | Phase 1 |
| `PUT /api/payment-methods/{id}` | no | no | yes | Phase 1 |
| `DELETE /api/payment-methods/{id}` | no | no | yes | Phase 1 |

### Search and recommendations (`catalog`)

| Endpoint | Traveler | Manager | Admin | Ticket |
|---|---|---|---|---|
| `GET /api/search/travels` | yes | yes | yes | L6 |
| `GET /api/search/suggest` | yes | yes | yes | L6 |
| `GET /api/recommendations` | yes | yes | yes | L9 |

### Not for a browser

| Endpoint | Who | Ticket |
|---|---|---|
| `GET /api/{users,travels,bookings,payment-methods}/ping` | `ADMIN`, load-balancing check | Phase 1 |
| `GET /.well-known/jwks.json` | the gateway and the services, inside the Docker network | Phase 1 |
| `GET /internal/bookings/active` | `travel` | L5 |
| `POST /internal/payments/{id}/capture` | `booking` | L7 |
| `POST /internal/payments/{id}/refund` | `booking` | L7 |

## 10. Web pages

One Angular app for the three roles. The phase 1 paths stay. Hiding a page or a button is only for
comfort: the API is what refuses.

### Pages and who sees them

"Own" means the page opens, and shows only that person's data.

| Page | Path | Traveler | Manager | Admin | Ticket |
|---|---|---|---|---|---|
| Login | `/login` | open | open | open | Phase 1 |
| Sign up | `/register` | open | open | open | L2 |
| Privacy notice | `/privacy` | open | open | open | L12 |
| Browse and search | `/browse` | yes | yes | yes | L4 |
| Travel details | `/browse/:id` | yes | yes | yes | L4 |
| My trips | `/my-trips` | yes | yes | yes | L5 |
| My profile | `/profile` | yes | yes | yes | L8 |
| Manager page | `/managers/:id` | yes | yes | yes | L8 |
| Dashboard | `/dashboard` | no | own | yes | L10 |
| Manage travels | `/travels` | no | own | yes | L4 |
| Subscribers of a travel | `/travelers` | no | own | yes | L5 |
| Traveler profile | `/travelers/:id` | no | their subscribers | yes | L8 |
| Feedback | `/feedback` | no | own | yes | L8 |
| Reports | `/reports` | no | no | yes | L8 |
| Users | `/users` | no | no | yes | Phase 1 |
| Payment methods | `/payment-methods` | no | no | yes | Phase 1 |

### What is on each page

| Page | What it shows and does | Main calls |
|---|---|---|
| Sign up | The form. Then the user is logged in and lands on Browse | `POST /api/auth/register` |
| Browse and search | Travel cards. Search box with suggestions (L6). "Recommended for you" (L9) | `GET /api/travels/upcoming`, `GET /api/search/travels`, `GET /api/search/suggest`, `GET /api/recommendations` |
| Travel details | All fields, price, manager's name with a link. Places left and Subscribe (L5). Pay with PayPal or card (L7). Ratings and Report (L8) | `GET /api/travels/{id}`, `GET /api/users/names`, `GET /api/bookings/places`, `POST /api/bookings`, `GET /api/payments/config`, `POST /api/payments`, `GET /api/feedback`, `POST /api/reports` |
| My trips | Upcoming, past and cancelled trips. Cancel. "Finish payment" on a `PENDING` trip (L7). Rate a past trip (L8) | `GET /api/bookings/me`, `DELETE /api/bookings/{id}`, `POST /api/bookings`, `POST /api/feedback` |
| My profile | Past trips, cancellations, feedback, reports, preferred payment method. Delete my account and export my data (L12) | `GET /api/stats/travelers/{id}` with my id, `DELETE /api/users/me`, `GET /api/users/me/export` |
| Manager page | Number of travels and travelers, ratings, number of reports. Report this manager | `GET /api/stats/managers/{id}`, `GET /api/feedback`, `POST /api/reports` |
| Dashboard, manager | Income, trips, travelers, ratings per travel | `GET /api/stats/managers/me` |
| Dashboard, admin | Income per month, top managers, top travels, number of organized travels | `GET /api/stats/admin` |
| Manage travels | List, create, edit, delete, past travels included. The admin picks the manager; a manager does not see that field | `/api/travels` (read and write) |
| Subscribers of a travel | Pick a travel, see names, remove someone, open a profile. Only the admin sees "Add traveler", usernames and emails | `GET /api/bookings`, `GET /api/users/names`, `DELETE /api/bookings/{id}`, `POST /api/bookings` (admin), `GET /api/users` (admin) |
| Traveler profile | Same content as My profile, read only. Report this traveler | `GET /api/stats/travelers/{id}`, `POST /api/reports` |
| Feedback | A manager: ratings on their travels. The admin: all of them | `GET /api/feedback` |
| Reports | All reports, newest first | `GET /api/reports` |

### Menu

- **Traveler:** Browse, My trips, My profile.
- **Manager:** Dashboard, Travels, Subscribers, Feedback, then the traveler's links.
- **Admin:** Dashboard, Travels, Subscribers, Feedback, Reports, Users, Payment methods, then the
  traveler's links.

### Rules for L2

- L2 adds every route, its roles and its menu link, with an empty page that says "Coming soon". Each
  ticket then fills its own page, so nobody edits the same routes file twice.
- **First page after login:** a traveler goes to `/browse`. A manager goes to `/travels` and an admin
  to `/users` until L10, then both go to `/dashboard`. The logo links to the same page.
- **Wrong role:** back to that first page. Today it goes to `/login`, even when the user is logged in.
