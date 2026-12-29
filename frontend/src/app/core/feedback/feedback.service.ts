import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

export interface Feedback {
  id: string;
  travelId: string;
  userId?: string | null;
  rating: number;
  comment: string | null;
  createdAt: string;
  travelTitle?: string | null;
  userName?: string | null;
}
export interface Report {
  id: string;
  reporterId?: string | null;
  targetType: 'TRAVEL' | 'MANAGER' | 'TRAVELER';
  targetId: string;
  reason: string;
  createdAt: string;
  travelTitle?: string | null;
  reporterName?: string | null;
  targetName?: string | null;
}
export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}
export interface TravelerStats {
  pastTrips: { travelId: string; title: string; startDate: string; endDate: string }[];
  cancellations: number;
  feedback: Feedback[];
  reports?: Report[];
  preferredPaymentMethod: string | null;
}
export interface ManagerStats {
  travelCount: number;
  travelerCount: number;
  averageRating: number;
  ratingCount: number;
  reportCount: number;
}

@Injectable({ providedIn: 'root' })
export class FeedbackService {
  private readonly http = inject(HttpClient);
  rate(travelId: string, rating: number, comment: string): Observable<Feedback> {
    return this.http.post<Feedback>('/api/feedback', { travelId, rating, comment });
  }
  feedback(
    params: { travelId?: string; managerId?: string; page?: number } = {},
  ): Observable<Page<Feedback>> {
    let query = new HttpParams().set('page', params.page ?? 0).set('size', 20);
    if (params.travelId) query = query.set('travelId', params.travelId);
    if (params.managerId) query = query.set('managerId', params.managerId);
    return this.http.get<Page<Feedback>>('/api/feedback', { params: query });
  }
  report(targetType: Report['targetType'], targetId: string, reason: string): Observable<Report> {
    return this.http.post<Report>('/api/reports', { targetType, targetId, reason });
  }
  reports(page = 0): Observable<Page<Report>> {
    return this.http.get<Page<Report>>('/api/reports', { params: { page, size: 20 } });
  }
  manager(id: string): Observable<ManagerStats> {
    return this.http.get<ManagerStats>(`/api/stats/managers/${id}`);
  }
  traveler(id: string): Observable<TravelerStats> {
    return this.http.get<TravelerStats>(`/api/stats/travelers/${id}`);
  }
}
