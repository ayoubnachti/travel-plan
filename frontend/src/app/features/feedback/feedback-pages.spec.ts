import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Type } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { Subject, of, throwError } from 'rxjs';

import { AuthService } from '../../core/auth/auth.service';
import {
  Feedback,
  FeedbackService,
  ManagerStats,
  Page,
  Report,
  TravelerStats,
} from '../../core/feedback/feedback.service';
import { FeedbackListPage, ManagerPage, ReportsPage, TravelerProfilePage } from './feedback-pages';

const feedback: Feedback = {
  id: 'feedback-1',
  travelId: 'travel-1',
  userId: 'traveler-1',
  rating: 5,
  comment: 'Great trip',
  createdAt: '2027-01-18T08:00:00Z',
  travelTitle: 'Desert week',
  userName: 'Alice Smith',
};
const report: Report = {
  id: 'report-1',
  reporterId: 'traveler-1',
  targetType: 'MANAGER',
  targetId: 'manager-1',
  reason: 'Concern',
  createdAt: '2027-01-18T08:00:00Z',
  targetName: 'Manager One',
  reporterName: 'Alice Smith',
};
const managerStats: ManagerStats = {
  travelCount: 2,
  travelerCount: 10,
  averageRating: 4.5,
  ratingCount: 4,
  reportCount: 1,
};
const travelerStats: TravelerStats = {
  pastTrips: [
    { travelId: 'travel-1', title: 'Desert week', startDate: '2027-01-10', endDate: '2027-01-16' },
  ],
  cancellations: 1,
  feedback: [feedback],
  reports: [report],
  preferredPaymentMethod: 'CARD',
};
const page = <T>(content: T[]): Page<T> => ({
  content,
  page: 0,
  size: 20,
  totalElements: content.length,
  totalPages: content.length ? 1 : 0,
});
const MANAGER_ID = '5c6339ee-9107-4864-a346-cb34a0d1f325';
const failure = (detail: string) =>
  throwError(() => new HttpErrorResponse({ status: 503, error: { detail } }));

describe('TP-106 feedback pages', () => {
  let routeParams: Record<string, string>;
  let currentUser: { id: string; role: string } | null;
  let deleteAccount: ReturnType<typeof vi.fn<AuthService['deleteAccount']>>;
  let api: {
    rate: ReturnType<typeof vi.fn<FeedbackService['rate']>>;
    feedback: ReturnType<typeof vi.fn<FeedbackService['feedback']>>;
    report: ReturnType<typeof vi.fn<FeedbackService['report']>>;
    reports: ReturnType<typeof vi.fn<FeedbackService['reports']>>;
    manager: ReturnType<typeof vi.fn<FeedbackService['manager']>>;
    traveler: ReturnType<typeof vi.fn<FeedbackService['traveler']>>;
  };

  beforeEach(async () => {
    routeParams = {};
    currentUser = { id: 'traveler-1', role: 'TRAVELER' };
    deleteAccount = vi.fn(() => of(undefined));
    api = {
      rate: vi.fn(() => of(feedback)),
      feedback: vi.fn(() => of(page([feedback]))),
      report: vi.fn(() => of(report)),
      reports: vi.fn(() => of(page([report]))),
      manager: vi.fn(() => of(managerStats)),
      traveler: vi.fn(() => of(travelerStats)),
    };
    await TestBed.configureTestingModule({
      imports: [TravelerProfilePage, ManagerPage, FeedbackListPage, ReportsPage],
      providers: [
        { provide: FeedbackService, useValue: api },
        {
          provide: AuthService,
          useValue: {
            getCurrentUserSnapshot: () => currentUser,
            deleteAccount: () => deleteAccount(),
          },
        },
        {
          provide: ActivatedRoute,
          useValue: {
            snapshot: {
              paramMap: {
                get: (key: string) => routeParams[key] ?? null,
                has: (key: string) => key in routeParams,
              },
            },
          },
        },
      ],
    }).compileComponents();
  });

  function create<T>(component: Type<T>): ComponentFixture<T> {
    const fixture = TestBed.createComponent(component);
    fixture.detectChanges();
    return fixture;
  }

  /** The tile with exactly this label (TP-129): its value and hint, so a "1" elsewhere can't pass. */
  function tile(fixture: ComponentFixture<unknown>, label: string) {
    const tiles = Array.from(
      (fixture.nativeElement as HTMLElement).querySelectorAll('app-stat-tile'),
    ).filter((candidate) => candidate.querySelector('.stat-tile__label')?.textContent === label);
    expect(tiles).toHaveLength(1);
    const squash = (text: string | null | undefined) => text?.replace(/\s+/g, ' ').trim();
    return {
      value: squash(tiles[0].querySelector('.stat-tile__value')?.textContent),
      hint: squash(tiles[0].querySelector('.stat-tile__hint')?.textContent) ?? null,
    };
  }

  it('loads and displays my traveler profile without report controls', () => {
    const fixture = create(TravelerProfilePage);
    const text = fixture.nativeElement.textContent as string;

    expect(api.traveler).toHaveBeenCalledWith('traveler-1');
    expect(text).toContain('My profile');
    expect(text).toContain('Desert week');
    expect(tile(fixture, 'Cancellations').value).toBe('1');
    expect(tile(fixture, 'Preferred payment').value).toBe('Card');
    expect(text).toContain('5 / 5 · Great trip');
    expect(text).toContain('Manager One · Concern');
    expect(fixture.nativeElement.querySelector('app-report-form')).toBeNull();
  });

  describe('TP-110 delete my account', () => {
    const buttonNamed = (fixture: ComponentFixture<unknown>, name: string) =>
      Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button')).find(
        (button) => button.textContent?.trim() === name,
      ) as HTMLButtonElement;
    const openPanel = () => {
      const fixture = create(TravelerProfilePage);
      buttonNamed(fixture, 'Delete my account').click();
      fixture.detectChanges();
      return fixture;
    };
    const panel = (fixture: ComponentFixture<unknown>) =>
      (fixture.nativeElement as HTMLElement).querySelector('.confirm-panel');

    it('asks first, in the shared confirm panel, and says what happens', () => {
      const fixture = openPanel();
      const text = panel(fixture)?.textContent?.replace(/\s+/g, ' ') ?? '';

      expect(panel(fixture)?.classList).toContain('alert');
      expect(text).toContain('upcoming trips are cancelled without a refund');
      expect(text).toContain('past trips, ratings and reports stay, without your name');
      expect(text).toContain('anonymous');
      expect(deleteAccount).not.toHaveBeenCalled();
    });

    it('deletes, then goes to the home page', () => {
      const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
      const fixture = openPanel();

      buttonNamed(fixture, 'Delete my account').click();
      fixture.detectChanges();

      expect(deleteAccount).toHaveBeenCalledTimes(1);
      expect(navigate).toHaveBeenCalledWith('/');
    });

    it('shows the 409 message and stays on the page', () => {
      const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
      deleteAccount.mockReturnValue(
        throwError(
          () =>
            new HttpErrorResponse({
              status: 409,
              error: { detail: 'You still manage 2 travel(s).' },
            }),
        ),
      );
      const fixture = openPanel();

      buttonNamed(fixture, 'Delete my account').click();
      fixture.detectChanges();

      expect(panel(fixture)?.textContent).toContain('You still manage 2 travel(s).');
      expect(buttonNamed(fixture, 'Delete my account').disabled).toBe(false);
      expect(navigate).not.toHaveBeenCalled();
    });

    it('cancels without calling the API', () => {
      const fixture = openPanel();

      buttonNamed(fixture, 'Cancel').click();
      fixture.detectChanges();

      expect(panel(fixture)).toBeNull();
      expect(deleteAccount).not.toHaveBeenCalled();
    });

    it("is not on another traveler's profile", () => {
      routeParams = { id: 'traveler-2' };
      const fixture = create(TravelerProfilePage);

      expect(fixture.nativeElement.textContent).not.toContain('Delete my account');
    });
  });

  it('TP-110 XSS: a feedback comment with HTML is shown as text and creates no element', () => {
    const payloads = ['<script>alert(1)</script>', '<img src=x onerror=alert(1)>'];
    api.traveler.mockReturnValue(
      of({
        ...travelerStats,
        feedback: payloads.map((comment, index) => ({ ...feedback, id: `f-${index}`, comment })),
      }),
    );
    const fixture = create(TravelerProfilePage);
    const element = fixture.nativeElement as HTMLElement;
    const comments = Array.from(element.querySelectorAll('.profile-item__comment'));

    expect(comments.map((comment) => comment.textContent)).toEqual(payloads);
    expect(element.querySelector('script, img')).toBeNull();
  });

  it('loads another traveler profile and submits a traveler report', () => {
    routeParams = { id: 'traveler-2' };
    const fixture = create(TravelerProfilePage);
    const textarea = fixture.nativeElement.querySelector('textarea') as HTMLTextAreaElement;
    textarea.value = 'Please investigate';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const button = fixture.nativeElement.querySelector('button') as HTMLButtonElement;
    expect(button.disabled).toBe(false);
    button.click();
    fixture.detectChanges();

    expect(api.traveler).toHaveBeenCalledWith('traveler-2');
    expect(api.report).toHaveBeenCalledWith('TRAVELER', 'traveler-2', 'Please investigate');
    expect(textarea.value).toBe('');
    expect(fixture.nativeElement.textContent).toContain('Report sent');
  });

  it('shows the reports section to ADMIN but hides it from MANAGER', () => {
    routeParams = { id: 'traveler-2' };
    currentUser = { id: 'admin-1', role: 'ADMIN' };
    const adminFixture = create(TravelerProfilePage);
    expect(adminFixture.nativeElement.textContent).toContain('Reports made');
    currentUser = { id: 'manager-1', role: 'TRAVEL_MANAGER' };
    const managerFixture = create(TravelerProfilePage);
    expect(managerFixture.nativeElement.textContent).not.toContain('Reports made');
  });

  it('disables reporting without a reason and shows report errors', () => {
    routeParams = { id: 'traveler-2' };
    api.report.mockReturnValue(failure('Report could not be saved.'));
    const fixture = create(TravelerProfilePage);
    const button = fixture.nativeElement.querySelector('button') as HTMLButtonElement;
    expect(button.disabled).toBe(true);

    const textarea = fixture.nativeElement.querySelector('textarea') as HTMLTextAreaElement;
    textarea.value = 'Reason';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    button.click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Report could not be saved.');
    expect(fixture.nativeElement.textContent).not.toContain('Report sent');
  });

  it('shows an error when the traveler profile cannot load', () => {
    routeParams = { id: 'traveler-2' };
    api.traveler.mockReturnValue(failure('Profile is unavailable.'));
    const fixture = create(TravelerProfilePage);

    expect(fixture.nativeElement.textContent).toContain('Profile is unavailable.');
    expect(fixture.nativeElement.querySelector('textarea')).toBeNull();
  });

  it('loads manager statistics and manager travel feedback', () => {
    routeParams = { id: MANAGER_ID };
    const fixture = create(ManagerPage);
    const text = fixture.nativeElement.textContent as string;

    expect(api.manager).toHaveBeenCalledWith(MANAGER_ID);
    expect(api.feedback).toHaveBeenCalledWith({ managerId: MANAGER_ID });
    expect(tile(fixture, 'Travels').value).toBe('2');
    expect(tile(fixture, 'Travelers').value).toBe('10');
    expect(tile(fixture, 'Average rating')).toEqual({ value: '4.5 / 5', hint: '4 ratings' });
    expect(tile(fixture, 'Reports').value).toBe('1');
    expect(text).toContain('5 / 5 · Great trip');
  });

  it('submits a manager report and clears the reason after success', () => {
    routeParams = { id: MANAGER_ID };
    const fixture = create(ManagerPage);
    const textarea = fixture.nativeElement.querySelector('textarea') as HTMLTextAreaElement;
    textarea.value = 'Manager concern';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(api.report).toHaveBeenCalledWith('MANAGER', MANAGER_ID, 'Manager concern');
    expect(textarea.value).toBe('');
    expect(fixture.nativeElement.textContent).toContain('Report sent');
  });

  it('waits for the report API before showing success', () => {
    routeParams = { id: MANAGER_ID };
    const response$ = new Subject<Report>();
    api.report.mockReturnValue(response$.asObservable());
    const fixture = create(ManagerPage);
    const textarea = fixture.nativeElement.querySelector('textarea') as HTMLTextAreaElement;
    textarea.value = 'Manager concern';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('Report sent');

    response$.next(report);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Report sent');
  });

  it('shows manager statistics and report errors', () => {
    routeParams = { id: MANAGER_ID };
    api.manager.mockReturnValue(failure('Stats unavailable.'));
    api.report.mockReturnValue(failure('Could not report manager.'));
    const fixture = create(ManagerPage);
    expect(fixture.nativeElement.textContent).toContain('Stats unavailable.');

    const textarea = fixture.nativeElement.querySelector('textarea') as HTMLTextAreaElement;
    textarea.value = 'Concern';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Could not report manager.');
  });

  it('shows an error when manager feedback cannot load', () => {
    routeParams = { id: MANAGER_ID };
    api.feedback.mockReturnValue(failure('Ratings unavailable.'));
    const fixture = create(ManagerPage);

    expect(fixture.nativeElement.textContent).toContain('Ratings unavailable.');
  });

  it.each(['me', 'not-a-manager'])(
    'shows "Manager not found." for /managers/%s and calls no API',
    (id) => {
      routeParams = { id };
      const fixture = create(ManagerPage);
      const text = fixture.nativeElement.textContent as string;

      expect(text).toContain('Manager not found.');
      expect(api.manager).not.toHaveBeenCalled();
      expect(api.feedback).not.toHaveBeenCalled();
      expect(fixture.nativeElement.querySelector('textarea')).toBeNull();
      expect(fixture.nativeElement.querySelector('app-stat-tile')).toBeNull();
    },
  );

  it('shows the profile tiles, local dates and no nested <main> (TP-129)', () => {
    const fixture = create(TravelerProfilePage);

    expect(tile(fixture, 'Past trips').value).toBe('1');
    expect(tile(fixture, 'Feedback given').value).toBe('1');
    expect(fixture.nativeElement.textContent.replace(/\s+/g, ' ')).toContain(
      'Jan 10, 2027 – Jan 16, 2027',
    );
    expect(fixture.nativeElement.querySelector('main')).toBeNull();
  });

  it.each([
    ['PAYPAL', 'PayPal'],
    ['CARD', 'Card'],
    [null, 'None yet'],
    ['BANK_TRANSFER', 'BANK_TRANSFER'],
  ])('shows the preferred payment %s as "%s"', (method, label) => {
    api.traveler.mockReturnValue(of({ ...travelerStats, preferredPaymentMethod: method }));
    const fixture = create(TravelerProfilePage);

    expect(tile(fixture, 'Preferred payment').value).toBe(label);
  });

  it('shows "No ratings yet" in the manager tile when there are no ratings', () => {
    routeParams = { id: MANAGER_ID };
    api.manager.mockReturnValue(of({ ...managerStats, averageRating: 0, ratingCount: 0 }));
    api.feedback.mockReturnValue(of(page<Feedback>([])));
    const fixture = create(ManagerPage);

    expect(tile(fixture, 'Average rating')).toEqual({ value: 'No ratings yet', hint: '0 ratings' });
    expect(fixture.nativeElement.textContent).toContain('No ratings yet.');
  });

  it.each([FeedbackListPage, ReportsPage, ManagerPage])(
    'renders %o without a nested <main>',
    (component) => {
      routeParams = { id: MANAGER_ID };
      expect(create<unknown>(component).nativeElement.querySelector('main')).toBeNull();
    },
  );

  it('loads all feedback for an admin', () => {
    currentUser = { id: 'admin-1', role: 'ADMIN' };
    const fixture = create(FeedbackListPage);

    expect(api.feedback).toHaveBeenCalledWith({ page: 0 });
    expect(fixture.nativeElement.textContent).toContain('5 / 5');
    expect(fixture.nativeElement.textContent).toContain('Great trip');
    expect(fixture.nativeElement.textContent).toContain('Desert week · Alice Smith');
  });

  it('loads only the manager feedback for a manager', () => {
    currentUser = { id: 'manager-1', role: 'TRAVEL_MANAGER' };
    const fixture = create(FeedbackListPage);

    expect(api.feedback).toHaveBeenCalledWith({ managerId: 'manager-1', page: 0 });
    expect(fixture.nativeElement.textContent).toContain('Great trip');
  });

  it('shows an error when feedback cannot load', () => {
    api.feedback.mockReturnValue(failure('Feedback unavailable.'));
    const fixture = create(FeedbackListPage);

    expect(fixture.nativeElement.textContent).toContain('Feedback unavailable.');
  });

  it('moves feedback pages beyond the first 20 results', () => {
    currentUser = { id: 'admin-1', role: 'ADMIN' };
    const firstPage: Page<Feedback> = { ...page([feedback]), totalPages: 2 };
    const secondPage: Page<Feedback> = { ...page([feedback]), page: 1, totalPages: 2 };
    api.feedback.mockReturnValueOnce(of(firstPage));
    api.feedback.mockReturnValueOnce(of(secondPage));
    const fixture = create(FeedbackListPage);
    const buttons = fixture.nativeElement.querySelectorAll(
      'nav button',
    ) as NodeListOf<HTMLButtonElement>;
    buttons[1].click();
    fixture.detectChanges();

    expect(api.feedback).toHaveBeenLastCalledWith({ page: 1 });
    expect(fixture.nativeElement.textContent).toContain('Page 2 of 2');
  });

  it('lists feedback with stars, a local date, the travel and the person (TP-129)', () => {
    currentUser = { id: 'admin-1', role: 'ADMIN' };
    api.feedback.mockReturnValue(
      of(page([feedback, { ...feedback, id: 'feedback-2', comment: null, userName: null }])),
    );
    const fixture = create(FeedbackListPage);
    const entries = Array.from(fixture.nativeElement.querySelectorAll('.entry')) as HTMLElement[];

    expect(fixture.nativeElement.querySelector('app-page-header h1')?.textContent).toBe('Feedback');
    expect(entries).toHaveLength(2);
    expect(entries[0].querySelector('app-star-rating')?.textContent?.trim()).toBe('5 / 5');
    expect(entries[0].querySelector('.entry__date')?.textContent?.trim()).toBe('Jan 18, 2027');
    const second = entries[1].querySelector('.entry__text')!;
    expect(second.textContent?.trim()).toBe('No comment');
    expect(second.classList).toContain('entry__text--empty');
    expect(entries[1].querySelector('.entry__meta')?.textContent?.trim()).toBe(
      'Desert week · Deleted user',
    );
  });

  it('shows "No feedback yet." in the list when there is none (TP-129)', () => {
    api.feedback.mockReturnValue(of(page<Feedback>([])));
    const fixture = create(FeedbackListPage);

    expect(fixture.nativeElement.querySelector('.entry-empty')?.textContent?.trim()).toBe(
      'No feedback yet.',
    );
  });

  it('lists reports with a local "Reported" date (TP-129)', () => {
    const fixture = create(ReportsPage);
    const entry = fixture.nativeElement.querySelector('.entry') as HTMLElement;

    expect(fixture.nativeElement.querySelector('app-page-header h1')?.textContent).toBe('Reports');
    expect(entry.querySelector('.entry__date')?.textContent?.trim()).toBe('Reported Jan 18, 2027');
    expect(entry.querySelector('.entry__text')?.textContent?.trim()).toBe('Concern');
  });

  it('loads and displays admin reports', () => {
    const fixture = create(ReportsPage);

    expect(api.reports).toHaveBeenCalledWith(0);
    expect(fixture.nativeElement.textContent).toContain('MANAGER · Manager One');
    expect(fixture.nativeElement.textContent).toContain('Concern');
    expect(fixture.nativeElement.textContent).toContain('By Alice Smith');
  });

  it('uses deleted-user fallbacks and advances to the next reports page', () => {
    const firstPage: Page<Report> = {
      ...page([{ ...report, reporterName: null, targetName: null }]),
      totalPages: 2,
    };
    const secondPage: Page<Report> = {
      ...page([{ ...report, reporterName: null, targetName: null }]),
      page: 1,
      totalPages: 2,
    };
    api.reports.mockReturnValueOnce(of(firstPage));
    api.reports.mockReturnValueOnce(of(secondPage));
    const fixture = create(ReportsPage);
    expect(fixture.nativeElement.textContent).toContain('Deleted target');
    expect(fixture.nativeElement.textContent).toContain('By Deleted user');

    const buttons = fixture.nativeElement.querySelectorAll(
      'nav button',
    ) as NodeListOf<HTMLButtonElement>;
    buttons[1].click();
    fixture.detectChanges();
    expect(api.reports).toHaveBeenLastCalledWith(1);
    expect(fixture.nativeElement.textContent).toContain('Page 2 of 2');
    buttons[0].click();
    fixture.detectChanges();
    expect(api.reports).toHaveBeenLastCalledWith(0);
    expect(fixture.nativeElement.textContent).toContain('Page 1 of 1');
  });

  it('shows an error when reports cannot load', () => {
    api.reports.mockReturnValue(failure('Reports unavailable.'));
    const fixture = create(ReportsPage);

    expect(fixture.nativeElement.textContent).toContain('Reports unavailable.');
  });
});
