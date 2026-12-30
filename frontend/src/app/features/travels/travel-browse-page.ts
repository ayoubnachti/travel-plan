import { CommonModule } from '@angular/common';
import {
  Component,
  DestroyRef,
  ElementRef,
  inject,
  signal,
  viewChild,
  viewChildren,
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { Subject, catchError, of, switchMap, timer } from 'rxjs';

import { problemMessage } from '../../core/http/problem-message';
import { Travel, TravelPage } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { SearchService, TravelSuggestion } from '../../core/travels/search.service';
import {
  RecommendationsService,
  TravelRecommendation,
} from '../../core/travels/recommendations.service';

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
  private readonly recommendationsService = inject(RecommendationsService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  readonly travels = signal<Travel[]>([]);
  readonly page = signal(0);
  readonly totalPages = signal(0);
  readonly loading = signal(false);
  readonly errorMessage = signal('');
  readonly query = signal('');
  readonly suggestions = signal<TravelSuggestion[]>([]);
  readonly fallbackMessage = signal('');
  readonly recommendations = signal<TravelRecommendation[]>([]);
  private readonly searchInput = viewChild.required<ElementRef<HTMLInputElement>>('searchInput');
  private readonly suggestionButtons =
    viewChildren<ElementRef<HTMLButtonElement>>('suggestionButton');
  readonly activeSearch = signal('');
  private readonly queryChanges = new Subject<string>();
  /** Number of the latest list request (upcoming or search): an older response is ignored. */
  private listRequest = 0;

  constructor() {
    this.loadRecommendations();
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
      // Never errors: a failed suggest call is caught above.
      .subscribe((items) => this.suggestions.set(items));
    this.load();
  }

  private loadRecommendations(): void {
    this.recommendationsService
      .list()
      .pipe(catchError(() => of([])))
      .subscribe((items) => this.recommendations.set(items));
  }

  onQuery(value: string): void {
    this.query.set(value);
    this.fallbackMessage.set('');
    this.queryChanges.next(value);
    // The box was emptied after a search: back to all upcoming travels.
    if (!value.trim() && this.activeSearch()) this.load(0);
  }

  /** Search box: arrows move the focus into the list, Enter searches, Escape closes the list. */
  onInputKeydown(event: KeyboardEvent): void {
    const count = this.suggestions().length;
    if (event.key === 'ArrowDown' && count) {
      event.preventDefault();
      this.focusSuggestion(0);
    } else if (event.key === 'ArrowUp' && count) {
      event.preventDefault();
      this.focusSuggestion(count - 1);
    } else if (event.key === 'Enter') {
      event.preventDefault();
      this.search();
    } else if (event.key === 'Escape') {
      this.closeSuggestions();
    }
  }

  /**
   * A suggestion button: arrows move the focus and wrap around, Escape closes the list and goes
   * back to the box. Enter is the button's own click.
   */
  onSuggestionKeydown(event: KeyboardEvent, index: number): void {
    const count = this.suggestions().length;
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      this.focusSuggestion((index + 1) % count);
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      this.focusSuggestion((index + count - 1) % count);
    } else if (event.key === 'Escape') {
      event.preventDefault();
      this.closeSuggestions();
      this.searchInput().nativeElement.focus();
    }
  }

  private focusSuggestion(index: number): void {
    this.suggestionButtons()[index]?.nativeElement.focus();
  }

  private closeSuggestions(): void {
    this.queryChanges.next(''); // a pending call must not open the list again
    this.suggestions.set([]);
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
