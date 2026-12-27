# TravelPlan Web

Angular web application for travelers, travel managers and administrators in the Travel-Plan project.

## Requirements

- Node.js `^22.22.3 || ^26.0.0`
- npm 11.21.3

## Installation

Run `npm ci` to install dependencies.

## Commands

| Command                     | Description                  |
| --------------------------- | ---------------------------- |
| `npm start`                 | Start the development server |
| `npm run lint`              | Run lint checks              |
| `npm run format:check`      | Check code formatting        |
| `npm test -- --watch=false` | Run unit tests with coverage |
| `npm run build`             | Build the application        |

The development server is available at `http://localhost:4200/`.

## Authentication

`AuthService` owns the browser session. Login (`POST /api/auth/login`) and registration
(`POST /api/auth/register`) store the returned access token in memory and request the signed-in
user from `GET /api/users/me`. Registration sends only username, email, full name and password;
the backend always creates a `TRAVELER`. The refresh token stays in the backend's HttpOnly cookie.

The HTTP interceptor adds the access token to API calls, shares refresh requests, retries an expired
request once and sends the user to login if refresh fails. Logout calls the API and clears local
session state.

Successful login redirects by role:

- `TRAVELER` → `/browse`
- `TRAVEL_MANAGER` → `/travels`
- `ADMIN` → `/users`

Successful registration authenticates the new traveler and redirects to `/browse`. The root URL
uses the same centralized role homepage mapping.

Protected routes use centralized role hierarchy checks (`ADMIN` includes `TRAVEL_MANAGER`, which
includes `TRAVELER`). The route guard restores a session when needed, sends unauthenticated users
to `/login`, and sends signed-in users who lack permission to their own homepage. Login and
registration are public; signed-in users visiting them are redirected home. Unknown paths go
through the root redirect. Backend authorization remains authoritative.

## Role-specific navigation

- **Traveler:** Browse, My trips, My profile.
- **Travel manager:** Dashboard, Travels, Subscribers, Feedback, then the traveler's links.
- **Admin:** Dashboard, Travels, Subscribers, Feedback, Reports, Users, Payment methods, then the
  traveler's links.

The contract routes are protected independently of menu visibility.

## Available features

- `/browse` displays upcoming travels with destinations, dates, capacity and price.
- `/browse/:id` displays the details of a selected travel, then how many places are left
  (`GET /api/bookings/places`) and one line about subscribing, the first that is true: you manage
  this travel; you are subscribed (an active booking in `GET /api/bookings/me`, with a link to My
  trips); subscriptions are closed (fewer than 3 days left, `startDate` minus today in UTC, also once
  the travel has started); the travel is full; otherwise the Subscribe button
  (`POST /api/bookings` with only `travelId`, confirmed at once until payment arrives in L7). The
  3-day rule is computed in the browser only to show it: the API still decides. After an error the
  page shows the API's `detail` and reloads `/me` and the places; after a 503, a 504 or a network
  error an active booking in `/me` wins over the error. If the places fail, the button stays; if
  `/me` or the current user fails, Retry replaces the button.
- `/travels` provides travel list/details, CRUD, price editing, optimistic-locking updates, and
  management of destinations, activities, accommodations and transports. It is available to
  `TRAVEL_MANAGER` and `ADMIN`. Managers can manage only their own travels; the backend derives
  ownership from the signed-in identity.
- `/users` provides user search, role filtering, pagination, account CRUD and travel-manager
  reassignment when deletion conflicts with assigned travels.
- `/my-trips` lists the signed-in user's upcoming, past and cancelled trips (`GET /api/bookings/me`)
  and cancels one after confirmation when the API's `canCancel` allows it. The 3-day rule is never
  computed in the browser.
- `/travelers` is the Subscribers page for `TRAVEL_MANAGER` and `ADMIN`: pick a travel, see who
  subscribed and its capacity, and remove someone after confirmation. A manager sees only their own
  travels. Names come from `GET /api/users/names` (at most 50 ids per call); a deleted user shows as
  "Deleted user" and a name the API leaves out as "Unknown traveler". If the names call fails, the
  list and Remove still work and Retry loads the names again. Only the admin sees usernames, emails
  and "Add traveler" (TRAVELER accounts from `GET /api/users`, which a manager never calls).
- `/payment-methods` provides payment-method CRUD and HTTP 409 handling for in-use provider records.

Other pages not implemented in this phase show "Coming soon". The `/travelers/:id` manager page,
profile, dashboard, feedback and reports are examples.

Search on `/users` is performed in the browser against the currently loaded page because the users
API exposes no search parameter.

The TP-21 payment backend only implements payment-method records. Stripe Checkout, PayPal Orders,
webhooks, transactions, test-payment execution and a payment result page are not exposed by the API.

## Frontend tests

Run `npm test -- --watch=false` from `frontend/` to execute unit tests with coverage.

The tests cover role login redirects, registration and validation, role hierarchy and route guards,
role-specific navigation, logo destinations and mobile drawer interaction.
