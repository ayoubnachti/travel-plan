import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { TravelPage } from './travel.models';

export interface TravelSuggestion {
  type: 'TRAVEL' | 'DESTINATION';
  text: string;
  travelId: string | null;
}

@Injectable({ providedIn: 'root' })
export class SearchService {
  private readonly http = inject(HttpClient);

  suggest(q: string): Observable<TravelSuggestion[]> {
    return this.http.get<TravelSuggestion[]>('/api/search/suggest', {
      params: new HttpParams().set('q', q),
    });
  }

  travels(q: string, page = 0, size = 12): Observable<TravelPage> {
    const params = new HttpParams().set('q', q).set('page', page).set('size', size);
    return this.http.get<TravelPage>('/api/search/travels', { params });
  }
}
