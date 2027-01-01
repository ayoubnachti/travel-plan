import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

import { NavigationIcon } from '../core/auth/navigation';

/** Every icon is a few stroke paths on a 24×24 grid, drawn for TravelPlan (TP-129). */
const ICON_PATHS: Record<NavigationIcon | 'logout', readonly string[]> = {
  dashboard: ['M4 4h6v8H4z', 'M14 4h6v5h-6z', 'M14 13h6v7h-6z', 'M4 16h6v4H4z'],
  travels: ['M3 6l6-3 6 3 6-3v15l-6 3-6-3-6 3z', 'M9 3v15', 'M15 6v15'],
  subscribers: [
    'M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8z',
    'M3 21v-2a4 4 0 0 1 4-4h4a4 4 0 0 1 4 4v2',
    'M16 3.5a4 4 0 0 1 0 7',
    'M21 21v-2a4 4 0 0 0-3-3.9',
  ],
  feedback: ['M21 12a8 8 0 0 1-11.6 7.1L4 20l1-4.6A8 8 0 1 1 21 12z'],
  reports: ['M5 21V4', 'M5 4h11l-2 4 2 4H5'],
  users: ['M12 3l8 3v6c0 4.5-3.4 8-8 9-4.6-1-8-4.5-8-9V6z', 'M9 12l2 2 4-4'],
  'payment-methods': ['M3 6h18v12H3z', 'M3 10h18', 'M7 15h3'],
  browse: ['M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14z', 'M21 21l-5-5'],
  'my-trips': ['M4 8h16v12H4z', 'M9 8V5h6v3', 'M4 13h16'],
  profile: ['M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8z', 'M5 21a7 7 0 0 1 14 0'],
  logout: ['M9 4H5v16h4', 'M14 8l4 4-4 4', 'M18 12H9'],
};

/** Decorative icon next to a text label: hidden from assistive technology. */
@Component({
  selector: 'app-nav-icon',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width="24"
      height="24"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="1.75"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true"
      focusable="false"
    >
      @for (d of paths(); track $index) {
        <path [attr.d]="d" />
      }
    </svg>
  `,
  styles: `
    :host {
      display: inline-flex;
      flex: none;
    }

    svg {
      width: 1.25rem;
      height: 1.25rem;
    }
  `,
})
export class NavIcon {
  readonly name = input.required<NavigationIcon | 'logout'>();

  readonly paths = computed(() => ICON_PATHS[this.name()]);
}
