# TravelPlan Web

Angular web application for travelers, travel managers and administrators.

## Requirements

- Node.js `^22.22.3 || ^26.0.0`
- npm 11.21.3

## Installation

Install dependencies:

```bash
npm ci
```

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

The login form accepts all supported roles: `TRAVELER`, `TRAVEL_MANAGER` and `ADMIN`. Successful
login redirects by role: travelers to `/browse`, managers to `/travels` and admins to `/users`.
Successful registration authenticates the new traveler and redirects to `/browse`. The logo and
root URL use the same role homepage mapping.

Protected routes use centralized role hierarchy checks (`ADMIN` includes `TRAVEL_MANAGER`, which
includes `TRAVELER`). The route guard restores a session when needed, sends unauthenticated users
to `/login`, and sends signed-in users who lack permission to their own homepage. Login and
registration are public; signed-in users visiting them are redirected home. Unknown paths go
through the root redirect.

Role-specific navigation:

- **Traveler:** Browse, My trips, My profile.
- **Travel manager:** Dashboard, Travels, Subscribers, Feedback, then the traveler's links.
- **Admin:** Dashboard, Travels, Subscribers, Feedback, Reports, Users, Payment methods, then the
  traveler's links.

The contract routes are protected independently of menu visibility. `/travels` and `/travelers`
remain functional for admins; travel managers see "Coming soon" on those pages. Other pages not
implemented in this phase also show "Coming soon".

## Available features

- `/users` provides user search, role filtering, pagination, account CRUD, and travel-manager reassignment when deletion conflicts with assigned travels.
- `/my-trips` lists the signed-in user's upcoming, past and cancelled trips (`GET /api/bookings/me`) and cancels one after confirmation when the API's `canCancel` allows it. The 3-day rule is never computed in the browser.
- `/travelers` provides travel selection, traveler listing and capacity (a deleted user shows as "Deleted user"), adding TRAVELER accounts to a travel, and confirmed traveler removal.
- `/travels` provides travel list/details, CRUD, optimistic-locking updates, and management of destinations, activities, accommodations, and transports.
- `/payment-methods` provides payment-method CRUD and HTTP 409 handling for in-use provider records.
- Search on `/users` is performed in the browser against the currently loaded page because the users API exposes no search parameter.

The TP-21 payment backend only implements payment-method records. Stripe Checkout, PayPal Orders,
webhooks, transactions, test-payment execution and a payment result page are not exposed by the API.

## Frontend tests

Run unit tests (including coverage) from `frontend/`:

```bash
npm test -- --watch=false
```

The tests cover all role login redirects, registration and validation, role hierarchy/route guards,
role-specific navigation, logo destinations and mobile drawer interaction.
