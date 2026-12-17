import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { TravelsService } from './travels.service';
import { Travel } from './travel.models';

describe('TravelsService', () => {
  let service: TravelsService;
  let httpTesting: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });

    service = TestBed.inject(TravelsService);
    httpTesting = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpTesting.verify();
  });

  it('should fetch travels assigned to a manager', () => {
    const travels: Travel[] = [
      {
        id: 'travel-1',
        title: 'Morocco Tour',
        description: 'A trip across Morocco',
        startDate: '2027-01-10',
        endDate: '2027-01-15',
        durationDays: 5,
        capacity: 20,
        managerId: 'manager-1',
        version: 0,
        destinations: [{ id: 'destination-1', name: 'Marrakech' }],
        activities: [],
        accommodations: [],
        transports: [],
      },
    ];

    service.listByManager('manager-1').subscribe((response) => {
      expect(response).toEqual(travels);
    });

    const request = httpTesting.expectOne(
      (req) => req.url === '/api/travels' && req.params.get('managerId') === 'manager-1',
    );

    expect(request.request.method).toBe('GET');
    request.flush(travels);
  });

  it('should reassign all travels from one manager to another', () => {
    const body = {
      fromManagerId: 'manager-1',
      toManagerId: 'manager-2',
    };

    service.reassignManager(body.fromManagerId, body.toManagerId).subscribe((response) => {
      expect(response).toEqual({ reassigned: 3 });
    });

    const request = httpTesting.expectOne('/api/travels/reassign');

    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);

    request.flush({ reassigned: 3 });
  });

  it('should fetch all travels', () => {
    const travels: Travel[] = [
      {
        id: 'travel-1',
        title: 'Morocco Tour',
        description: 'A trip',
        startDate: '2027-01-10',
        endDate: '2027-01-15',
        durationDays: 5,
        capacity: 20,
        managerId: 'manager-1',
        version: 0,
        destinations: [],
        activities: [],
        accommodations: [],
        transports: [],
      },
    ];

    service.listAll().subscribe((response) => {
      expect(response).toEqual(travels);
    });

    const request = httpTesting.expectOne('/api/travels');
    expect(request.request.method).toBe('GET');
    request.flush(travels);
  });
});
