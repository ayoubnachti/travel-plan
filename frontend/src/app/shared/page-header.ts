import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/**
 * Back-office page header: the page title (h1), one line under it, and the page's main action on
 * the right (projected content). On a narrow screen the action goes under the text.
 */
@Component({
  selector: 'app-page-header',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'page-header' },
  template: `
    <div class="page-header__text">
      <h1 class="page-header__title">{{ title() }}</h1>
      @if (lead()) {
        <p class="page-header__lead">{{ lead() }}</p>
      }
    </div>
    <div class="page-header__action"><ng-content /></div>
  `,
  styles: `
    :host {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      justify-content: space-between;
      gap: 0.75rem 1.5rem;
      margin-bottom: 1.5rem;
    }

    .page-header__text {
      min-width: 0;
      flex: 1 1 18rem;
      overflow-wrap: anywhere;
    }

    .page-header__title {
      margin: 0 0 0.25rem;
      font-size: clamp(1.5rem, 1.25rem + 1vw, 2rem);
      font-weight: 800;
    }

    .page-header__lead {
      margin: 0;
      color: var(--bs-secondary-color);
    }

    .page-header__action:empty {
      display: none;
    }
  `,
})
export class PageHeader {
  readonly title = input.required<string>();
  readonly lead = input('');
}
