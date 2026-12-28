import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { Subject, throwError } from 'rxjs';
import type { Mock } from 'vitest';

import { Travel, TravelPage } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { SearchService, TravelSuggestion } from '../../core/travels/search.service';
import { TravelBrowsePage } from './travel-browse-page';

const FALLBACK = 'Search is temporarily unavailable. Showing upcoming travels.';

describe('TravelBrowsePage', () => {
  let fixture: ComponentFixture<TravelBrowsePage>;
  let response$: Subject<TravelPage>;
  let searchResponse$: Subject<TravelPage>;
  let suggestions$: Subject<TravelSuggestion[]>;
  let travelsService: { upcoming: Mock<TravelsService['upcoming']> };
  let searchService: {
    travels: Mock<SearchService['travels']>;
    suggest: Mock<SearchService['suggest']>;
  };

  const travel: Travel = {
    id: 'travel-1',
    title: 'Morocco Tour',
    description: 'Marrakech and Sahara',
    startDate: '2027-01-10',
    endDate: '2027-01-15',
    durationDays: 6,
    capacity: 20,
    price: 499.99,
    managerId: 'manager-1',
    version: 1,
    destinations: [{ id: 'destination-1', name: 'Marrakech' }],
    activities: [],
    accommodations: [],
    transports: [],
  };
  const atlas: Travel = { ...travel, id: 'travel-2', title: 'Atlas Trek' };

  const page = (content: Travel[], currentPage = 0, totalPages = 1): TravelPage => ({
    content,
    page: currentPage,
    size: 12,
    totalElements: content.length,
    totalPages,
  });

  const host = () => fixture.nativeElement as HTMLElement;
  const input = () => host().querySelector<HTMLInputElement>('#travel-search')!;
  /** A button by its visible text (whitespace collapsed: suggestions are a badge plus a text). */
  const button = (text: string) =>
    Array.from(host().querySelectorAll('button')).find(
      (candidate) => candidate.textContent?.replace(/\s+/g, ' ').trim() === text,
    );
  const httpError = (status: number) => new HttpErrorResponse({ status });

  /** Types in the search box, like a user. */
  const type = (value: string) => {
    input().value = value;
    input().dispatchEvent(new Event('input'));
    fixture.detectChanges();
  };

  /** Waits past the 300 ms pause before suggestions are asked for. */
  const pastDebounce = () => new Promise((resolve) => setTimeout(resolve, 320));

  const showSuggestions = async () => {
    type('Mor');
    await pastDebounce();
    suggestions$.next([
      { type: 'TRAVEL', text: 'Morocco Tour', travelId: 'travel-1' },
      { type: 'DESTINATION', text: 'Marrakech', travelId: null },
    ]);
    fixture.detectChanges();
  };

  /** Upcoming travels on screen, then a search for "Atlas" answered with `atlas`. */
  const searchAtlas = (currentPage = 0, totalPages = 1) => {
    response$.next(page([travel]));
    type('Atlas');
    button('Search')!.click();
    fixture.detectChanges();
    searchResponse$.next(page([atlas], currentPage, totalPages));
    fixture.detectChanges();
  };

  /** The next call to upcoming answers on a new subject, so the test controls that answer only. */
  const nextUpcoming = () => {
    response$ = new Subject<TravelPage>();
    travelsService.upcoming.mockReturnValue(response$.asObservable());
  };

  beforeEach(async () => {
    response$ = new Subject<TravelPage>();
    searchResponse$ = new Subject<TravelPage>();
    suggestions$ = new Subject<TravelSuggestion[]>();
    travelsService = {
      upcoming: vi.fn<TravelsService['upcoming']>(() => response$.asObservable()),
    };
    searchService = {
      travels: vi.fn<SearchService['travels']>(() => searchResponse$.asObservable()),
      suggest: vi.fn<SearchService['suggest']>(() => suggestions$.asObservable()),
    };

    await TestBed.configureTestingModule({
      imports: [TravelBrowsePage],
      providers: [
        provideRouter([]),
        { provide: TravelsService, useValue: travelsService },
        { provide: SearchService, useValue: searchService },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(TravelBrowsePage);
    fixture.detectChanges();
  });

  it('loads upcoming travel cards with prices and detail links', () => {
    response$.next(page([travel]));
    fixture.detectChanges();

    expect(travelsService.upcoming).toHaveBeenCalledWith(0, 12);
    expect(host().textContent).toContain('Morocco Tour');
    expect(host().textContent).toContain('2027-01-10 – 2027-01-15');
    expect(host().textContent).toContain('Marrakech');
    expect(host().textContent).toContain('€499.99');
    expect(host().querySelector('a[href="/browse/travel-1"]')?.textContent?.trim()).toBe(
      'View details',
    );
  });

  it('shows loading and empty states', () => {
    expect(host().textContent).toContain('Loading travels...');

    response$.next(page([]));
    fixture.detectChanges();

    expect(host().textContent).toContain('No upcoming travels found.');
  });

  it('shows the server error and retries the current page', () => {
    response$.error(
      new HttpErrorResponse({
        status: 503,
        error: { status: 503, detail: 'Travel service unavailable.' },
      }),
    );
    fixture.detectChanges();

    expect(host().textContent).toContain('Travel service unavailable.');

    nextUpcoming();
    button('Retry')!.click();
    fixture.detectChanges();
    response$.next(page([travel]));
    fixture.detectChanges();

    expect(travelsService.upcoming).toHaveBeenCalledTimes(2);
    expect(host().textContent).toContain('Morocco Tour');
  });

  it('moves through paged upcoming results', () => {
    response$.next(page([travel], 0, 2));
    fixture.detectChanges();

    button('Next')?.click();
    fixture.detectChanges();
    response$.next(page([atlas], 1, 2));
    fixture.detectChanges();

    expect(travelsService.upcoming).toHaveBeenLastCalledWith(1, 12);
    expect(host().textContent).toContain('Page 2 of 2');
    expect(host().textContent).toContain('Atlas Trek');
  });

  it('shows travel and destination suggestions after a pause and opens a travel on click', async () => {
    const router = TestBed.inject(Router);
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);

    await showSuggestions();

    expect(searchService.suggest).toHaveBeenCalledWith('Mor');
    expect(host().textContent).toContain('Morocco Tour');
    expect(host().textContent).toContain('Marrakech');

    button('Travel Morocco Tour')!.click();
    fixture.detectChanges();

    expect(navigate).toHaveBeenCalledWith(['/browse', 'travel-1']);
    expect(host().querySelector('#travel-suggestions')).toBeNull();
  });

  it('opens the travel chosen with the arrow keys and Enter', async () => {
    const router = TestBed.inject(Router);
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    await showSuggestions();

    input().dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown' }));
    fixture.detectChanges();
    expect(button('Travel Morocco Tour')!.classList).toContain('active');

    input().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
    fixture.detectChanges();

    expect(navigate).toHaveBeenCalledWith(['/browse', 'travel-1']);
  });

  it('runs a search when a DESTINATION suggestion is chosen', async () => {
    await showSuggestions();

    button('Destination Marrakech')!.click();
    fixture.detectChanges();
    searchResponse$.next(page([travel]));
    fixture.detectChanges();

    expect(searchService.travels).toHaveBeenCalledWith('Marrakech', 0, 12);
    expect(input().value).toBe('Marrakech');
    expect(host().querySelector('#travel-suggestions')).toBeNull();
    expect(host().textContent).toContain('Morocco Tour');
  });

  it('shows all upcoming travels from page 0 again when the box is emptied after a search', () => {
    searchAtlas();
    expect(host().textContent).toContain('Atlas Trek');

    nextUpcoming();
    type('');
    response$.next(page([travel]));
    fixture.detectChanges();

    expect(travelsService.upcoming).toHaveBeenLastCalledWith(0, 12);
    expect(host().textContent).toContain('Morocco Tour');
    expect(host().textContent).not.toContain('Atlas Trek');
  });

  it('shows all upcoming travels from page 0 when Search is pressed with an empty box', () => {
    searchAtlas();
    input().value = '';
    fixture.componentInstance.query.set('');

    nextUpcoming();
    button('Search')!.click();
    response$.next(page([travel]));
    fixture.detectChanges();

    expect(travelsService.upcoming).toHaveBeenLastCalledWith(0, 12);
    expect(host().textContent).toContain('Morocco Tour');
    expect(searchService.travels).toHaveBeenCalledTimes(1);
  });

  it('ignores a search response that arrives after the box was emptied', () => {
    response$.next(page([travel]));
    type('Atlas');
    button('Search')!.click();
    fixture.detectChanges();

    nextUpcoming();
    type('');
    response$.next(page([travel]));
    fixture.detectChanges();
    searchResponse$.next(page([atlas])); // late
    fixture.detectChanges();

    expect(host().textContent).toContain('Morocco Tour');
    expect(host().textContent).not.toContain('Atlas Trek');
  });

  it('falls back to upcoming travels when search is unavailable', () => {
    searchService.travels.mockReturnValue(throwError(() => httpError(503)));
    fixture.componentInstance.onQuery('Morocco');
    fixture.componentInstance.search();
    fixture.detectChanges();
    response$.next(page([travel]));
    fixture.detectChanges();

    expect(host().textContent).toContain(FALLBACK);
    expect(host().textContent).toContain('Morocco Tour');
  });

  it('falls back to page 0 of upcoming travels when page 2 of a search fails', () => {
    searchAtlas(0, 3);
    searchResponse$ = new Subject<TravelPage>();
    searchService.travels.mockReturnValue(searchResponse$.asObservable());
    button('Next')!.click();
    fixture.detectChanges();
    searchResponse$.next(page([atlas], 1, 3));
    fixture.detectChanges();
    expect(host().textContent).toContain('Page 2 of 3');

    searchService.travels.mockReturnValue(throwError(() => httpError(503)));
    nextUpcoming();
    button('Next')!.click();
    fixture.detectChanges();
    response$.next(page([travel], 0, 1));
    fixture.detectChanges();

    expect(searchService.travels).toHaveBeenLastCalledWith('Atlas', 2, 12);
    expect(travelsService.upcoming).toHaveBeenLastCalledWith(0, 12);
    expect(host().textContent).toContain(FALLBACK);
    expect(host().textContent).toContain('Morocco Tour');
  });

  it('falls back to upcoming travels on a gateway timeout (504) from search', () => {
    response$.next(page([atlas]));
    searchService.travels.mockReturnValue(throwError(() => httpError(504)));
    nextUpcoming();
    type('Morocco');
    button('Search')!.click();
    response$.next(page([travel]));
    fixture.detectChanges();

    expect(travelsService.upcoming).toHaveBeenLastCalledWith(0, 12);
    expect(host().textContent).toContain(FALLBACK);
    expect(host().textContent).toContain('Morocco Tour');
  });

  it('shows the fallback and no suggestions when suggest answers 503', async () => {
    response$.next(page([travel]));
    nextUpcoming();
    type('Mor');
    await pastDebounce();
    suggestions$.error(httpError(503));
    response$.next(page([travel]));
    fixture.detectChanges();

    expect(searchService.suggest).toHaveBeenCalledWith('Mor');
    expect(host().querySelector('#travel-suggestions')).toBeNull();
    expect(travelsService.upcoming).toHaveBeenLastCalledWith(0, 12);
    expect(host().textContent).toContain(FALLBACK);
    expect(host().textContent).toContain('Morocco Tour');
  });
});
