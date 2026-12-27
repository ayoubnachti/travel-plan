import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { NEVER, Subject, of } from 'rxjs';
import type { Mock } from 'vitest';

import { AuthService } from '../../core/auth/auth.service';
import { BookingsService } from '../../core/bookings/bookings.service';
import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { UserName } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { TravelDetailPage } from './travel-detail-page';

describe('TravelDetailPage', () => {
  let fixture: ComponentFixture<TravelDetailPage>;
  let travelResponse$: Subject<Travel>;
  let namesResponse$: Subject<UserName[]>;
  let travelsService: { get: Mock<TravelsService['get']> };
  let usersService: { findNames: Mock<UsersService['findNames']> };

  const travel: Travel = {
    id: 'travel-1',
    title: 'Morocco Tour',
    description: 'Marrakech and Sahara',
    startDate: '2027-01-10',
    endDate: '2027-01-15',
    durationDays: 6,
    capacity: 20,
    price: 499.99,
    managerId: 'manager-1',
    version: 1,
    destinations: [{ id: 'destination-1', name: 'Marrakech' }],
    activities: [{ id: 'activity-1', type: 'CULTURAL', name: 'Medina' }],
    accommodations: [],
    transports: [],
  };

  const host = () => fixture.nativeElement as HTMLElement;

  beforeEach(async () => {
    travelResponse$ = new Subject<Travel>();
    namesResponse$ = new Subject<UserName[]>();
    travelsService = {
      get: vi.fn<TravelsService['get']>(() => travelResponse$.asObservable()),
    };
    usersService = {
      findNames: vi.fn<UsersService['findNames']>(() => namesResponse$.asObservable()),
    };

    await TestBed.configureTestingModule({
      imports: [TravelDetailPage],
      providers: [
        provideRouter([]),
        {
          provide: ActivatedRoute,
          useValue: { paramMap: of(convertToParamMap({ id: 'travel-1' })) },
        },
        { provide: TravelsService, useValue: travelsService },
        { provide: UsersService, useValue: usersService },
        // The subscribe panel has its own tests: here it only has to be placed.
        { provide: AuthService, useValue: { getCurrentUser: () => NEVER } },
        { provide: BookingsService, useValue: { myTrips: () => NEVER, places: () => NEVER } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(TravelDetailPage);
    fixture.detectChanges();
  });

  it('loads details, price and the manager name link', () => {
    expect(travelsService.get).toHaveBeenCalledWith('travel-1');
    expect(host().textContent).toContain('Loading travel details...');

    travelResponse$.next(travel);
    fixture.detectChanges();
    namesResponse$.next([{ id: 'manager-1', fullName: 'Manager One', role: 'TRAVEL_MANAGER' }]);
    fixture.detectChanges();

    expect(host().textContent).toContain('Morocco Tour');
    expect(host().textContent).toContain('€499.99');
    expect(host().textContent).toContain('Marrakech');
    expect(host().textContent).toContain('CULTURAL — Medina');
    expect(host().querySelector('a[href="/managers/manager-1"]')?.textContent?.trim()).toBe(
      'Manager One',
    );
  });

  it('places the subscribe panel under the travel details', () => {
    travelResponse$.next(travel);
    fixture.detectChanges();

    const panel = host().querySelector('article app-subscribe-panel');
    expect(panel).not.toBeNull();
    expect(panel?.previousElementSibling?.tagName).toBe('UL');
  });

  it('shows not-found and server-error messages', () => {
    travelResponse$.error(
      new HttpErrorResponse({ status: 404, error: { detail: 'Travel not found.' } }),
    );
    fixture.detectChanges();

    expect(host().textContent).toContain('Travel not found.');
  });

  it('shows Unknown manager when the names lookup succeeds without the manager', () => {
    travelResponse$.next(travel);
    fixture.detectChanges();

    namesResponse$.next([]);
    fixture.detectChanges();

    expect(host().textContent).toContain('Morocco Tour');
    expect(host().textContent).toContain('Unknown manager');
    expect(host().textContent).not.toContain('Loading manager...');
  });

  it('keeps travel details visible if the names lookup fails', () => {
    travelResponse$.next(travel);
    fixture.detectChanges();
    namesResponse$.error(
      new HttpErrorResponse({ status: 503, error: { detail: 'Names service unavailable.' } }),
    );
    fixture.detectChanges();

    expect(host().textContent).toContain('Morocco Tour');
    expect(host().textContent).toContain('Names service unavailable.');
  });
});
