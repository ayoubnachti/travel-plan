import { ChangeDetectionStrategy, Component } from '@angular/core';

let nextId = 0;

/**
 * Decorative zellige tiling (eight-pointed stars) that fills its parent. Colours come from the
 * host's `color` (lines) and `--tp-zellige-accent` (stars), so it works on any background.
 */
@Component({
  selector: 'app-zellige-pattern',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width="100%"
      height="100%"
      aria-hidden="true"
      focusable="false"
    >
      <defs>
        <pattern [attr.id]="patternId" width="48" height="48" patternUnits="userSpaceOnUse">
          <g fill="none" stroke="currentColor" stroke-width="1.25">
            <rect x="13" y="13" width="22" height="22" />
            <polygon points="24,8.4 39.6,24 24,39.6 8.4,24" />
            <path d="M0 8.4L8.4 0M39.6 0L48 8.4M48 39.6L39.6 48M8.4 48L0 39.6" />
          </g>
          <circle class="zellige-star" cx="24" cy="24" r="3" />
          <circle class="zellige-star" cx="0" cy="0" r="2" />
          <circle class="zellige-star" cx="48" cy="0" r="2" />
          <circle class="zellige-star" cx="0" cy="48" r="2" />
          <circle class="zellige-star" cx="48" cy="48" r="2" />
        </pattern>
      </defs>
      <rect width="100%" height="100%" [attr.fill]="'url(#' + patternId + ')'" />
    </svg>
  `,
  styles: `
    :host {
      position: absolute;
      inset: 0;
      display: block;
      overflow: hidden;
      pointer-events: none;
    }

    svg {
      display: block;
    }

    .zellige-star {
      fill: var(--tp-zellige-accent, var(--tp-accent));
    }
  `,
})
export class ZelligePattern {
  /** Unique per instance: two patterns on one page must not share an SVG id. */
  readonly patternId = `tp-zellige-${nextId++}`;
}
