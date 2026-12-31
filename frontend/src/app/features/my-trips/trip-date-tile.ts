import { formatDate } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  LOCALE_ID,
  computed,
  inject,
  input,
} from '@angular/core';

/**
 * A calendar page with the start date's short month and day. Decoration only (aria-hidden): the
 * full dates are in the card text. A date-only value ("2027-01-10") is read as a local date, so
 * the day never shifts.
 */
@Component({
  selector: 'app-trip-date-tile',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    'aria-hidden': 'true',
    class: 'trip-date-tile',
    '[class.trip-date-tile--muted]': 'muted()',
  },
  template: `
    @if (parts(); as date) {
      <span class="trip-date-tile__month">{{ date.month }}</span>
      <span class="trip-date-tile__day">{{ date.day }}</span>
    } @else {
      <svg
        class="trip-date-tile__icon"
        xmlns="http://www.w3.org/2000/svg"
        width="24"
        height="24"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="1.75"
        stroke-linecap="round"
        stroke-linejoin="round"
        focusable="false"
      >
        <path d="M4 7h16v13H4z" />
        <path d="M4 11h16" />
        <path d="M8 4v4M16 4v4" />
      </svg>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex: none;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      width: 4rem;
      height: 4.25rem;
      overflow: hidden;
      border-radius: var(--bs-border-radius);
      background: var(--bs-primary);
      color: var(--bs-white);
      line-height: 1;
      font-variant-numeric: tabular-nums;
    }

    :host(.trip-date-tile--muted) {
      background: var(--bs-secondary-bg);
      color: var(--bs-secondary-color);
    }

    .trip-date-tile__month {
      font-size: 0.75rem;
      font-weight: 700;
      letter-spacing: 0.06em;
      text-transform: uppercase;
    }

    .trip-date-tile__day {
      margin-top: 0.25rem;
      font-size: 1.625rem;
      font-weight: 800;
    }

    .trip-date-tile__icon {
      width: 1.5rem;
      height: 1.5rem;
    }
  `,
})
export class TripDateTile {
  private readonly locale = inject(LOCALE_ID);

  /** The travel's start date, or null when booking has no copy of the travel yet. */
  readonly startDate = input<string | null | undefined>(null);
  /** Past and cancelled trips. */
  readonly muted = input(false);

  readonly parts = computed(() => {
    const date = this.startDate();
    return date
      ? { month: formatDate(date, 'MMM', this.locale), day: formatDate(date, 'd', this.locale) }
      : null;
  });
}
