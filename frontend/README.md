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

Travelers get a top bar. Travel managers and the admin get a fixed sidebar from the `lg` breakpoint,
on every page. Below `lg`, every role gets the hamburger and a drawer (ADR-019, TP-129 amendment).

The contract routes are protected independently of menu visibility.

## Available features

- `/browse` displays upcoming travels with destinations, dates, capacity and price.
- `/browse/:id` displays the details of a selected travel, then how many places are left
  (`GET /api/bookings/places`) and one line about subscribing, the first that is true: you manage
  this travel; your payment is not finished (a `PENDING` booking, with Finish payment); you are
  subscribed (a `CONFIRMED` booking in `GET /api/bookings/me`, with a link to My trips);
  subscriptions are closed (fewer than 3 days left, `startDate` minus today in UTC, also once the
  travel has started); the travel is full; otherwise the Subscribe button for a free travel
  (`POST /api/bookings` with only `travelId`), or the pay panel for a paid one (see Payments). The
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
  computed in the browser. A paid trip says how it was paid ("Paid €1,290.00 with PayPal" or "with
  card"), a cancelled one "Paid €1,290.00, refunded", and the cancel question says how much comes
  back. A `PENDING` trip has Finish payment, also when it is past (instead of the rating form).
- `/travelers` is the Subscribers page for `TRAVEL_MANAGER` and `ADMIN`: pick a travel, see who
  subscribed and its capacity, and remove someone after confirmation. A manager sees only their own
  travels. Names come from `GET /api/users/names` (at most 50 ids per call); a deleted user shows as
  "Deleted user" and a name the API leaves out as "Unknown traveler". If the names call fails, the
  list and Remove still work and Retry loads the names again. Only the admin sees usernames, emails
  and "Add traveler" (TRAVELER accounts from `GET /api/users`, which a manager never calls).
- `/payment-methods` provides payment-method CRUD (providers Stripe, PayPal and Card) and HTTP 409
  handling for in-use provider records.

- `/privacy` (TP-110) is the privacy notice, open without logging in and linked from the login and
  sign-up pages. It is written from what the services really store: keep it in step when that
  changes.
- `/profile` has "Delete my account" (TP-110): the shared confirm panel says that upcoming trips are
  cancelled without a refund and past trips become anonymous. After a 204 the session is cleared and
  the app goes to `/`; a 409 (last admin, manager with travels) is shown in the panel.

Search on `/users` is performed in the browser against the currently loaded page because the users
API exposes no search parameter.

## Payments

The travel page pays with PayPal or a card through PayPal's browser SDK **v6** (`web-sdk/v6/core`,
loaded by `@paypal/paypal-js` 12.0.0, imported from `@paypal/paypal-js/sdk-v6`). The flow is in
`docs/contracts.md` section 5.

- **Sandbox only.** `PAYPAL_SANDBOX` in `core/payments/paypal-sdk.service.ts` holds
  `environment: 'sandbox'` and `testBuyerCountry: 'FR'` together. Going live means changing both.
- **The client id comes from the API** (`GET /api/payments/config`), with the methods the admin
  switched on. Nothing PayPal-specific is in the build. No client token: PayPal needs one only for
  Fastlane.
- **Only `paypal-sdk.service.ts` knows the SDK.** It loads the script once, on the first paid travel
  page (a lazy chunk, not in the first bundle), and a failed load can be retried. Tests replace it
  with `core/payments/fake-paypal-sdk.ts`: no test loads PayPal's script.
- **Each attempt creates a new payment** (`POST /api/payments`) at the click, never when the page
  opens. After PayPal's window or the card form approves, `POST /api/bookings` sends the
  `paymentId`. The card fields are PayPal's iframes: card data never touches our code or our API.
  "Name on card" is our own input, passed to PayPal in `submit`.
- **A 503 or 504 on `POST /api/payments`** is tried once more by itself (`PaymentsService.create`),
  for PayPal and card; a second one, or any other error, shows as before.
- **No PayPal window?** If a PayPal attempt has waited 8 s for approval, the panel offers "No
  PayPal window? Start again". It destroys the session and makes a new one, ends the attempt and
  turns the buttons on again. A late callback of the old session is ignored and never subscribes.
  The link goes as soon as PayPal approves.
- **Finish payment** sends `POST /api/bookings` again with the booking's own `travelId` and
  `paymentId`, from the travel page or My trips.
- **A `PENDING` answer is confirmed by itself** (`core/bookings/confirm-booking.ts`, used by the pay
  panel and both Finish payment buttons). A capture can take longer than `booking` waits (4 s);
  `payment` still saves PayPal's answer, so the same request sent again is answered from its row.
  The page sends it again 3 s after each answer, at most 5 times, never two at once, and shows
  "Confirming your payment. This can take a few seconds." with every pay button off. The first
  answer that is not `PENDING` is handled as usual; 0, 503 and 504 stop the resending and are
  handled as usual; after the 5th `PENDING` the page shows the pending state with Finish payment.
  Leaving the page or changing the travel stops it.

How to test it by hand, with the dev stack running and `npm start`:

1. Open http://localhost:4200 in a **private window**, so no real PayPal session is used.
2. PayPal: log in to PayPal's window with the **French sandbox buyer** account (PayPal developer
   dashboard, Sandbox accounts).
3. Card: use a card from PayPal's sandbox card generator
   (https://developer.paypal.com/tools/sandbox/card-testing/), any future expiry, any CVV, any
   name. A name such as `CCREJECT-REFUSED` makes PayPal refuse the card.

## Frontend tests

Run `npm test -- --watch=false` from `frontend/` to execute unit tests with coverage.

The tests cover role login redirects, registration and validation, role hierarchy and route guards,
role-specific navigation, logo destinations and mobile drawer interaction.
