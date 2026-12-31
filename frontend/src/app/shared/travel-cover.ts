import { ChangeDetectionStrategy, Component, computed, input, linkedSignal } from '@angular/core';

import { ZelligePattern } from './zellige-pattern';
import { coverTone, destinationLabel, photoForDestination } from './travel-photo';

/**
 * Travel cover, 16:9: the destination photo when there is one, otherwise a generated cover
 * (zellige pattern, a colour picked from the name, the name in large text). A photo that fails to
 * load also falls back: Caddy answers a missing file with index.html, not a 404.
 */
@Component({
  selector: 'app-travel-cover',
  imports: [ZelligePattern],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class.travel-cover--wide]': 'wide()' },
  template: `
    <div class="cover-frame">
      @if (photo(); as shown) {
        <img
          class="cover-image"
          [src]="shown.src"
          [width]="shown.width"
          [height]="shown.height"
          loading="lazy"
          [alt]="alt()"
          (error)="failed.set(true)"
        />
      } @else {
        <div class="cover-generated" [attr.data-tone]="tone()">
          <app-zellige-pattern />
          @if (label()) {
            <span
              class="cover-name"
              [class.cover-name--long]="label().length > 14"
              [class.cover-name--very-long]="label().length > 28"
              aria-hidden="true"
              >{{ label() }}</span
            >
          }
        </div>
      }
    </div>
    @if (credit() && photo(); as shown) {
      <p class="cover-credit">
        Photo: <a [href]="shown.sourceUrl">{{ shown.author }}</a>,
        <a [href]="shown.licenseUrl">{{ shown.license }}</a>
      </p>
    }
  `,
  styles: `
    :host {
      display: block;
    }

    .cover-frame {
      position: relative;
      aspect-ratio: 16 / 9;
      overflow: hidden;
      border-radius: var(--bs-border-radius);
      background: var(--bs-secondary-bg);
      container-type: inline-size;
    }

    :host(.travel-cover--wide) .cover-frame {
      max-height: 24rem;
      width: 100%;
    }

    .cover-image {
      display: block;
      width: 100%;
      height: 100%;
      object-fit: cover;
    }

    .cover-generated {
      position: absolute;
      inset: 0;
      display: flex;
      align-items: center;
      justify-content: center;
      padding: 8%;
      background: var(--tp-cover-0);
      color: rgba(var(--bs-white-rgb), 0.16);
      --tp-zellige-accent: rgba(var(--tp-accent-rgb), 0.55);

      &[data-tone='1'] {
        background: var(--tp-cover-1);
      }

      &[data-tone='2'] {
        background: var(--tp-cover-2);
      }

      &[data-tone='3'] {
        background: var(--tp-cover-3);
      }
    }

    .cover-name {
      position: relative;
      max-width: 100%;
      font-size: clamp(1.25rem, 11cqi, 4.5rem);
      font-weight: 800;
      line-height: 1.05;
      text-align: center;
      color: var(--bs-white);
      // Keeps the name readable where it crosses the pattern's stars.
      text-shadow:
        0 1px 2px rgba(var(--bs-black-rgb), 0.45),
        0 0 1rem rgba(var(--bs-black-rgb), 0.35);
      overflow-wrap: anywhere;
      hyphens: auto;
      display: -webkit-box;
      -webkit-box-orient: vertical;
      -webkit-line-clamp: 3;
      line-clamp: 3;
      overflow: hidden;
    }

    .cover-name--long {
      font-size: clamp(1.125rem, 8cqi, 3.25rem);
    }

    .cover-name--very-long {
      font-size: clamp(1rem, 6cqi, 2.5rem);
    }

    .cover-credit {
      margin: 0.375rem 0 0;
      font-size: 0.75rem;
      color: var(--bs-secondary-color);

      a {
        color: inherit;
      }
    }
  `,
})
export class TravelCover {
  /** Name of the travel's first destination, as the API returns it ("Fes, Morocco"). */
  readonly destination = input<string | null | undefined>(null);
  /** Empty on cards (the name is next to the cover), the destination name on the details page. */
  readonly alt = input('');
  /** Author and licence under the photo. Never under a generated cover. */
  readonly credit = input(false);
  readonly wide = input(false);

  /** Reset when the destination changes: a new photo gets a new chance. */
  readonly failed = linkedSignal({ source: this.destination, computation: () => false });
  readonly label = computed(() => destinationLabel(this.destination()));
  readonly tone = computed(() => coverTone(this.destination()));
  readonly photo = computed(() => (this.failed() ? null : photoForDestination(this.destination())));
}
