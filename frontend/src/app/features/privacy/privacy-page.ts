import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

/**
 * The privacy notice (TP-110, docs/contracts.md "Privacy"). Open to everyone, outside the app
 * shell. Plain language, and only what the code really does: keep it in step with
 * docs/security.md "Prove it in the audit" when a service changes what it stores.
 */
@Component({
  selector: 'app-privacy-page',
  imports: [RouterLink],
  styles: `
    .privacy {
      max-width: 48rem;
      margin: 0 auto;
      padding-block: 2.5rem;
    }

    .privacy h2 {
      font-size: 1.25rem;
      font-weight: 700;
      margin-top: 2rem;
    }

    .privacy li + li {
      margin-top: 0.25rem;
    }
  `,
  template: `
    <main class="container">
      <article class="privacy">
        <p><a routerLink="/">← Back to TravelPlan</a></p>
        <h1 class="h2 fw-bold">Privacy notice</h1>
        <p class="lead">
          What TravelPlan stores about you, why, who can see it, and how to delete it.
        </p>
        <p class="text-secondary">
          TravelPlan is a student project made at Zone01, not a company. This page explains what the
          app does in plain words. It is not a legal certification.
        </p>

        <h2>What we store</h2>
        <ul>
          <li>
            <strong>Your account:</strong> username, email, full name, role, and when the account
            was created and last changed. We don't check the email and we never send emails.
          </li>
          <li>
            <strong>Your password:</strong> only as a BCrypt hash. Nobody can read your password
            back, not even an admin.
          </li>
          <li>
            <strong>Your login sessions:</strong> a hash of each session token, for 7 days at most.
          </li>
          <li>
            <strong>Your trips:</strong> which travels you booked, when, their status (pending,
            confirmed, cancelled) and whether you paid with PayPal or a card.
          </li>
          <li>
            <strong>Your payments:</strong> amount, currency, status, and PayPal's order and capture
            numbers. Never a card number.
          </li>
          <li>
            <strong>What you write:</strong> your ratings and comments on past trips, and the
            reports you send.
          </li>
          <li>
            <strong>Recommendations:</strong> the travels you booked, to suggest similar ones.
          </li>
          <li>
            <strong>Technical records:</strong> server logs and traces, used to fix errors, can
            contain your account id (a random number, not your name). Traces are kept 7 days.
          </li>
        </ul>
        <p>We have no advertising and no analytics, and we don't sell your data.</p>

        <h2>Why</h2>
        <p>
          To log you in, let you book and pay for trips, show your trip history, let travel managers
          run their travels, and let the admin run the site and handle reports.
        </p>

        <h2>Who sees what</h2>
        <ul>
          <li><strong>You:</strong> your profile, your trips, your ratings and your reports.</li>
          <li>
            <strong>Every logged-in user:</strong> your ratings and comments on a travel's page,
            with your full name. The full name of a travel's manager.
          </li>
          <li>
            <strong>Travel managers:</strong> the full names of the travelers booked on their own
            travels, and those travelers' profiles: past trips, cancellations, ratings and preferred
            payment method.
          </li>
          <li>
            <strong>The admin:</strong> all accounts (username, email, full name, role), all trips,
            all ratings and all reports.
          </li>
        </ul>
        <p>Nobody, admin included, can see your password or your card number.</p>

        <h2>Card payments and PayPal</h2>
        <p>
          The card fields on the payment form are PayPal's own. Your browser sends the card details
          straight to PayPal: our servers never see or store your card number, expiry date or
          security code. We only keep PayPal's order number and the result of the payment. PayPal's
          own privacy notice covers what you give to PayPal.
        </p>

        <h2>The login cookie</h2>
        <p>
          TravelPlan sets one cookie, <code>refresh_token</code>. It keeps you logged in for up to 7
          days. Page scripts can't read it, it is only sent over HTTPS, only to the login part of
          our API, and never from another site. Logging out ends it. The short login token (15
          minutes) stays in the page's memory, not in your browser's storage. When you pay, PayPal's
          frames can set their own cookies on PayPal's site.
        </p>

        <h2>Delete your account</h2>
        <p>
          Go to <strong>My profile</strong>, then <strong>Delete my account</strong>. The admin can
          also delete an account. It takes effect at once:
        </p>
        <ul>
          <li>
            Your account, email, password hash and sessions are deleted, and you are logged out.
          </li>
          <li>Your upcoming trips are cancelled <strong>without a refund</strong>.</li>
          <li>
            A travel manager must first delete their travels or ask the admin to reassign them. The
            last admin can't delete their account.
          </li>
        </ul>
        <p>
          A login token already given keeps working for up to 15 minutes after the deletion, then
          stops.
        </p>

        <h2>What stays, without your name</h2>
        <p>So that trip history, ratings and managers' income stay correct:</p>
        <ul>
          <li>your past and cancelled trips stay, with no link to you;</li>
          <li>your ratings and comments stay, shown as "Deleted user";</li>
          <li>the reports you sent stay, with no reporter.</li>
        </ul>
        <p>
          Your account id (a random number, not your name) is still in your payment records, in
          reports other people made about you, in the record of the deletion itself, and in logs and
          traces until they expire.
        </p>

        <h2>Contact</h2>
        <p>
          TravelPlan is run by Ayoub Nachti as a Zone01 student project. For a question about your
          data, contact him through <a href="https://ayoubnachti.dev">https://ayoubnachti.dev</a>.
        </p>
        <p class="text-secondary small">Last updated: 2 January 2027.</p>
      </article>
    </main>
  `,
})
export class PrivacyPage {}
