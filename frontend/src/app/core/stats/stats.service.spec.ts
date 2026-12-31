import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { AdminDashboard, ManagerDashboard } from './stats.models';
import { NAMES_BATCH_SIZE, StatsService } from './stats.service';

describe('StatsService', () => {
  let service: StatsService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(StatsService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads the manager dashboard', () => {
    const answer: ManagerDashboard = {
      totalIncome: 350,
      monthlyIncome: [{ month: '2027-02', income: 350 }],
      travelCount: 1,
      travelerCount: 2,
      travels: [],
    };
    let result: ManagerDashboard | undefined;

    service.managerDashboard().subscribe((value) => (result = value));
    const request = http.expectOne('/api/stats/managers/me');
    expect(request.request.method).toBe('GET');
    request.flush(answer);

    expect(result).toEqual(answer);
  });

  it('reads the admin dashboard', () => {
    const answer: AdminDashboard = {
      monthlyIncome: [],
      travelCount: 0,
      managers: [],
      topTravels: [],
      recentTravels: [],
    };
    let result: AdminDashboard | undefined;

    service.adminDashboard().subscribe((value) => (result = value));
    const request = http.expectOne('/api/stats/admin');
    expect(request.request.method).toBe('GET');
    request.flush(answer);

    expect(result).toEqual(answer);
  });

  it('asks names at most 50 ids at a time, each id once', () => {
    const ids = Array.from({ length: 120 }, (_, index) => `manager-${index}`);
    let result: Map<string, string> | undefined;

    service.names([...ids, 'manager-0']).subscribe((value) => (result = value));
    const requests = http.match((req) => req.url === '/api/users/names');

    expect(requests.map((request) => request.request.params.getAll('ids')?.length)).toEqual([
      NAMES_BATCH_SIZE,
      NAMES_BATCH_SIZE,
      20,
    ]);
    for (const request of requests) {
      request.flush(
        request.request.params
          .getAll('ids')!
          .map((id) => ({ id, fullName: `Name ${id}`, role: 'TRAVEL_MANAGER' })),
      );
    }

    expect(result?.size).toBe(120);
    expect(result?.get('manager-119')).toBe('Name manager-119');
  });

  it('asks nothing when there are no ids', () => {
    let result: Map<string, string> | undefined;

    service.names([]).subscribe((value) => (result = value));

    http.expectNone('/api/users/names');
    expect(result?.size).toBe(0);
  });

  it('fails when one batch fails', () => {
    let failed = false;

    service.names(['manager-1']).subscribe({ error: () => (failed = true) });
    http
      .expectOne((req) => req.url === '/api/users/names')
      .flush(null, { status: 503, statusText: 'Service Unavailable' });

    expect(failed).toBe(true);
  });
});
