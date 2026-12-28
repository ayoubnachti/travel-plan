import { CommonModule } from '@angular/common';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { Subject, catchError, of, switchMap, timer } from 'rxjs';

import { problemMessage } from '../../core/http/problem-message';
import { Travel, TravelPage } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { SearchService, TravelSuggestion } from '../../core/travels/search.service';

const PAGE_SIZE = 12;

@Component({
  selector: 'app-travel-browse-page',
  imports: [CommonModule, RouterLink],
  styleUrl: './travel-browse-page.scss',
  templateUrl: './travel-browse-page.html',
})
export class TravelBrowsePage {
  private readonly travelsService = inject(TravelsService);
  private readonly searchService = inject(SearchService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  readonly travels = signal<Travel[]>([]);
  readonly page = signal(0);
  readonly totalPages = signal(0);
  readonly loading = signal(false);
  readonly errorMessage = signal('');
  readonly query = signal('');
  readonly suggestions = signal<TravelSuggestion[]>([]);
  readonly activeSuggestion = signal(-1);
  readonly fallbackMessage = signal('');
  readonly activeSearch = signal('');
  private readonly queryChanges = new Subject<string>();
  /** Number of the latest list request (upcoming or search): an older response is ignored. */
  private listRequest = 0;

  constructor() {
    this.queryChanges
      .pipe(
        switchMap((q) =>
          timer(300).pipe(
            switchMap(() =>
              q.trim().length >= 2
                ? this.searchService.suggest(q.trim()).pipe(
                    catchError((error: unknown) => {
                      this.searchFailed(error);
                      return of([]);
                    }),
                  )
                : of([]),
            ),
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe({
        next: (items) => {
          this.suggestions.set(items);
          this.activeSuggestion.set(-1);
        },
        error: (error: unknown) => this.searchFailed(error),
      });
    this.load();
  }

  onQuery(value: string): void {
    this.query.set(value);
    this.fallbackMessage.set('');
    this.queryChanges.next(value);
    // The box was emptied after a search: back to all upcoming travels.
    if (!value.trim() && this.activeSearch()) this.load(0);
  }

  onSearchKeydown(event: KeyboardEvent): void {
    if (event.key === 'ArrowDown' && this.suggestions().length) {
      event.preventDefault();
      this.activeSuggestion.set((this.activeSuggestion() + 1) % this.suggestions().length);
    } else if (event.key === 'ArrowUp' && this.suggestions().length) {
      event.preventDefault();
      this.activeSuggestion.set(
        (this.activeSuggestion() + this.suggestions().length - 1) % this.suggestions().length,
      );
    } else if (event.key === 'Enter') {
      event.preventDefault();
      const selected = this.suggestions()[this.activeSuggestion()];
      if (selected) this.chooseSuggestion(selected);
      else this.search();
    } else if (event.key === 'Escape') {
      this.suggestions.set([]);
    }
  }

  chooseSuggestion(item: TravelSuggestion): void {
    this.suggestions.set([]);
    if (item.type === 'TRAVEL' && item.travelId) {
      void this.router.navigate(['/browse', item.travelId]);
    } else {
      this.query.set(item.text);
      this.runSearch(item.text);
    }
  }

  search(): void {
    const q = this.query().trim();
    if (q) {
      this.runSearch(q);
    } else {
      // Search with an empty box: all upcoming travels, from the first page.
      this.queryChanges.next('');
      this.suggestions.set([]);
      this.load(0);
    }
  }

  private runSearch(q: string, page = 0): void {
    const request = ++this.listRequest;
    this.queryChanges.next('');
    this.suggestions.set([]);
    this.loading.set(true);
    this.errorMessage.set('');
    this.fallbackMessage.set('');
    this.activeSearch.set(q);
    this.searchService.travels(q, page, PAGE_SIZE).subscribe({
      next: (result) => {
        if (request !== this.listRequest) return;
        this.travels.set(result.content);
        this.page.set(result.page);
        this.totalPages.set(result.totalPages);
        this.loading.set(false);
      },
      error: (error: unknown) => {
        if (request === this.listRequest) this.searchFailed(error);
      },
    });
  }

  private searchFailed(error: unknown): void {
    this.queryChanges.next('');
    this.suggestions.set([]);
    if (error instanceof HttpErrorResponse && (error.status === 503 || error.status === 504)) {
      this.fallbackMessage.set('Search is temporarily unavailable. Showing upcoming travels.');
      this.load(0);
    } else {
      this.errorMessage.set(problemMessage(error, 'Unable to search travels.'));
      this.loading.set(false);
    }
  }

  load(page = this.page()): void {
    const request = ++this.listRequest;
    this.activeSearch.set('');
    this.loading.set(true);
    this.errorMessage.set('');

    this.travelsService.upcoming(page, PAGE_SIZE).subscribe({
      next: (result: TravelPage) => {
        if (request !== this.listRequest) return;
        this.travels.set(result.content);
        this.page.set(result.page);
        this.totalPages.set(result.totalPages);
        this.loading.set(false);
      },
      error: (error: unknown) => {
        if (request !== this.listRequest) return;
        this.errorMessage.set(problemMessage(error, 'Unable to load travels.'));
        this.loading.set(false);
      },
    });
  }

  previousPage(): void {
    if (this.page() > 0) {
      if (this.activeSearch()) this.runSearch(this.activeSearch(), this.page() - 1);
      else this.load(this.page() - 1);
    }
  }

  nextPage(): void {
    if (this.page() + 1 < this.totalPages()) {
      if (this.activeSearch()) this.runSearch(this.activeSearch(), this.page() + 1);
      else this.load(this.page() + 1);
    }
  }

  destinationNames(travel: Travel): string {
    return travel.destinations.map((destination) => destination.name).join(', ');
  }
}
