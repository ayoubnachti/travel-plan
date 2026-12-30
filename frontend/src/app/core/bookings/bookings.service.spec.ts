import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { Booking, MyTrip } from './booking.models';
import { BookingsService } from './bookings.service';

describe('BookingsService', () => {
  let service: BookingsService;
  let httpTesting: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(BookingsService);
    httpTesting = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpTesting.verify();
  });

  it('should list bookings for a travel', () => {
    const bookings: Booking[] = [
      {
        id: 'booking-1',
        travelId: 'travel-1',
        userId: 'traveler-1',
        createdAt: '2026-12-17T00:00:00Z',
        status: 'CONFIRMED',
        amountPaid: 0,
        paidWith: null,
        paymentId: null,
        cancelledAt: null,
      },
    ];

    service.listForTravel('travel-1').subscribe((response) => {
      expect(response).toEqual(bookings);
    });

    const request = httpTesting.expectOne(
      (req) => req.url === '/api/bookings' && req.params.get('travelId') === 'travel-1',
    );
    expect(request.request.method).toBe('GET');
    request.flush(bookings);
  });

  it('should add a traveler to a travel', () => {
    const body = { travelId: 'travel-1', userId: 'traveler-1' };

    service.add(body).subscribe();

    const request = httpTesting.expectOne('/api/bookings');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    request.flush({
      id: 'booking-1',
      travelId: 'travel-1',
      userId: 'traveler-1',
      createdAt: '2026-12-17T00:00:00Z',
      status: 'CONFIRMED',
      amountPaid: 0,
      paidWith: null,
      paymentId: null,
      cancelledAt: null,
    });
  });

  it('should load my trips', () => {
    const trips: MyTrip[] = [
      {
        id: 'booking-1',
        travelId: 'travel-1',
        userId: 'traveler-1',
        createdAt: '2026-12-17T00:00:00Z',
        status: 'CONFIRMED',
        amountPaid: 499,
        paidWith: 'PAYPAL',
        paymentId: 'payment-1',
        cancelledAt: null,
        canCancel: true,
        travel: {
          title: 'Desert week',
          startDate: '2027-01-10',
          endDate: '2027-01-16',
          managerId: 'manager-1',
        },
      },
    ];

    service.myTrips().subscribe((response) => {
      expect(response).toEqual(trips);
    });

    const request = httpTesting.expectOne('/api/bookings/me');
    expect(request.request.method).toBe('GET');
    request.flush(trips);
  });

  it('should load the places left on a travel', () => {
    const places = { travelId: 'travel-1', capacity: 12, placesLeft: 4 };

    service.places('travel-1').subscribe((response) => {
      expect(response).toEqual(places);
    });

    const request = httpTesting.expectOne(
      (req) => req.url === '/api/bookings/places' && req.params.get('travelId') === 'travel-1',
    );
    expect(request.request.method).toBe('GET');
    request.flush(places);
  });

  it('should subscribe myself with only the travel id', () => {
    service.subscribe('travel-1').subscribe();

    const request = httpTesting.expectOne('/api/bookings');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ travelId: 'travel-1' });
    request.flush(
      {
        id: 'booking-1',
        travelId: 'travel-1',
        userId: 'traveler-1',
        createdAt: '2026-12-17T00:00:00Z',
        status: 'CONFIRMED',
        amountPaid: 0,
        paidWith: null,
        paymentId: null,
        cancelledAt: null,
      },
      { status: 201, statusText: 'Created' },
    );
  });

  it('should send the payment id when there is one, and pass on a PENDING answer', () => {
    service.subscribe('travel-1', 'payment-1').subscribe((booking) => {
      expect(booking.status).toBe('PENDING');
    });

    const request = httpTesting.expectOne('/api/bookings');
    expect(request.request.body).toEqual({ travelId: 'travel-1', paymentId: 'payment-1' });
    request.flush(
      {
        id: 'booking-1',
        travelId: 'travel-1',
        userId: 'traveler-1',
        createdAt: '2026-12-17T00:00:00Z',
        status: 'PENDING',
        amountPaid: 0,
        paidWith: null,
        paymentId: 'payment-1',
        cancelledAt: null,
      },
      { status: 202, statusText: 'Accepted' },
    );
  });

  it('should remove a booking', () => {
    service.remove('booking-1').subscribe();

    const request = httpTesting.expectOne('/api/bookings/booking-1');
    expect(request.request.method).toBe('DELETE');
    request.flush(null);
  });
});
