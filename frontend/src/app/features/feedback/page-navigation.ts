import { Component, input, output } from '@angular/core';

@Component({
  selector: 'app-page-navigation',
  template: `<nav class="d-flex align-items-center gap-2" aria-label="Result pages">
    <button
      class="btn btn-sm btn-outline-secondary"
      (click)="pageChange.emit(page() - 1)"
      [disabled]="page() < 1"
    >
      Previous
    </button>
    <span>Page {{ page() + 1 }} of {{ totalPages() }}</span>
    <button
      class="btn btn-sm btn-outline-secondary"
      (click)="pageChange.emit(page() + 1)"
      [disabled]="page() + 1 >= totalPages()"
    >
      Next
    </button>
  </nav>`,
})
export class PageNavigation {
  readonly page = input.required<number>();
  readonly totalPages = input.required<number>();
  readonly pageChange = output<number>();
}
