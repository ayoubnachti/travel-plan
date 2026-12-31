import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Observable, Subject, of, throwError } from 'rxjs';

import { AdminDashboard as AdminDashboardData } from '../../core/stats/stats.models';
import { StatsService } from '../../core/stats/stats.service';
import { AdminDashboard } from './admin-dashboard';
import { ADMIN_DATA, EMPTY_ADMIN_DATA } from './dashboard-test-data';

const NAMES = new Map([
  ['manager-1-aaaa', 'Amina Manager'],
  ['manager-2-bbbb', 'Brahim Manager'],
]);

describe('AdminDashboard', () => {
  let calls: number;
  let askedNames: string[][];

  function render(
    responses: Observable<AdminDashboardData>[],
    names: Observable<Map<string, string>> = of(NAMES),
  ): ComponentFixture<AdminDashboard> {
    calls = 0;
    askedNames = [];
    const stats = {
      adminDashboard: () => responses[Math.min(calls++, responses.length - 1)],
      names: (ids: string[]) => {
        askedNames.push(ids);
        return names;
      },
    };
    TestBed.configureTestingModule({
      imports: [AdminDashboard],
      providers: [provideRouter([]), { provide: StatsService, useValue: stats }],
    });
    const fixture = TestBed.createComponent(AdminDashboard);
    fixture.detectChanges();
    return fixture;
  }

  const page = (fixture: ComponentFixture<AdminDashboard>) => fixture.nativeElement as HTMLElement;
  const clean = (value: string | null | undefined) => value?.replace(/\s+/g, ' ').trim();
  const texts = (fixture: ComponentFixture<AdminDashboard>, selector: string) =>
    Array.from(page(fixture).querySelectorAll(selector)).map((node) => clean(node.textContent));
  const hrefs = (fixture: ComponentFixture<AdminDashboard>, selector: string) =>
    Array.from(page(fixture).querySelectorAll(`${selector} a`)).map((link) =>
      link.getAttribute('href'),
    );

  it('shows the travel count and 12 labelled income bars', () => {
    const fixture = render([of(ADMIN_DATA)]);
    const bars = texts(fixture, '.income-bar');

    expect(clean(page(fixture).querySelector('[data-testid="travel-count"]')?.textContent)).toBe(
      '5',
    );
    expect(bars).toHaveLength(12);
    expect(bars[1]).toBe('Apr 2026 €300.00');
    expect(bars[11]).toBe('Feb 2027 €200.00');
    expect(page(fixture).textContent).toContain('Income per month · last 12 months');
  });

  it('ranks managers with their names, numbers, periods and the score line', () => {
    const fixture = render([of(ADMIN_DATA)]);
    const rows = Array.from(page(fixture).querySelectorAll('[data-testid="manager-row"]')).map(
      (row) => Array.from(row.querySelectorAll('td')).map((cell) => clean(cell.textContent)),
    );

    expect(rows).toEqual([
      ['1', 'Amina Manager', '85.0', '4.5 / 5 (2)', '€350.00', '1', '1'],
      ['2', 'Brahim Manager', '55.7', 'No ratings yet', '€300.00', '1', '2'],
    ]);
    expect(hrefs(fixture, '[data-testid="manager-row"]')).toEqual([
      '/managers/manager-1-aaaa',
      '/managers/manager-2-bbbb',
    ]);
    const headers = texts(fixture, 'thead th');
    expect(headers).toContain('Rating · all time');
    expect(headers).toContain('Income · last 12 months');
    expect(headers).toContain('Completed trips · last 12 months');
    expect(headers).toContain('Reports · all time');
    expect(clean(page(fixture).querySelector('[data-testid="score-help"]')?.textContent)).toContain(
      'Score out of 100',
    );
  });

  it('shows top and recent travels with links', () => {
    const fixture = render([of(ADMIN_DATA)]);

    expect(texts(fixture, '[data-testid="top-travel"] > div > a')).toEqual([
      'Coast week',
      'Atlas spring',
    ]);
    expect(texts(fixture, '[data-testid="top-travel"] .small')).toEqual([
      'Brahim Manager · 3 / 5 (1)', // app-star-rating writes a whole number without ".0" (TP-129)
      'Amina Manager · No ratings yet',
    ]);
    expect(texts(fixture, '[data-testid="top-travel"] > strong')).toEqual(['€300.00', '€200.00']);
    expect(hrefs(fixture, '[data-testid="top-travel"]')).toEqual([
      '/browse/travel-3',
      '/managers/manager-2-bbbb',
      '/browse/travel-2',
      '/managers/manager-1-aaaa',
    ]);
    expect(texts(fixture, '[data-testid="recent-travel"] > a')).toEqual(['Atlas spring']);
    expect(texts(fixture, '[data-testid="recent-travel"] .small')).toEqual([
      'Mar 10, 2027 to Mar 20, 2027 · Amina Manager',
    ]);
    expect(hrefs(fixture, '[data-testid="recent-travel"]')).toEqual([
      '/browse/travel-2',
      '/managers/manager-1-aaaa',
    ]);
  });

  it('asks the names of every manager shown', () => {
    render([of(ADMIN_DATA)]);

    expect(new Set(askedNames[0])).toEqual(new Set(['manager-1-aaaa', 'manager-2-bbbb']));
  });

  it('shows the page without names when the names fail', () => {
    const fixture = render(
      [of(ADMIN_DATA)],
      throwError(() => new Error('names down')),
    );

    expect(page(fixture).querySelector('[data-testid="names-failed"]')).not.toBeNull();
    expect(texts(fixture, '[data-testid="manager-row"] td:nth-child(2)')).toEqual([
      'Manager manager-',
      'Manager manager-',
    ]);
    expect(texts(fixture, '[data-testid="manager-row"]')).toHaveLength(2);
    expect(page(fixture).querySelector('.alert-danger')).toBeNull();
  });

  it('shows empty states', () => {
    const fixture = render([of(EMPTY_ADMIN_DATA)]);
    const content = page(fixture).textContent;

    expect(content).toContain('No income in the last 12 months yet.');
    expect(content).toContain('No manager has a travel yet.');
    expect(content).toContain('No income yet');
    expect(content).toContain('No travels yet.');
    expect(texts(fixture, '.income-bar')).toHaveLength(12);
  });

  it('shows a loading state while waiting', () => {
    const fixture = render([new Subject<AdminDashboardData>()]);

    expect(page(fixture).textContent).toContain('Loading the dashboard...');
  });

  it('shows the error and loads again on Retry', () => {
    const fixture = render([
      throwError(
        () =>
          new HttpErrorResponse({ status: 500, error: { detail: 'Statistics are unavailable.' } }),
      ),
      of(ADMIN_DATA),
    ]);

    expect(clean(page(fixture).querySelector('.alert-danger')?.textContent)).toContain(
      'Statistics are unavailable.',
    );
    page(fixture).querySelector<HTMLButtonElement>('.alert-danger button')!.click();
    fixture.detectChanges();

    expect(calls).toBe(2);
    expect(page(fixture).querySelector('.alert-danger')).toBeNull();
    expect(texts(fixture, '[data-testid="manager-row"]')).toHaveLength(2);
  });
});
