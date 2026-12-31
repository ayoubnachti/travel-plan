import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** One number with its label: "Cancellations" over "1". The value comes through the content. */
@Component({
  selector: 'app-stat-tile',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'stat-tile' },
  template: `
    <p class="stat-tile__label">{{ label() }}</p>
    <p class="stat-tile__value"><ng-content /></p>
    @if (hint()) {
      <p class="stat-tile__hint">{{ hint() }}</p>
    }
  `,
  styles: `
    :host {
      display: block;
      min-width: 0;
      padding: 1rem 1.125rem;
      border: 1px solid var(--bs-border-color);
      border-radius: var(--bs-border-radius-lg);
      background: var(--bs-white);
      overflow-wrap: anywhere;
    }

    .stat-tile__label {
      margin: 0 0 0.25rem;
      font-size: 0.75rem;
      font-weight: 600;
      letter-spacing: 0.04em;
      text-transform: uppercase;
      color: var(--bs-secondary-color);
    }

    .stat-tile__value {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: 0.375rem;
      margin: 0;
      font-size: 1.5rem;
      font-weight: 800;
      line-height: 1.2;
      font-variant-numeric: tabular-nums;
    }

    .stat-tile__hint {
      margin: 0.25rem 0 0;
      font-size: 0.8125rem;
      color: var(--bs-secondary-color);
    }
  `,
})
export class StatTile {
  readonly label = input.required<string>();
  readonly hint = input('');
}
