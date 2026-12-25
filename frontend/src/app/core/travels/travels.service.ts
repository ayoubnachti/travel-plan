import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import {
  CreateTravelRequest,
  ReassignTravelsResponse,
  Travel,
  TravelPage,
  UpdateTravelRequest,
} from './travel.models';

@Injectable({
  providedIn: 'root',
})
export class TravelsService {
  private readonly http = inject(HttpClient);
  private readonly travelsUrl = '/api/travels';

  listByManager(managerId: string): Observable<Travel[]> {
    const params = new HttpParams().set('managerId', managerId);

    return this.http.get<Travel[]>(this.travelsUrl, { params });
  }

  reassignManager(fromManagerId: string, toManagerId: string): Observable<ReassignTravelsResponse> {
    return this.http.post<ReassignTravelsResponse>(`${this.travelsUrl}/reassign`, {
      fromManagerId,
      toManagerId,
    });
  }

  listAll(): Observable<Travel[]> {
    return this.http.get<Travel[]>(this.travelsUrl);
  }

  upcoming(page = 0, size = 20): Observable<TravelPage> {
    const params = new HttpParams().set('page', page).set('size', size);

    return this.http.get<TravelPage>(`${this.travelsUrl}/upcoming`, { params });
  }

  get(id: string): Observable<Travel> {
    return this.http.get<Travel>(`${this.travelsUrl}/${id}`);
  }

  create(request: CreateTravelRequest): Observable<Travel> {
    return this.http.post<Travel>(this.travelsUrl, request);
  }

  update(id: string, request: UpdateTravelRequest): Observable<Travel> {
    return this.http.put<Travel>(`${this.travelsUrl}/${id}`, request);
  }

  delete(id: string): Observable<void> {
    return this.http.delete<void>(`${this.travelsUrl}/${id}`);
  }
}
