import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { Feedback, FeedbackService, ManagerStats, Report, TravelerStats } from './feedback.service';

describe('FeedbackService', () => {
  let service: FeedbackService;
  let http: HttpTestingController;
  const feedback: Feedback = {
    id: 'feedback-1',
    travelId: 'travel-1',
    userId: 'traveler-1',
    rating: 5,
    comment: 'Great trip',
    createdAt: '2027-01-18T08:00:00Z',
  };
  const report: Report = {
    id: 'report-1',
    reporterId: 'traveler-1',
    targetType: 'MANAGER',
    targetId: 'manager-1',
    reason: 'Concern',
    createdAt: '2027-01-18T08:00:00Z',
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(FeedbackService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('posts a trip rating and comment', () => {
    service
      .rate('travel-1', 5, 'Great trip')
      .subscribe((result) => expect(result).toEqual(feedback));
    const request = http.expectOne('/api/feedback');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({
      travelId: 'travel-1',
      rating: 5,
      comment: 'Great trip',
    });
    request.flush(feedback);
  });

  it('lists feedback filtered by travel and requested page', () => {
    service.feedback({ travelId: 'travel-1', page: 2 }).subscribe();
    const request = http.expectOne(
      (req) =>
        req.url === '/api/feedback' &&
        req.params.get('travelId') === 'travel-1' &&
        req.params.get('page') === '2' &&
        req.params.get('size') === '20',
    );
    expect(request.request.method).toBe('GET');
    request.flush({ content: [feedback], page: 2, size: 20, totalElements: 1, totalPages: 1 });
  });

  it('lists feedback filtered by manager and defaults to page zero without a filter', () => {
    service.feedback({ managerId: 'manager-1' }).subscribe();
    const managerRequest = http.expectOne(
      (req) => req.url === '/api/feedback' && req.params.get('managerId') === 'manager-1',
    );
    expect(managerRequest.request.params.get('page')).toBe('0');
    managerRequest.flush({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 });

    service.feedback().subscribe();
    const allRequest = http.expectOne(
      (req) =>
        req.url === '/api/feedback' && !req.params.has('managerId') && !req.params.has('travelId'),
    );
    allRequest.flush({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 });
  });

  it('posts a report with its target and reason', () => {
    service
      .report('MANAGER', 'manager-1', 'Concern')
      .subscribe((result) => expect(result).toEqual(report));
    const request = http.expectOne('/api/reports');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({
      targetType: 'MANAGER',
      targetId: 'manager-1',
      reason: 'Concern',
    });
    request.flush(report);
  });

  it('lists reports with page and size', () => {
    service.reports(3).subscribe();
    const request = http.expectOne('/api/reports?page=3&size=20');
    expect(request.request.method).toBe('GET');
    request.flush({ content: [report], page: 3, size: 20, totalElements: 1, totalPages: 1 });
  });

  it('loads manager statistics', () => {
    const stats: ManagerStats = {
      travelCount: 2,
      travelerCount: 10,
      averageRating: 4.5,
      ratingCount: 4,
      reportCount: 1,
    };
    service.manager('manager-1').subscribe((result) => expect(result).toEqual(stats));
    const request = http.expectOne('/api/stats/managers/manager-1');
    expect(request.request.method).toBe('GET');
    request.flush(stats);
  });

  it('loads traveler profile statistics', () => {
    const stats: TravelerStats = {
      pastTrips: [
        {
          travelId: 'travel-1',
          title: 'Desert week',
          startDate: '2027-01-10',
          endDate: '2027-01-16',
        },
      ],
      cancellations: 1,
      feedback: [feedback],
      reports: [report],
      preferredPaymentMethod: 'CARD',
    };
    service.traveler('traveler-1').subscribe((result) => expect(result).toEqual(stats));
    const request = http.expectOne('/api/stats/travelers/traveler-1');
    expect(request.request.method).toBe('GET');
    request.flush(stats);
  });
});
