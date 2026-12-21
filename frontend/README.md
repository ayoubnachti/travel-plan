# TravelPlan Web

Angular web application for the Travel-Plan project.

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

## Authentication and authorization

The existing authentication service keeps the access token in memory and uses the refresh-cookie
flow described in [docs/auth.md](../docs/auth.md). Login uses the returned role to send each user to
their homepage:

- `TRAVELER` → `/browse`
- `TRAVEL_MANAGER` → `/travels`
- `ADMIN` → `/users`

The route guard refreshes an expired session, requires authentication for application pages, and
redirects an authenticated user who lacks permission to their own role homepage. The root route
uses the same centralized role-to-homepage mapping. Backend authorization remains authoritative.

## Travel pages

- `/browse` shows upcoming travels with destinations, dates, capacity and price; `/browse/:id`
  displays travel details.
- `/travels` is available to `TRAVEL_MANAGER` and `ADMIN`. Managers see and can edit only their own
  travels; the backend derives ownership from the signed-in identity. Admins retain the existing
  travel-management page.
- `/users`, `/travelers`, and `/payment-methods` remain `ADMIN` only.

The shell's admin-oriented navigation is unchanged; role-specific menus are part of the separate
L2 navigation work.

## Admin features

- `/users` provides user search, role filtering, pagination, account CRUD, and travel-manager reassignment when deletion conflicts with assigned travels.
- `/travelers` provides travel selection, traveler listing and capacity, adding TRAVELER accounts to a travel, and confirmed traveler removal.
- `/travels` provides travel list/details, CRUD, price editing, optimistic-locking updates, and management of destinations, activities, accommodations, and transports.
- `/payment-methods` provides payment-method CRUD and HTTP 409 handling for in-use provider records.
- Search on `/users` is performed in the browser against the currently loaded page because the users API exposes no search parameter.

The TP-21 payment backend only implements payment-method records. Stripe Checkout, PayPal Orders,
webhooks, transactions, test-payment execution and a payment result page are not exposed by the API
and are therefore intentionally not included in this TP-22 frontend implementation.
