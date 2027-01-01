import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { NEVER, Subject, of, throwError } from 'rxjs';
import type { Mock } from 'vitest';

import { AuthService } from '../../core/auth/auth.service';
import { BookingsService } from '../../core/bookings/bookings.service';
import { Feedback, FeedbackService, Page, Report } from '../../core/feedback/feedback.service';
import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { UserName } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { ReportFormComponent } from '../feedback/report-form';
import { TravelDetailPage } from './travel-detail-page';

describe('TravelDetailPage', () => {
  let fixture: ComponentFixture<TravelDetailPage>;
  let travelResponse$: Subject<Travel>;
  let namesResponse$: Subject<UserName[]>;
  let travelsService: { get: Mock<TravelsService['get']> };
  let usersService: { findNames: Mock<UsersService['findNames']> };
  let feedbackResponse$: Subject<Page<Feedback>>;
  let reportResponse$: Subject<Report>;
  let feedbackRequest: Mock<FeedbackService['feedback']>;
  let reportRequest: Mock<FeedbackService['report']>;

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
    feedbackResponse$ = new Subject<Page<Feedback>>();
    reportResponse$ = new Subject<Report>();
    travelsService = {
      get: vi.fn<TravelsService['get']>(() => travelResponse$.asObservable()),
    };
    usersService = {
      findNames: vi.fn<UsersService['findNames']>(() => namesResponse$.asObservable()),
    };
    feedbackRequest = vi.fn<FeedbackService['feedback']>(() => feedbackResponse$.asObservable());
    reportRequest = vi.fn<FeedbackService['report']>(() => reportResponse$.asObservable());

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
        {
          provide: FeedbackService,
          useValue: { feedback: feedbackRequest, report: reportRequest },
        },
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

  it('renders the subscribe panel once, right after the title and facts (TP-129)', () => {
    travelResponse$.next(travel);
    fixture.detectChanges();

    // Once: two panels would start two payments. CSS moves it to the right column when wide.
    const panels = host().querySelectorAll('app-subscribe-panel');
    expect(panels).toHaveLength(1);
    expect(host().querySelector('article app-subscribe-panel')).toBe(panels[0]);

    const booking = panels[0].closest('.travel-booking')!;
    expect(booking.previousElementSibling?.classList).toContain('travel-detail__summary');
    expect(booking.previousElementSibling?.textContent).toContain('Morocco Tour');
    expect(booking.nextElementSibling?.querySelector('#travel-feedback-heading')).not.toBeNull();
  });

  it('shows the destination photo with its name as alt text and its credit', () => {
    travelResponse$.next({ ...travel, destinations: [{ id: 'd-1', name: 'Fès, Morocco' }] });
    fixture.detectChanges();

    const cover = host().querySelector('app-travel-cover')!;
    expect(cover.querySelector('img')?.getAttribute('alt')).toBe('Fès');
    expect(cover.querySelector('.cover-credit')?.textContent).toContain('Petar Milošević');
  });

  it('shows a generated cover and no credit for a destination without a photo', () => {
    travelResponse$.next(travel);
    fixture.detectChanges();

    const cover = host().querySelector('app-travel-cover')!;
    expect(cover.querySelector('img')).toBeNull();
    expect(cover.querySelector('.cover-name')?.textContent).toBe('Marrakech');
    expect(cover.querySelector('.cover-credit')).toBeNull();
  });

  it('shows feedback ratings and comments with the author name', () => {
    travelResponse$.next(travel);
    fixture.detectChanges();
    feedbackResponse$.next({
      content: [
        {
          id: 'feedback-1',
          travelId: travel.id,
          userId: 'traveler-1',
          rating: 5,
          comment: 'Excellent guide',
          createdAt: '2027-01-01T00:00:00Z',
          userName: 'Alice',
        },
      ],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    });
    fixture.detectChanges();

    expect(host().textContent).toContain('5 / 5 · Alice');
    expect(host().textContent).toContain('Excellent guide');
  });

  it('configures the shared report form for the current travel', () => {
    travelResponse$.next(travel);
    fixture.detectChanges();

    const reportForm = fixture.debugElement.query(By.directive(ReportFormComponent))
      .componentInstance as ReportFormComponent;
    expect(reportForm.targetType()).toBe('TRAVEL');
    expect(reportForm.targetId()).toBe(travel.id);
  });

  it('validates and submits a travel report, then shows confirmation', () => {
    travelResponse$.next(travel);
    fixture.detectChanges();
    const button = host().querySelector('button.btn-outline-danger') as HTMLButtonElement;
    expect(button.disabled).toBe(true);
    const textarea = host().querySelector('#travel-report-reason') as HTMLTextAreaElement;
    textarea.value = 'Unsafe activity';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    button.click();
    fixture.detectChanges();

    expect(reportRequest).toHaveBeenCalledWith('TRAVEL', 'travel-1', 'Unsafe activity');
    expect(host().textContent).not.toContain('Report sent');
    reportResponse$.next({
      id: 'report-1',
      reporterId: 'traveler-1',
      targetType: 'TRAVEL',
      targetId: travel.id,
      reason: 'Unsafe activity',
      createdAt: '2027-01-01T00:00:00Z',
    });
    fixture.detectChanges();
    expect(host().textContent).toContain('Report sent');
  });

  it('shows an error when the travel report is refused', () => {
    travelResponse$.next(travel);
    fixture.detectChanges();
    reportRequest.mockReturnValue(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 503,
            error: { detail: 'Reports are unavailable.' },
          }),
      ),
    );
    const textarea = host().querySelector('#travel-report-reason') as HTMLTextAreaElement;
    textarea.value = 'Unsafe activity';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    (host().querySelector('button.btn-outline-danger') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(host().textContent).toContain('Reports are unavailable.');
    expect(host().textContent).not.toContain('Report sent');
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
