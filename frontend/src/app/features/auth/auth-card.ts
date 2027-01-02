import { Component, Input } from '@angular/core';
import { RouterLink } from '@angular/router';

import { ZelligePattern } from '../../shared/zellige-pattern';

/**
 * Sign-in and sign-up layout: the form, and from lg up a dark panel with a zellige pattern beside
 * it. On small screens only the form shows.
 */
@Component({
  selector: 'app-auth-card',
  imports: [RouterLink, ZelligePattern],
  styleUrl: './auth-card.scss',
  template: `
    <div class="auth-page">
      <div class="auth-form-column">
        <section class="auth-card" [class.auth-card--compact]="compact">
          <div class="text-center mb-4">
            <h1 class="auth-brand h3 mb-2">
              <svg
                class="auth-brand__mark"
                xmlns="http://www.w3.org/2000/svg"
                width="24"
                height="24"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.75"
                stroke-linejoin="round"
                aria-hidden="true"
                focusable="false"
              >
                <rect x="6" y="6" width="12" height="12" />
                <path d="M12 3.5 20.5 12 12 20.5 3.5 12z" />
              </svg>
              TravelPlan
            </h1>
            <p class="text-secondary mb-0">{{ subtitle }}</p>
          </div>

          <h2 class="h5 fw-semibold mb-4">{{ title }}</h2>
          <ng-content />
          <p class="text-center mt-4 mb-0">
            {{ footerPrompt }} <a [routerLink]="linkPath">{{ linkText }}</a>
          </p>
          <p class="text-center small mt-2 mb-0">
            <a routerLink="/privacy">Privacy notice</a>
          </p>
        </section>
      </div>

      <div class="auth-panel d-none d-lg-flex">
        <app-zellige-pattern />
        <p class="auth-panel__line">Plan, book and follow your trips in one place.</p>
      </div>
    </div>
  `,
})
export class AuthCard {
  @Input() title = '';
  @Input() subtitle = '';
  @Input() footerPrompt = '';
  @Input() linkText = '';
  @Input() linkPath = '/login';
  @Input() compact = false;
}
