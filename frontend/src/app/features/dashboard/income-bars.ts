import { CurrencyPipe, formatDate } from '@angular/common';
import { Component, LOCALE_ID, computed, inject, input } from '@angular/core';

import { MonthIncome } from '../../core/stats/stats.models';

/**
 * Income per month as horizontal CSS bars, oldest first. Each bar has its amount as text, so the
 * chart reads without color or hover, and rows stay readable on a phone.
 */
@Component({
  selector: 'app-income-bars',
  imports: [CurrencyPipe],
  styles: `
    .income-bar {
      display: grid;
      grid-template-columns: 5.5rem minmax(0, 1fr) auto;
      align-items: center;
      gap: 0.5rem;
      padding: 0.2rem 0;
    }
    .income-bar-track {
      height: 0.9rem;
      background: var(--bs-secondary-bg);
      border-radius: 0.25rem;
      overflow: hidden;
    }
    .income-bar-fill {
      display: block;
      height: 100%;
      background: var(--bs-primary);
    }
    .income-bar-value {
      font-variant-numeric: tabular-nums;
      text-align: end;
      min-width: 6.5rem;
    }
  `,
  template: `
    <ul class="list-unstyled mb-0" [attr.aria-label]="label()">
      @for (month of months(); track month.month) {
        <li class="income-bar">
          <span class="income-bar-month small text-secondary">{{ monthLabel(month.month) }}</span>
          <span class="income-bar-track" aria-hidden="true">
            <span class="income-bar-fill" [style.width.%]="percent(month.income)"></span>
          </span>
          <span class="income-bar-value small">
            {{ month.income | currency: 'EUR' : 'symbol' : '1.2-2' }}
          </span>
        </li>
      }
    </ul>
  `,
})
export class IncomeBars {
  private readonly locale = inject(LOCALE_ID);

  readonly months = input.required<readonly MonthIncome[]>();
  readonly label = input('Income per month, last 12 months');

  private readonly highest = computed(() =>
    Math.max(0, ...this.months().map((month) => month.income)),
  );

  /** Bar length against the best month; 0 when nothing was paid. */
  percent(income: number): number {
    const highest = this.highest();
    return highest > 0 ? Math.round((income / highest) * 1000) / 10 : 0;
  }

  /**
   * "2026-12" becomes "Dec 2026". Angular reads a date-only string as local midnight, so it is
   * formatted in local time too: with 'UTC' it would show the month before east of Greenwich.
   */
  monthLabel(month: string): string {
    return formatDate(`${month}-01`, 'MMM yyyy', this.locale);
  }
}
