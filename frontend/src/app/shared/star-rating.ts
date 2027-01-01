import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

const STAR = 'M12 3.5l2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8-4.3-4.1 5.9-.9z';

/** Five stars and the rating as text ("4.5 / 5"). The stars are decoration: the text says it. */
@Component({
  selector: 'app-star-rating',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span class="stars" aria-hidden="true"
      ><span class="stars-row stars-empty">
        @for (star of slots; track star) {
          <svg viewBox="0 0 24 24" width="24" height="24" focusable="false">
            <path [attr.d]="path" />
          </svg>
        }
      </span>
      <span class="stars-row stars-full" [style.width.%]="percent()">
        @for (star of slots; track star) {
          <svg viewBox="0 0 24 24" width="24" height="24" focusable="false">
            <path [attr.d]="path" />
          </svg>
        }</span></span
    ><span class="star-value">{{ text() }}</span>`,
  styles: `
    :host {
      display: inline-flex;
      align-items: center;
      gap: 0.375rem;
      font-variant-numeric: tabular-nums;
    }

    .stars {
      position: relative;
      display: inline-block;
      line-height: 0;
    }

    .stars-row {
      display: inline-flex;
      white-space: nowrap;
    }

    .stars-full {
      position: absolute;
      inset: 0 auto 0 0;
      overflow: hidden;
    }

    svg {
      flex: none;
      width: 1rem;
      height: 1rem;
    }

    .stars-empty path {
      fill: var(--bs-border-color);
    }

    .stars-full path {
      fill: var(--tp-accent);
    }
  `,
})
export class StarRating {
  readonly rating = input.required<number>();
  readonly max = 5;
  readonly slots = [1, 2, 3, 4, 5];
  readonly path = STAR;

  private readonly clamped = computed(() => Math.min(this.max, Math.max(0, this.rating())));
  readonly percent = computed(() => (this.clamped() / this.max) * 100);
  readonly text = computed(() => {
    const value = this.clamped();
    return `${Number.isInteger(value) ? value : value.toFixed(1)} / ${this.max}`;
  });
}
