import { CurrencyPipe, DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';

import { TravelCover } from './travel-cover';

/** What a card needs: a `Travel` and a `TravelRecommendation` both fit. */
export interface TravelCardData {
  id: string;
  title: string;
  startDate: string;
  endDate: string;
  price: number;
  destinations: readonly { name: string }[];
}

/**
 * Travel card: cover, title, destinations, dates, price and one "View details" link stretched over
 * the whole card. Extra content (recommendation reasons) goes in the slot.
 */
@Component({
  selector: 'app-travel-card',
  imports: [CurrencyPipe, DatePipe, RouterLink, TravelCover],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <article class="travel-card">
      <app-travel-cover class="travel-card__cover" [destination]="travel().destinations[0]?.name" />
      <div class="travel-card__body">
        <h3 class="travel-card__title">{{ travel().title }}</h3>
        @if (destinationNames()) {
          <p class="travel-card__destinations">{{ destinationNames() }}</p>
        }
        <p class="travel-card__dates">
          <span class="text-nowrap">{{ travel().startDate | date: 'mediumDate' }}</span> –
          <span class="text-nowrap">{{ travel().endDate | date: 'mediumDate' }}</span>
        </p>
        <ng-content />
        <div class="travel-card__footer">
          <span class="travel-card__price">{{
            travel().price | currency: 'EUR' : 'symbol' : '1.2-2'
          }}</span>
          <a
            class="btn btn-sm btn-outline-primary stretched-link"
            [routerLink]="['/browse', travel().id]"
          >
            View details
          </a>
        </div>
      </div>
    </article>
  `,
  styles: `
    :host {
      display: block;
      height: 100%;
    }

    .travel-card {
      position: relative;
      display: flex;
      flex-direction: column;
      height: 100%;
      border: 1px solid var(--bs-border-color);
      border-radius: var(--bs-border-radius-lg);
      background: var(--bs-white);
      transition: border-color 0.15s ease-in-out;

      &:hover,
      &:focus-within {
        border-color: var(--bs-primary);
      }
    }

    .travel-card__cover {
      padding: 0.5rem 0.5rem 0;
    }

    .travel-card__body {
      display: flex;
      flex: 1;
      flex-direction: column;
      gap: 0.25rem;
      min-width: 0;
      padding: 0.75rem 1rem 1rem;
      overflow-wrap: anywhere;
    }

    .travel-card__title {
      margin: 0;
      font-size: 1.0625rem;
      font-weight: 700;
    }

    .travel-card__destinations,
    .travel-card__dates {
      margin: 0;
      font-size: 0.875rem;
      color: var(--bs-secondary-color);
    }

    .travel-card__dates {
      font-variant-numeric: tabular-nums;
    }

    .travel-card__footer {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
      margin-top: auto;
      padding-top: 0.75rem;
    }

    .travel-card__price {
      font-size: 1.125rem;
      font-weight: 700;
      font-variant-numeric: tabular-nums;
    }

    @media (prefers-reduced-motion: reduce) {
      .travel-card {
        transition: none;
      }
    }
  `,
})
export class TravelCard {
  readonly travel = input.required<TravelCardData>();

  readonly destinationNames = computed(() =>
    this.travel()
      .destinations.map((destination) => destination.name)
      .join(', '),
  );
}
