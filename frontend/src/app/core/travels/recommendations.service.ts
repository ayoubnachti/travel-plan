import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

export interface TravelRecommendation {
  id: string;
  title: string;
  description: string | null;
  startDate: string;
  endDate: string;
  durationDays: number | null;
  capacity: number;
  price: number;
  managerId: string;
  destinations: { name: string }[];
  activities: { type: string; name: string }[];
  accommodations: { type: string; name: string }[];
  transports: { type: string; name: string }[];
  reasons: string[];
}

@Injectable({ providedIn: 'root' })
export class RecommendationsService {
  private readonly http = inject(HttpClient);

  list(): Observable<TravelRecommendation[]> {
    return this.http.get<TravelRecommendation[]>('/api/recommendations');
  }
}
