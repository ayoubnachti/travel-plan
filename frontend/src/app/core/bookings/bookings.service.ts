import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { AddBookingRequest, Booking, MyTrip, PlacesLeft, SubscribeRequest } from './booking.models';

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

  /** Places left on a travel, for the detail page. */
  places(travelId: string): Observable<PlacesLeft> {
    const params = new HttpParams().set('travelId', travelId);
    return this.http.get<PlacesLeft>(`${this.bookingsUrl}/places`, { params });
  }

  /**
   * Subscribe myself, or finish a `PENDING` booking with the same `paymentId`. The answer's
   * `status` (`CONFIRMED` or `PENDING`) says what happened, not the HTTP code (201, 202 or 200).
   */
  subscribe(travelId: string, paymentId?: string): Observable<Booking> {
    const request: SubscribeRequest = paymentId ? { travelId, paymentId } : { travelId };
    return this.http.post<Booking>(this.bookingsUrl, request);
  }

  /** Admin only: add a traveler to a travel. */
  add(request: AddBookingRequest): Observable<Booking> {
    return this.http.post<Booking>(this.bookingsUrl, request);
  }

  remove(bookingId: string): Observable<void> {
    return this.http.delete<void>(`${this.bookingsUrl}/${bookingId}`);
  }
}
