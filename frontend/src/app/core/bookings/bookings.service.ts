import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { AddBookingRequest, Booking, MyTrip } from './booking.models';

@Injectable({
  providedIn: 'root',
})
export class BookingsService {
  private readonly http = inject(HttpClient);
  private readonly bookingsUrl = '/api/bookings';

  listForTravel(travelId: string): Observable<Booking[]> {
    const params = new HttpParams().set('travelId', travelId);
    return this.http.get<Booking[]>(this.bookingsUrl, { params });
  }

  /** My trips: all my bookings, whatever the status, latest departure first. */
  myTrips(): Observable<MyTrip[]> {
    return this.http.get<MyTrip[]>(`${this.bookingsUrl}/me`);
  }

  add(request: AddBookingRequest): Observable<Booking> {
    return this.http.post<Booking>(this.bookingsUrl, request);
  }

  remove(bookingId: string): Observable<void> {
    return this.http.delete<void>(`${this.bookingsUrl}/${bookingId}`);
  }
}
