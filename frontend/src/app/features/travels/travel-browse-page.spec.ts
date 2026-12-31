import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { Subject, throwError } from 'rxjs';
import type { Mock } from 'vitest';

import { Travel, TravelPage } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { SearchService, TravelSuggestion } from '../../core/travels/search.service';
import {
  RecommendationsService,
  TravelRecommendation,
} from '../../core/travels/recommendations.service';
import { of } from 'rxjs';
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
  let recommendationsService: { list: Mock<RecommendationsService['list']> };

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

  /** A key pressed on an element, like a user. */
  const press = (element: HTMLElement, key: string) => {
    element.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));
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
    recommendationsService = { list: vi.fn<RecommendationsService['list']>(() => of([])) };

    await TestBed.configureTestingModule({
      imports: [TravelBrowsePage],
      providers: [
        provideRouter([]),
        { provide: TravelsService, useValue: travelsService },
        { provide: SearchService, useValue: searchService },
        { provide: RecommendationsService, useValue: recommendationsService },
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
    expect(host().textContent?.replace(/\s+/g, ' ')).toContain('Jan 10, 2027 – Jan 15, 2027');
    expect(host().textContent).toContain('Marrakech');
    expect(host().textContent).toContain('€499.99');
    expect(host().querySelector('a[href="/browse/travel-1"]')?.textContent?.trim()).toBe(
      'View details',
    );
  });

  it('shows recommendation reasons when the recommendation API succeeds', () => {
    const recommended: TravelRecommendation = {
      id: 'recommended-1',
      title: 'Desert week',
      description: null,
      startDate: '2027-02-01',
      endDate: '2027-02-07',
      durationDays: 7,
      capacity: 8,
      price: 600,
      managerId: 'manager-1',
      destinations: [{ name: 'Merzouga' }],
      activities: [{ type: 'Hiking', name: 'Dune walk' }],
      accommodations: [],
      transports: [],
      reasons: ['Destination: Merzouga'],
    };
    recommendationsService.list.mockReturnValue(of([recommended]));
    fixture = TestBed.createComponent(TravelBrowsePage);
    fixture.detectChanges();

    expect(host().textContent).toContain('Recommended for you');
    expect(host().textContent).toContain('Destination: Merzouga');
    expect(host().querySelector('a[href="/browse/recommended-1"]')).not.toBeNull();
  });

  it('hides recommendations when the recommendation API is unavailable', () => {
    recommendationsService.list.mockReturnValue(throwError(() => httpError(503)));
    fixture = TestBed.createComponent(TravelBrowsePage);
    fixture.detectChanges();

    expect(host().textContent).not.toContain('Recommended for you');
    expect(host().textContent).toContain('Browse travels');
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

  it('opens the travel focused with ArrowDown through the button click (what Enter does)', async () => {
    const router = TestBed.inject(Router);
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    await showSuggestions();

    press(input(), 'ArrowDown');
    expect(document.activeElement).toBe(button('Travel Morocco Tour'));

    // A browser turns Enter on a focused button into its click; jsdom does not, so click it.
    (document.activeElement as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(navigate).toHaveBeenCalledWith(['/browse', 'travel-1']);
  });

  it('moves the focus through the suggestions with the arrows and wraps around', async () => {
    await showSuggestions();
    const first = button('Travel Morocco Tour')!;
    const last = button('Destination Marrakech')!;

    press(input(), 'ArrowUp');
    expect(document.activeElement).toBe(last);
    press(last, 'ArrowDown');
    expect(document.activeElement).toBe(first);
    press(first, 'ArrowUp');
    expect(document.activeElement).toBe(last);
    press(last, 'ArrowUp');
    expect(document.activeElement).toBe(first);
    press(first, 'ArrowDown');
    expect(document.activeElement).toBe(last);
  });

  it('closes the list and goes back to the box on Escape in a suggestion', async () => {
    await showSuggestions();
    press(input(), 'ArrowDown');

    press(document.activeElement as HTMLElement, 'Escape');

    expect(host().querySelector('#travel-suggestions')).toBeNull();
    expect(document.activeElement).toBe(input());
  });

  it('closes the list on Escape in the box', async () => {
    await showSuggestions();

    press(input(), 'Escape');

    expect(host().querySelector('#travel-suggestions')).toBeNull();
  });

  it('runs the search on Enter in the box, even with suggestions open', async () => {
    await showSuggestions();

    press(input(), 'Enter');

    expect(searchService.travels).toHaveBeenCalledWith('Mor', 0, 12);
    expect(host().querySelector('#travel-suggestions')).toBeNull();
  });

  it('ignores the arrows in the box when there are no suggestions', () => {
    response$.next(page([travel]));
    fixture.detectChanges();

    press(input(), 'ArrowDown');
    press(input(), 'ArrowUp');

    expect(document.activeElement).not.toBeInstanceOf(HTMLButtonElement);
  });

  it('sends no suggest call for a 1-letter query', async () => {
    type('M');
    await pastDebounce();
    fixture.detectChanges();

    expect(searchService.suggest).not.toHaveBeenCalled();
    expect(host().querySelector('#travel-suggestions')).toBeNull();
  });

  it('shows the message of a search error that is not 503 or 504', () => {
    response$.next(page([travel]));
    searchService.travels.mockReturnValue(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 400,
            error: { status: 400, detail: 'Invalid request parameters.' },
          }),
      ),
    );
    type('Morocco');
    button('Search')!.click();
    fixture.detectChanges();

    expect(host().textContent).toContain('Invalid request parameters.');
    expect(host().textContent).not.toContain(FALLBACK);
    expect(travelsService.upcoming).toHaveBeenCalledTimes(1);
  });

  it('goes back to the previous page of upcoming travels', () => {
    response$.next(page([travel], 0, 2));
    fixture.detectChanges();
    button('Next')!.click();
    response$.next(page([atlas], 1, 2));
    fixture.detectChanges();

    button('Previous')!.click();
    response$.next(page([travel], 0, 2));
    fixture.detectChanges();

    expect(travelsService.upcoming).toHaveBeenLastCalledWith(0, 12);
    expect(host().textContent).toContain('Page 1 of 2');
  });

  it('ignores a search error that arrives after the box was emptied', () => {
    response$.next(page([travel]));
    type('Atlas');
    button('Search')!.click();
    fixture.detectChanges();

    nextUpcoming();
    type('');
    response$.next(page([travel]));
    searchResponse$.error(httpError(503)); // late
    fixture.detectChanges();

    expect(host().textContent).not.toContain(FALLBACK);
    expect(travelsService.upcoming).toHaveBeenCalledTimes(2);
    expect(host().textContent).toContain('Morocco Tour');
  });

  it('leaves the focus alone for other keys on a suggestion', async () => {
    await showSuggestions();
    press(input(), 'ArrowDown');
    const focused = document.activeElement;

    press(focused as HTMLElement, 'a');

    expect(document.activeElement).toBe(focused);
    expect(host().querySelector('#travel-suggestions')).not.toBeNull();
  });

  it('moves to the next and previous page inside a search', () => {
    searchAtlas(0, 2);
    expect(host().textContent).toContain('Page 1 of 2');

    searchResponse$ = new Subject<TravelPage>();
    searchService.travels.mockReturnValue(searchResponse$.asObservable());
    button('Next')!.click();
    fixture.detectChanges();
    searchResponse$.next(page([travel], 1, 2));
    fixture.detectChanges();

    expect(searchService.travels).toHaveBeenLastCalledWith('Atlas', 1, 12);
    expect(host().textContent).toContain('Page 2 of 2');

    searchResponse$ = new Subject<TravelPage>();
    searchService.travels.mockReturnValue(searchResponse$.asObservable());
    button('Previous')!.click();
    fixture.detectChanges();
    searchResponse$.next(page([atlas], 0, 2));
    fixture.detectChanges();

    expect(searchService.travels).toHaveBeenLastCalledWith('Atlas', 0, 12);
    expect(host().textContent).toContain('Page 1 of 2');
    expect(travelsService.upcoming).toHaveBeenCalledTimes(1);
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
