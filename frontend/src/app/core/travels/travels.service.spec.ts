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

  it('should fetch a page of upcoming travels', () => {
    const response = {
      content: [],
      page: 2,
      size: 12,
      totalElements: 27,
      totalPages: 3,
    };

    service.upcoming(2, 12).subscribe((page) => {
      expect(page).toEqual(response);
    });

    const request = httpTesting.expectOne(
      (req) => req.url === '/api/travels/upcoming' && req.params.get('page') === '2',
    );
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('size')).toBe('12');
    request.flush(response);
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
        price: 499.99,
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
        price: 499.99,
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

  it('should get a travel by ID', () => {
    const travel: Travel = {
      id: 'travel-1',
      title: 'Morocco Tour',
      description: null,
      startDate: '2027-01-10',
      endDate: '2027-01-15',
      durationDays: 6,
      capacity: 20,
      price: 499.99,
      managerId: 'manager-1',
      version: 0,
      destinations: [],
      activities: [],
      accommodations: [],
      transports: [],
    };

    service.get('travel-1').subscribe((response) => {
      expect(response).toEqual(travel);
    });

    const request = httpTesting.expectOne('/api/travels/travel-1');
    expect(request.request.method).toBe('GET');
    request.flush(travel);
  });

  it('should create a travel with child entities', () => {
    const body = {
      title: 'Morocco Tour',
      description: 'A trip',
      startDate: '2027-01-10',
      endDate: '2027-01-15',
      capacity: 20,
      price: 499.99,
      managerId: 'manager-1',
      destinations: [{ name: 'Marrakech' }],
      activities: [{ type: 'CULTURAL', name: 'Medina' }],
      accommodations: [{ type: 'HOTEL', name: 'Riad' }],
      transports: [{ type: 'BUS', name: 'Minibus' }],
    };

    service.create(body).subscribe();

    const request = httpTesting.expectOne('/api/travels');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    request.flush({ id: 'travel-1', ...body, durationDays: 6, version: 0 });
  });

  it('should update a travel with optimistic locking version', () => {
    const body = {
      title: 'Updated Tour',
      description: null,
      startDate: '2027-01-10',
      endDate: '2027-01-16',
      capacity: 25,
      price: 499.99,
      managerId: 'manager-1',
      version: 3,
      destinations: [{ name: 'Fes' }],
      activities: [],
      accommodations: [],
      transports: [],
    };

    service.update('travel-1', body).subscribe();

    const request = httpTesting.expectOne('/api/travels/travel-1');
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual(body);
    request.flush({ id: 'travel-1', ...body, durationDays: 7 });
  });

  it('should delete a travel', () => {
    service.delete('travel-1').subscribe();

    const request = httpTesting.expectOne('/api/travels/travel-1');
    expect(request.request.method).toBe('DELETE');
    request.flush(null, { status: 204, statusText: 'No Content' });
  });
});
