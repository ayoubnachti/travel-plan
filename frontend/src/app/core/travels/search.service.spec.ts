import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { SearchService, TravelSuggestion } from './search.service';
import { TravelPage } from './travel.models';

describe('SearchService', () => {
  let service: SearchService;
  let httpTesting: HttpTestingController;

  const emptyPage = (page: number, size: number): TravelPage => ({
    content: [],
    page,
    size,
    totalElements: 0,
    totalPages: 0,
  });

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });

    service = TestBed.inject(SearchService);
    httpTesting = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpTesting.verify();
  });

  it('should fetch suggestions for a query', () => {
    const suggestions: TravelSuggestion[] = [
      { type: 'TRAVEL', text: 'Desert week', travelId: 'travel-1' },
      { type: 'DESTINATION', text: 'Merzouga', travelId: null },
    ];

    service.suggest('de').subscribe((response) => {
      expect(response).toEqual(suggestions);
    });

    const request = httpTesting.expectOne((req) => req.url === '/api/search/suggest');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('q')).toBe('de');
    expect(request.request.params.keys()).toEqual(['q']);
    request.flush(suggestions);
  });

  it('should search travels with the default page and size', () => {
    const response = emptyPage(0, 12);

    service.travels('desert').subscribe((page) => {
      expect(page).toEqual(response);
    });

    const request = httpTesting.expectOne((req) => req.url === '/api/search/travels');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('q')).toBe('desert');
    expect(request.request.params.get('page')).toBe('0');
    expect(request.request.params.get('size')).toBe('12');
    request.flush(response);
  });

  it('should search travels with an explicit page and size', () => {
    const response = emptyPage(3, 20);

    service.travels('desert week', 3, 20).subscribe((page) => {
      expect(page).toEqual(response);
    });

    const request = httpTesting.expectOne((req) => req.url === '/api/search/travels');
    expect(request.request.params.get('q')).toBe('desert week');
    expect(request.request.params.get('page')).toBe('3');
    expect(request.request.params.get('size')).toBe('20');
    request.flush(response);
  });
});
