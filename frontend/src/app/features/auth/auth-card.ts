import { Component, Input } from '@angular/core';
import { RouterLink } from '@angular/router';

@Component({
  selector: 'app-auth-card',
  imports: [RouterLink],
  styleUrl: './auth-card.scss',
  template: `
    <div class="auth-page d-flex align-items-center justify-content-center">
      <section class="auth-card card border-0 shadow-sm" [class.auth-card--compact]="compact">
        <div class="card-body p-4 p-md-5">
          <div class="text-center mb-4">
            <h1 class="h3 fw-bold mb-2">TravelPlan</h1>
            <p class="text-secondary mb-0">{{ subtitle }}</p>
          </div>

          <h2 class="h5 fw-semibold mb-4">{{ title }}</h2>
          <ng-content />
          <p class="text-center mt-4 mb-0">
            {{ footerPrompt }} <a [routerLink]="linkPath">{{ linkText }}</a>
          </p>
        </div>
      </section>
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
