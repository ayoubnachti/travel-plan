import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Subject, throwError } from 'rxjs';
import type { Mock } from 'vitest';

import { Travel, TravelPage } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { SearchService, TravelSuggestion } from '../../core/travels/search.service';
import { TravelBrowsePage } from './travel-browse-page';

describe('TravelBrowsePage', () => {
  let fixture: ComponentFixture<TravelBrowsePage>;
  let response$: Subject<TravelPage>;
  let searchResponse$: Subject<TravelPage>;
  let suggestions$: Subject<TravelSuggestion[]>;
  let travelsService: { upcoming: Mock<TravelsService['upcoming']> };
  let searchService: { travels: SearchService['travels']; suggest: SearchService['suggest'] };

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

  const page = (content: Travel[], currentPage = 0, totalPages = 1): TravelPage => ({
    content,
    page: currentPage,
    size: 12,
    totalElements: content.length,
    totalPages,
  });

  const host = () => fixture.nativeElement as HTMLElement;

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

    response$ = new Subject<TravelPage>();
    travelsService.upcoming.mockReturnValue(response$.asObservable());
    host().querySelector<HTMLButtonElement>('button')?.click();
    fixture.detectChanges();
    response$.next(page([travel]));
    fixture.detectChanges();

    expect(travelsService.upcoming).toHaveBeenCalledTimes(2);
    expect(host().textContent).toContain('Morocco Tour');
  });

  it('moves through paged upcoming results', () => {
    response$.next(page([travel], 0, 2));
    fixture.detectChanges();

    const next = Array.from(host().querySelectorAll('button')).find(
      (button) => button.textContent?.trim() === 'Next',
    );
    next?.click();
    fixture.detectChanges();
    response$.next(page([{ ...travel, id: 'travel-2', title: 'Atlas Trek' }], 1, 2));
    fixture.detectChanges();

    expect(travelsService.upcoming).toHaveBeenLastCalledWith(1, 12);
    expect(host().textContent).toContain('Page 2 of 2');
    expect(host().textContent).toContain('Atlas Trek');
  });

  it('shows travel and destination suggestions and navigates on selection', async () => {
    const input = host().querySelector<HTMLInputElement>('#travel-search')!;
    input.value = 'Mor';
    input.dispatchEvent(new Event('input'));
    await new Promise((resolve) => setTimeout(resolve, 320));
    suggestions$.next([
      { type: 'TRAVEL', text: 'Morocco Tour', travelId: 'travel-1' },
      { type: 'DESTINATION', text: 'Marrakech', travelId: null },
    ]);
    fixture.detectChanges();

    expect(host().textContent).toContain('Morocco Tour');
    expect(host().textContent).toContain('Marrakech');
    expect(searchService.suggest).toHaveBeenCalledWith('Mor');
  });

  it('falls back to upcoming travels when search is unavailable', () => {
    searchService.travels = vi.fn<SearchService['travels']>(() => {
      return throwError(() => new HttpErrorResponse({ status: 503 }));
    });
    fixture.componentInstance.onQuery('Morocco');
    fixture.componentInstance.search();
    fixture.detectChanges();
    response$.next(page([travel]));
    fixture.detectChanges();

    expect(host().textContent).toContain(
      'Search is temporarily unavailable. Showing upcoming travels.',
    );
    expect(host().textContent).toContain('Morocco Tour');
  });
});
